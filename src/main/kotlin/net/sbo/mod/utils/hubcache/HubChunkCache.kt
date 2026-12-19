package net.sbo.mod.utils.hubcache

import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.chunk.PalettedContainerFactory
import net.sbo.mod.SBO
import net.sbo.mod.SBO.mc
import net.sbo.mod.settings.categories.Debug
import net.sbo.mod.settings.categories.Performance
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.events.impl.game.DisconnectEvent
import net.sbo.mod.utils.events.impl.game.GameCloseEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import net.sbo.mod.utils.game.World
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Lightweight Bobby for the Hub: chunks the server unloads are kept in memory and rendered as fake chunks,
 * up to the client render distance. Each chunk only has to load once per connection, also across Hub
 * servers, so the guess solvers see far chunks.
 *
 * The technique (fake LevelChunks served from ClientChunkCache, fake light in the light engine) is the one
 * Bobby by Johni0702 uses (https://github.com/Johni0702/bobby). This is an independent implementation,
 * no Bobby code is used.
 *
 * Differences to Bobby: only the areas from [Performance.chunkCacheAreas] (tab list "Area:", default Hub),
 * unless [Performance.chunkCacheWorkEverywhere] is enabled,
 * optionally only the Hub island and only while the client render distance is above the server's,
 * memory only (cleared on disconnect) unless [Performance.chunkCachePersistent] saves them with [ChunkCacheDisk].
 */
@SboModule
object HubChunkCache {
    /** Wait after a level change before trusting the tab list area, it still shows the old server at first. */
    private val CONFIRM_DELAY_NANOS = TimeUnit.SECONDS.toNanos(3)

    @JvmField
    val sodiumLoaded = FabricLoader.getInstance().isModLoaded("sodium")
    private val bobbyLoaded = FabricLoader.getInstance().isModLoaded("bobby")

    /** Per area, all chunks seen this connection by [ChunkPos.pack]. Client thread only, the maps itself are shared. */
    private val stores = HashMap<String, ConcurrentHashMap<Long, ChunkSnapshot>>()

    /**
     * All chunks stored for [area] this connection, by [ChunkPos.pack]. Client thread only.
     *
     * @param area Lowercase tab list area, e.g. "hub".
     */
    fun cachedChunks(area: String): Map<Long, ChunkSnapshot> = stores[area].orEmpty()

    @Volatile
    private var manager: FakeChunkManager? = null

    @Volatile
    private var hubRenderAreaConfirmed = false

    private var levelChangedAt = System.nanoTime()
    /** A level that was already checked and gets no fake chunks (not a cached world, or Bobby runs in it). */
    private var skippedLevel: ClientLevel? = null
    private var cachedAreaOption: Array<String>? = null
    private var normalizedAreas: Set<String> = emptySet()
    private var lastAreas: Set<String> = emptySet()
    private var lastWorkEverywhere = Performance.chunkCacheWorkEverywhere
    private var lastIslandOnly = Performance.chunkCacheHubIslandOnly
    private var ticks = 0

    /** Counts connections, a file load that finishes after a disconnect is dropped. */
    private var connection = 0
    /** Codecs and server of this connection for [ChunkCacheDisk], set by the first file load. */
    private var diskFactory: PalettedContainerFactory? = null
    private var diskServer: String? = null
    /** Areas whose file is being read. */
    private val diskLoading = HashSet<String>()
    /**
     * Areas whose saved chunks are in [stores], or that had no file. Only these are saved: saving an area before its
     * file was read would replace the file with fewer chunks.
     */
    private val diskReady = HashSet<String>()
    /** Areas that got new chunks since their last save. */
    private val diskDirty = HashSet<String>()

    fun init() {
        Register.onTick { tick() }
    }

    /** True while fake chunks are shown, the render distance then ignores the server's limit. */
    @JvmStatic
    fun isActive(): Boolean = manager != null

    /**
     * True for chunks outside [HubIsland] while "Render Hub Island Only" hides them. Runs for every chunk lookup, so
     * the plain field checks go before the setting.
     */
    @JvmStatic
    fun hidesChunk(chunkX: Int, chunkZ: Int): Boolean = hidesOutsideIsland() && !HubIsland.contains(chunkX, chunkZ)

    @JvmStatic
    fun hidesOutsideIsland(): Boolean =
        hubRenderAreaConfirmed && World.isInHub() && renderHubIslandOnlyEnabled()

    fun resetHubRenderArea() {
        hubRenderAreaConfirmed = false
    }

    fun confirmHubRenderArea(packet: ClientboundPlayerInfoUpdatePacket) {
        // Rebuilding the tab list can still pick up the previous server's Area entry.
        if (!hubRenderAreaConfirmed && packet.entries().any { it.displayName()?.string?.trim() == "Area: Hub" }) {
            hubRenderAreaConfirmed = true
        }
    }

    /** Debug line for F3, appended to the client chunk cache stats. */
    @JvmStatic
    fun debugString(current: FakeChunkManager): String = "SBO: F ${current.fakeChunkCount} S ${current.storedChunkCount}"

    private fun clearManager() {
        // The client may already have switched levels.
        manager?.let { (it.chunkCache as ChunkStorageExt).sbo_setFakeChunkManager(null) }
        manager = null
    }

    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) {
        manager?.let {
            // Vanilla does not unload the chunks of a level it leaves, so copy them now.
            it.captureLoaded()
            it.close(unloadFakes = false)
            (mc.connection as? FakeLightQueueExt)?.sbo_flushFakeLightRemoval()
            SBO.logger.debug("[HubChunkCache] Left ${it.world}, ${it.storedChunkCount} chunks stored")
        }
        clearManager()
        resetHubRenderArea()
        skippedLevel = null
        levelChangedAt = System.nanoTime()
    }

    @SboEvent
    fun onDisconnect(event: DisconnectEvent) {
        // Fired on the network thread, everything here belongs to the client thread.
        mc.execute {
            manager?.close(unloadFakes = false)
            clearManager()
            resetHubRenderArea()
            skippedLevel = null
            saveDirty()
            // Biomes in the snapshots belong to this connection's registries.
            stores.clear()
            resetDisk()
            connection++
            SBO.logger.debug("[HubChunkCache] Disconnected, stores cleared")
        }
    }

    /** Closing the game may skip the queued disconnect task, so save here too and wait for the file thread. */
    @SboEvent
    fun onGameClose(event: GameCloseEvent) {
        saveDirty()
        ChunkCacheDisk.shutdown()
    }

    /** A chunk of [area] was stored or replaced. Client thread only. */
    fun markChanged(area: String) {
        diskDirty.add(area)
    }

    /** Starts reading the saved chunks of [area] once per connection. */
    private fun loadFromDisk(area: String, level: ClientLevel) {
        if (!Performance.chunkCachePersistent || area in diskReady || area in diskLoading) return
        val server = diskServer ?: ChunkCacheDisk.serverKey()?.also { diskServer = it } ?: return
        val factory = diskFactory ?: PalettedContainerFactory.create(level.registryAccess()).also { diskFactory = it }
        val started = connection
        diskLoading.add(area)
        ChunkCacheDisk.load(ChunkCacheDisk.file(server, area), factory) { loaded ->
            if (started != connection || !diskLoading.remove(area)) return@load
            val store = stores[area] ?: return@load
            diskReady.add(area)
            for ((key, snapshot) in loaded) store.putIfAbsent(key, snapshot)
            manager?.takeIf { it.world == area }?.onStoreLoaded()
        }
    }

    /**
     * Saves every area that got new chunks and whose file was read. The store map itself goes to the file thread
     * without a copy, it is only read there.
     */
    private fun saveDirty() {
        if (diskDirty.isEmpty()) return
        val server = diskServer
        val factory = diskFactory
        if (Performance.chunkCachePersistent && server != null && factory != null) {
            for (area in diskDirty) {
                if (area !in diskReady) continue
                val store = stores[area]
                if (store.isNullOrEmpty()) continue
                ChunkCacheDisk.save(ChunkCacheDisk.file(server, area), factory, store)
            }
        }
        diskDirty.clear()
    }

    private fun resetDisk() {
        diskFactory = null
        diskServer = null
        diskLoading.clear()
        diskReady.clear()
        diskDirty.clear()
    }

    /** [stores] lost these areas, so their files must be read again before the next save. */
    private fun forgetDiskAreas(kept: Set<String>) {
        diskLoading.retainAll(kept)
        diskReady.retainAll(kept)
        diskDirty.retainAll(kept)
    }

    private fun tick() {
        val current = manager
        if (!Performance.hubChunkCache) {
            if (current != null) {
                current.close(unloadFakes = true)
                clearManager()
            }
            if (stores.isNotEmpty()) {
                saveDirty()
                stores.clear()
                forgetDiskAreas(emptySet())
            }
            return
        }

        val areas = cachedAreas()
        val workEverywhere = Performance.chunkCacheWorkEverywhere
        if (areas != lastAreas || workEverywhere != lastWorkEverywhere) {
            lastAreas = areas
            lastWorkEverywhere = workEverywhere
            skippedLevel = null // an added area may be the one the player is in
            if (!workEverywhere && !areas.containsAll(stores.keys)) {
                saveDirty()
                stores.keys.retainAll(areas)
                forgetDiskAreas(stores.keys)
            }
            if (current != null && !isAreaCached(current.world, areas, workEverywhere)) {
                current.close(unloadFakes = true)
                clearManager()
                return
            }
        }

        if (Performance.chunkCacheHubIslandOnly != lastIslandOnly) {
            lastIslandOnly = Performance.chunkCacheHubIslandOnly
            if (current != null) {
                // Restarted next tick with the new limit.
                current.close(unloadFakes = true)
                clearManager()
                skippedLevel = null
                return
            }
        }

        val level = mc.level ?: return
        if (current != null) {
            if (current.level !== level) {
                current.close(unloadFakes = false)
                clearManager()
            } else if (!extendsServerView()) {
                current.close(unloadFakes = true)
                clearManager()
            } else {
                current.tick()
                if (Debug.chunkAndArrowDiagnostics && ++ticks % 200 == 0) logStats(current)
            }
            return
        }

        if (level === skippedLevel) return
        if (System.nanoTime() - levelChangedAt < CONFIRM_DELAY_NANOS) return
        val world = World.getWorld()
        if (world == "None") return // tab list not there yet
        if (!isAreaCached(world.lowercase(), areas, workEverywhere)) {
            skippedLevel = level
            return
        }
        if (!World.isInSkyblock()) return // scoreboard not there yet
        if (!extendsServerView()) return // checked again every tick, the setting and render distance can change
        skippedLevel = level
        if (bobbyLoaded && BobbyCompat.isEnabled()) {
            // Bobby already shows fake chunks in this level, two caches would fight. Bobby wins. Turning Bobby
            // off keeps its manager for this level, so ours only starts on the next one.
            BobbyCompat.notifyOnce()
            return
        }

        val key = world.lowercase()
        val store = stores.getOrPut(key) { ConcurrentHashMap() }
        skippedLevel = null
        val newManager = FakeChunkManager(level, key, store, key == "hub" && Performance.chunkCacheHubIslandOnly)
        (newManager.chunkCache as ChunkStorageExt).sbo_setFakeChunkManager(newManager)
        manager = newManager
        loadFromDisk(key, level)
        SBO.logger.info("[HubChunkCache] Showing fake chunks in $world, ${store.size} chunks stored")
    }

    /**
     * Fake chunks only fill the client render distance, so while the server already sends that far they only
     * help right after a lobby switch. [Performance.chunkCacheAboveServerOnly] skips them then.
     */
    private fun extendsServerView(): Boolean {
        if (!Performance.chunkCacheAboveServerOnly) return true
        return mc.options.renderDistance().get() > 8
    }

    private fun logStats(current: FakeChunkManager) {
        current.logInstallStats()
        if (!SBO.logger.isDebugEnabled) return
        val runtime = Runtime.getRuntime()
        val usedMb = runtime.totalMemory() - runtime.freeMemory() shr 20
        SBO.logger.debug(
            "[HubChunkCache] {}: fake={} stored={} areas={} heap={}MB/{}MB",
            current.world,
            current.fakeChunkCount,
            current.storedChunkCount,
            stores.mapValues { it.value.size },
            usedMb,
            runtime.maxMemory() shr 20
        )
    }

    private fun cachedAreas(): Set<String> {
        val option = Performance.chunkCacheAreas
        if (option !== cachedAreaOption) {
            if (!option.contentEquals(cachedAreaOption)) {
                // One area per line, commas also split since no area name has one.
                normalizedAreas = option.asSequence().flatMap { it.split(',') }
                    .mapNotNullTo(HashSet()) { it.trim().lowercase().ifEmpty { null } }
            }
            cachedAreaOption = option
        }
        return normalizedAreas
    }

    private fun isAreaCached(area: String, areas: Set<String>, workEverywhere: Boolean): Boolean =
        workEverywhere || area in areas

    /** Bobby is not a dependency, so it is only reached through reflection. SBO never changes its config. */
    private object BobbyCompat {
        private var notified = false

        fun isEnabled(): Boolean = try {
            val bobby = Class.forName("de.johni0702.minecraft.bobby.Bobby")
            val instance = bobby.getMethod("getInstance").invoke(null)
            bobby.getMethod("isEnabled").invoke(instance) as Boolean
        } catch (e: ReflectiveOperationException) {
            SBO.logger.warn("[HubChunkCache] Could not check if Bobby is enabled", e)
            true // play safe, never run both
        }

        /** Tells the player once per game start that the SBO Chunk Cache is paused while Bobby runs. */
        fun notifyOnce() {
            if (notified) return
            notified = true
            Chat.chat("§6[SBO] §eBobby is active, so the SBO Chunk Cache is paused. §7Turn Bobby off if you want to use the SBO Chunk Cache instead, it starts from your next lobby.")
        }
    }
}
