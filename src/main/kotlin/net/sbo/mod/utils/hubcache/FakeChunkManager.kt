package net.sbo.mod.utils.hubcache

import it.unimi.dsi.fastutil.longs.Long2ObjectMaps
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongComparator
import it.unimi.dsi.fastutil.longs.LongHeapPriorityQueue
import it.unimi.dsi.fastutil.longs.LongHeaps
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet
import net.minecraft.client.multiplayer.ClientChunkCache
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.SectionPos
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.sbo.mod.SBO
import net.sbo.mod.SBO.mc
import net.sbo.mod.settings.categories.Debug
import net.sbo.mod.settings.categories.Performance
import java.util.concurrent.TimeUnit

/**
 * Shows fake chunks in one level (one Hub server). Chunks the server unloads are copied into the
 * [store] and replaced with a fake copy, and chunks from the store fill everything within the client
 * render distance that the server did not send (yet).
 *
 * Everything runs on the client thread except [getChunk], which render threads call too.
 */
class FakeChunkManager internal constructor(
    val level: ClientLevel,
    /** Lowercase tab list area this manager shows fake chunks for, e.g. "hub". */
    val world: String,
    private val store: MutableMap<Long, ChunkSnapshot>,
    /** Only store and fake chunks of the Hub island ([HubIsland]). */
    private val hubIslandOnly: Boolean,
) {
    @JvmField
    val chunkCache: ClientChunkCache = level.chunkSource

    private val fakeChunks = Long2ObjectMaps.synchronize(Long2ObjectOpenHashMap<FakeChunk>())
    // getChunk runs for every chunk vanilla misses, skip the locked lookup while there are none.
    @Volatile
    private var hasFakeChunks = false
    /** Client render distance around the player, fake chunks only live inside it. */
    private val view = ChunkSquare()
    private val removeOutsideView = ChunkConsumer { x, z -> unload(x, z, false) }
    /** Only fresh captures from the current vanilla unload callback can reuse the old geometry. */
    private val pendingReplacements = LongLinkedOpenHashSet()
    private val deferredReplacements = LongLinkedOpenHashSet()
    private var budgetMs = Performance.chunkCacheBudgetMs
    private var budgetNanos = TimeUnit.MILLISECONDS.toNanos(budgetMs.toLong())
    private var replacementNanos = 0L
    private val installs = object : LongHeapPriorityQueue(LongComparator { a, b ->
        distanceSquared(a).compareTo(distanceSquared(b))
    }) {
        // The center moved while the set of candidates stayed the same.
        fun reorder() = LongHeaps.makeHeap(heap, size(), comparator())
    }
    private var nextViewIndex = 0
    private var rescanView = true
    private var coversIsland = false
    private var bridgeGaps = false
    // Packet callbacks can run after diagnostics are switched off but before the next tick.
    private var stats: InstallStats? = null
        get() = field?.takeIf { Debug.chunkAndArrowDiagnostics }

    private val lightColumns = level.lightEngine as FakeLightColumnsExt
    private val blockLight = FakeLightExt.get(level.lightEngine.getLayerListener(LightLayer.BLOCK))
    private val skyLight =
        if (level.dimensionType().hasSkyLight()) FakeLightExt.get(level.lightEngine.getLayerListener(LightLayer.SKY)) else null

    init {
        // Left over from a session without the limit.
        dropOutsideArea()
    }

    /** Saved chunks from [ChunkCacheDisk] were added to the [store], show the ones in view. */
    fun onStoreLoaded() {
        dropOutsideArea()
        rescanView = true
    }

    private fun dropOutsideArea() {
        if (hubIslandOnly) store.keys.removeIf { !inArea(ChunkPos.getX(it), ChunkPos.getZ(it)) }
    }

    fun getChunk(chunkX: Int, chunkZ: Int): LevelChunk? {
        if (!hasFakeChunks) return null
        return fakeChunks[ChunkPos.pack(chunkX, chunkZ)]
    }

    val fakeChunkCount: Int get() = fakeChunks.size
    val storedChunkCount: Int get() = store.size

    private fun distanceSquared(key: Long): Int {
        val dx = ChunkPos.getX(key) - view.centerX
        val dz = ChunkPos.getZ(key) - view.centerZ
        return dx * dx + dz * dz
    }

    fun tick() {
        val profiling = Debug.chunkAndArrowDiagnostics
        if (!profiling) stats = null
        finishReplacementTick()
        val configuredBudget = Performance.chunkCacheBudgetMs
        if (configuredBudget != budgetMs) {
            stats?.let {
                if (it.immediate > 0 || it.deferred > 0 || it.fullInstalls > 0) logInstallStats()
            }
            stats = null
            budgetMs = configuredBudget
            budgetNanos = TimeUnit.MILLISECONDS.toNanos(budgetMs.toLong())
        }
        if (profiling && stats == null) stats = InstallStats(budgetMs)
        val player = mc.player ?: return
        val center = player.chunkPosition()
        val radius = mc.options.renderDistance().get()
        val fullIsland = hubIslandOnly && HubIsland.coveredBy(center.x(), center.z(), radius)
        val connect = HubChunkCache.sodiumLoaded && fullIsland && HubIslandRendering.isFiltering(level)
        if (connect != bridgeGaps) {
            SodiumCompat.setVisibilityGaps(level, connect)
            bridgeGaps = connect
        }
        // Every installed fake is inside the island mask, so none can leave a fully covering view.
        val moved = view.update(center.x(), center.z(), radius, if (fullIsland) null else removeOutsideView)
        val start = if (budgetMs != 0 || stats != null) System.nanoTime() else 0L
        if (rescanView || moved && !(coversIsland && fullIsland)) {
            installs.clear()
            nextViewIndex = 0
            rescanView = false
            stats?.let { it.scans++ }
        } else if (moved) {
            stats?.let { it.skippedScans++ }
            if (installs.size() > 1) installs.reorder()
        }
        coversIsland = fullIsland
        installMissing(start)
        stats?.let { if (HubChunkCache.sodiumLoaded) it.sampleReady(SodiumCompat.readyChunkCount(level)) }
    }

    // Packet callbacks share one allowance. Exclude time between calls, including frame waits.
    private fun finishReplacementTick() {
        if (replacementNanos > 0) stats?.timings?.replacementTick?.record(replacementNanos)
        replacementNanos = 0L
    }

    /** Keep already visible terrain ready before the renderer processes the unload. */
    fun substitutePending() {
        if (pendingReplacements.isEmpty()) return
        val timed = budgetMs != 0 || stats != null
        val start = if (timed) System.nanoTime() else 0L
        while (!pendingReplacements.isEmpty()) {
            if (budgetMs != 0 && System.nanoTime() - start >= budgetNanos - replacementNanos) break
            installIfMissing(pendingReplacements.removeFirstLong(), preserveGeometry = true)
        }
        if (timed) {
            val elapsed = System.nanoTime() - start
            replacementNanos += elapsed
            stats?.timings?.replacementCall?.record(elapsed)
        }
        if (!pendingReplacements.isEmpty()) {
            stats?.let { it.deferred += pendingReplacements.size }
            deferredReplacements.addAll(pendingReplacements)
            pendingReplacements.clear()
        }
    }

    /** Discover candidates once per view, then install them nearest first across ticks. */
    private fun installMissing(start: Long) {
        if (store.isEmpty()) return
        val left = view.centerX - view.radius
        val top = view.centerZ - view.radius
        val right = view.centerX + view.radius
        val bottom = view.centerZ + view.radius
        val minX = if (hubIslandOnly) maxOf(left, HubIsland.minX) else left
        val minZ = if (hubIslandOnly) maxOf(top, HubIsland.minZ) else top
        val maxX = if (hubIslandOnly) minOf(right, HubIsland.maxX) else right
        val maxZ = if (hubIslandOnly) minOf(bottom, HubIsland.maxZ) else bottom
        val depth = (maxZ - minZ + 1).coerceAtLeast(0)
        val viewSize = (maxX - minX + 1).coerceAtLeast(0) * depth
        if (nextViewIndex == viewSize && installs.isEmpty() && deferredReplacements.isEmpty()) return

        processInstalls(start, minX, minZ, depth, viewSize)
        stats?.timings?.backgroundTick?.record(System.nanoTime() - start)
    }

    private fun outOfTime(start: Long): Boolean {
        if (budgetMs == 0 || System.nanoTime() - start < budgetNanos) return false
        stats?.let { it.backgroundYields++ }
        return true
    }

    private fun processInstalls(start: Long, minX: Int, minZ: Int, depth: Int, viewSize: Int) {
        // A deferred handoff may already have been rendered as a hole. Repair it before discovery.
        while (!deferredReplacements.isEmpty()) {
            if (outOfTime(start)) return
            installIfMissing(deferredReplacements.removeFirstLong(), preserveGeometry = false)
        }
        while (nextViewIndex < viewSize) {
            if (outOfTime(start)) return
            val index = nextViewIndex++
            val x = minX + index / depth
            val z = minZ + index % depth
            if (inArea(x, z)) queueInstall(ChunkPos.pack(x, z))
        }
        while (!installs.isEmpty()) {
            if (outOfTime(start)) return
            installIfMissing(installs.dequeueLong(), preserveGeometry = false)
        }
    }

    private fun queueInstall(key: Long) {
        if (!store.containsKey(key) || fakeChunks.containsKey(key)) return
        val x = ChunkPos.getX(key)
        val z = ChunkPos.getZ(key)
        if (chunkCache.getChunk(x, z, ChunkStatus.FULL, false) != null) return
        installs.enqueue(key)
    }

    private fun installIfMissing(key: Long, preserveGeometry: Boolean) {
        val chunkX = ChunkPos.getX(key)
        val chunkZ = ChunkPos.getZ(key)
        if (!view.contains(chunkX, chunkZ) || fakeChunks.containsKey(key)) return
        // A real chunk can arrive while a replacement waits for the next tick.
        if (chunkCache.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false) != null) return
        val snapshot = store[key] ?: return
        val chunk = snapshot.createChunk(level, chunkX, chunkZ) ?: return
        load(chunkX, chunkZ, chunk, snapshot, preserveGeometry)
    }

    private fun load(chunkX: Int, chunkZ: Int, chunk: FakeChunk, snapshot: ChunkSnapshot, preserveGeometry: Boolean) {
        fakeChunks[ChunkPos.pack(chunkX, chunkZ)] = chunk
        hasFakeChunks = true

        lightColumns.sbo_enableFakeColumn(SectionPos.getZeroNode(chunkX, chunkZ))
        for (i in snapshot.blockLight.indices) {
            val sectionPos = SectionPos.asLong(chunkX, snapshot.minLightSection + i, chunkZ)
            blockLight?.sbo_addFakeLight(sectionPos, snapshot.blockLight[i])
            skyLight?.sbo_addFakeLight(sectionPos, snapshot.skyLight[i])
        }

        markLoaded(chunkX, chunkZ, chunk)
        level.onChunkLoaded(ChunkPos(chunkX, chunkZ))
        refreshGeometry(chunkX, chunkZ, chunk, preserveGeometry)
        if (HubChunkCache.sodiumLoaded) SodiumCompat.onFakeChunkAdded(level, chunkX, chunkZ)
    }

    private fun refreshGeometry(chunkX: Int, chunkZ: Int, chunk: FakeChunk, preserveGeometry: Boolean) {
        val filtering = HubIslandRendering.isFiltering(level)
        if (preserveGeometry) {
            stats?.let { it.immediate++ }
            if (filtering && !HubIsland.containsTerrain(chunkX, chunkZ)) return
            // The blocks and light just came from this column. Renderers can retain references to
            // the old block entities, though, so refresh their sections without dirtying neighbors.
            for ((index, section) in chunk.sections.withIndex()) {
                if (section.hasOnlyAir() || !section.maybeHas { it.hasBlockEntity() }) continue
                val y = chunk.getSectionYFromSectionIndex(index)
                level.setSectionRangeDirty(chunkX, y, chunkZ, chunkX, y, chunkZ)
                stats?.let { it.entitySections++ }
            }
        } else {
            stats?.let { it.fullInstalls++ }
            // A hidden column still supplies blocks and light to a visible neighbor one chunk away.
            if (filtering && !HubIsland.contains(chunkX, chunkZ)) return
            // Union of the 3x3x3 neighborhoods, without scheduling interior sections three times.
            level.setSectionRangeDirty(
                chunkX - 1, level.minSectionY - 1, chunkZ - 1,
                chunkX + 1, level.maxSectionY + 1, chunkZ + 1
            )
        }
    }

    /**
     * Removes a fake chunk. [willBeReplaced] means a real chunk is about to take its place: its light stays
     * until vanilla applied the real light, so the chunk never renders dark.
     */
    fun unload(chunkX: Int, chunkZ: Int, willBeReplaced: Boolean) {
        val key = ChunkPos.pack(chunkX, chunkZ)
        deferredReplacements.remove(key)
        val chunk = fakeChunks.remove(key) ?: return
        stats?.let { if (willBeReplaced) it.realArrivals++ else it.leftView++ }
        hasFakeChunks = !fakeChunks.isEmpty()
        chunk.clearAllBlockEntities()
        lightColumns.sbo_disableFakeColumn(SectionPos.getZeroNode(chunkX, chunkZ))

        val minLight = level.lightEngine.minLightSection
        val maxLight = level.lightEngine.maxLightSection
        val removeLight = Runnable {
            for (sectionY in minLight until maxLight) {
                val sectionPos = SectionPos.asLong(chunkX, sectionY, chunkZ)
                blockLight?.sbo_removeFakeLight(sectionPos)
                skyLight?.sbo_removeFakeLight(sectionPos)
            }
        }
        val lightQueue = mc.connection as? FakeLightQueueExt
        if (willBeReplaced && lightQueue != null) {
            // If it turned fake again in the meantime, that fake chunk brought its own light.
            lightQueue.sbo_queueFakeLightRemoval { if (!fakeChunks.containsKey(key)) removeLight.run() }
        } else {
            removeLight.run()
            markUnloaded(chunkX, chunkZ, chunk)
        }
        if (HubChunkCache.sodiumLoaded) SodiumCompat.onFakeChunkRemoved(level, chunkX, chunkZ, willBeReplaced)
    }

    /** Copies a real chunk before vanilla unloads it, and fakes it afterward if it is still in view. */
    fun saveRealChunk(chunkX: Int, chunkZ: Int) {
        if (!inArea(chunkX, chunkZ)) return
        val chunk = chunkCache.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false) ?: return
        if (chunk is FakeChunk) return
        val key = ChunkPos.pack(chunkX, chunkZ)
        val snapshot = ChunkSnapshot.capture(chunk)
        if (snapshot == null) {
            // With a stable island view there may be no later scan to rediscover an older copy.
            stats?.let { it.noLight++ }
            if (view.contains(chunkX, chunkZ) && store.containsKey(key)) deferredReplacements.add(key)
            return
        }
        store[key] = snapshot
        HubChunkCache.markChanged(world)
        if (!view.contains(chunkX, chunkZ)) return
        if (budgetMs == 0 || replacementNanos < budgetNanos) {
            pendingReplacements.add(key)
        } else {
            stats?.let { it.deferred++ }
            deferredReplacements.add(key)
        }
    }

    /** Vanilla replaced its chunk storage (view radius change), tell it about the fake chunks again. */
    fun remarkAllLoaded() {
        synchronized(fakeChunks) {
            for (chunk in fakeChunks.values) markLoaded(chunk.pos.x(), chunk.pos.z(), chunk)
        }
    }

    /** Sodium dropped a chunk vanilla unloaded, show it again if a fake chunk took its place. */
    fun refreshSodium(chunkX: Int, chunkZ: Int) {
        if (getChunk(chunkX, chunkZ) != null || bridgeGaps && SodiumCompat.isVisibilityGap(chunkX, chunkZ)) {
            SodiumCompat.onFakeChunkAdded(level, chunkX, chunkZ)
        }
    }

    /** Copies all real chunks that are still loaded, used when leaving the level. */
    fun captureLoaded() {
        val storage = (chunkCache as ChunkStorageExt).sbo_getStorageSquare()
        if (storage.radius < 0) return
        for (x in storage.centerX - storage.radius..storage.centerX + storage.radius) {
            for (z in storage.centerZ - storage.radius..storage.centerZ + storage.radius) saveRealChunk(x, z)
        }
        pendingReplacements.clear()
        deferredReplacements.clear()
    }

    /** [unloadFakes] is only needed while the level stays in use, a replaced level is dropped anyway. */
    fun close(unloadFakes: Boolean) {
        finishReplacementTick()
        if (unloadFakes) {
            if (bridgeGaps) SodiumCompat.setVisibilityGaps(level, false)
            val keys = synchronized(fakeChunks) { fakeChunks.keys.toLongArray() }
            for (key in keys) unload(ChunkPos.getX(key), ChunkPos.getZ(key), false)
        }
        fakeChunks.clear()
        hasFakeChunks = false
        pendingReplacements.clear()
        deferredReplacements.clear()
        installs.clear()
    }

    internal fun logInstallStats() {
        val stats = stats ?: return
        val timings = stats.timings
        val ready = if (stats.maxReady >= 0) "${stats.minReady}..${stats.maxReady}" else "n/a"
        SBO.logger.info(
            "[HubChunkCache] {} budgetMs={} fake={} stored={} sodiumReady={} bridgeGaps={} immediate={} entitySections={} " +
                "deferred={} noLight={} fullInstalls={} realArrivals={} leftView={} scans={} skippedScans={} " +
                "backgroundYields={} pending={} queued={}",
            world, budgetMs, fakeChunkCount, storedChunkCount, ready, bridgeGaps, stats.immediate, stats.entitySections,
            stats.deferred, stats.noLight, stats.fullInstalls, stats.realArrivals, stats.leftView,
            stats.scans, stats.skippedScans, stats.backgroundYields, deferredReplacements.size, installs.size()
        )
        this.stats = InstallStats(budgetMs)
        SBO.logger.info(
            "[HubChunkCache] lifetime budgetMs={} activeMs replacementTick=[{}] replacementCall=[{}] backgroundTick=[{}]",
            budgetMs, timings.replacementTick.toString(), timings.replacementCall.toString(), timings.backgroundTick.toString()
        )
    }

    private class InstallStats(budgetMs: Int) {
        val timings = ChunkCacheTimings.forBudget(budgetMs)
        var immediate = 0
        var entitySections = 0
        var deferred = 0
        var noLight = 0
        var fullInstalls = 0
        var realArrivals = 0
        var leftView = 0
        var scans = 0
        var skippedScans = 0
        var backgroundYields = 0
        var minReady = Int.MAX_VALUE
        var maxReady = -1

        fun sampleReady(count: Int) {
            minReady = minOf(minReady, count)
            maxReady = maxOf(maxReady, count)
        }
    }

    private fun inArea(chunkX: Int, chunkZ: Int): Boolean = !hubIslandOnly || HubIsland.contains(chunkX, chunkZ)

    private fun markLoaded(chunkX: Int, chunkZ: Int, chunk: LevelChunk) {
        chunkCache.addedLoadedChunks().add(ChunkPos.pack(chunkX, chunkZ))
        chunkCache.removedLoadedChunks().remove(ChunkPos.pack(chunkX, chunkZ))
        val sections = chunk.sections
        for (i in sections.indices) {
            if (!sections[i].hasOnlyAir()) continue
            val sectionPos = SectionPos.asLong(chunkX, chunk.getSectionYFromSectionIndex(i), chunkZ)
            chunkCache.addedEmptySections().add(sectionPos)
            chunkCache.removedEmptySections().remove(sectionPos)
        }
    }

    private fun markUnloaded(chunkX: Int, chunkZ: Int, chunk: LevelChunk) {
        chunkCache.removedLoadedChunks().add(ChunkPos.pack(chunkX, chunkZ))
        chunkCache.addedLoadedChunks().remove(ChunkPos.pack(chunkX, chunkZ))
        val sections = chunk.sections
        for (i in sections.indices) {
            val sectionPos = SectionPos.asLong(chunkX, chunk.getSectionYFromSectionIndex(i), chunkZ)
            if (!sections[i].hasOnlyAir()) continue
            chunkCache.removedEmptySections().add(sectionPos)
            chunkCache.addedEmptySections().remove(sectionPos)
        }
    }
}
