package net.sbo.mod.partyfinder

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.sbo.mod.SBO.logger
import net.sbo.mod.diana.guide.menus.PetReader
import net.sbo.mod.partyfinder.api.BphRecordProfile
import net.sbo.mod.partyfinder.api.EventRecordData
import net.sbo.mod.partyfinder.api.PartyFinderApi
import net.sbo.mod.utils.AFK_TIMEOUT_SECONDS
import net.sbo.mod.utils.HypixelModApi
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.ProfileData
import net.sbo.mod.utils.data.SboFolder
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.DisconnectEvent
import net.sbo.mod.utils.events.impl.game.GameCloseEvent
import net.sbo.mod.utils.game.Mayor
import net.sbo.mod.utils.time.TimeUtil
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.concurrent.Executors
import net.sbo.mod.utils.events.annotations.SboModule

/**
 * Burrows and playtime of each SkyBlock profile per mayor term, counted apart from the Diana trackers.
 *
 * Playtime counts from one tracked activity to the next when they are at most the trackers' AFK timeout apart.
 *
 * File `config/sbo/<uuid>/eventRecord.dat`: a short notice, a line with `---`, then the JSON as Base64:
 * ```
 * { "uuid": "<account>", "profiles": { "<profile id>": { "<mayor year>": { "burrows": 0, "playtimeMs": 0, "griffin": {}, "mobs": {} } } } }
 * ```
 * `griffin` splits the burrows by the rarity of the summoned Griffin, `COMMON` without one and `UNKNOWN` while SBO does
 * not know the summoned pet. `mobs` counts the burrows that spawned a mob the same way.
 * Only the current and the last mayor term are kept. A file of another account starts over.
 *
 * Modifying this code can get you banned from the SBO API.
 */
@SboModule
internal object EventRecord {
    internal const val FILE = "eventRecord.dat"
    private const val SEPARATOR = "---"
    private val NOTICE = listOf(
        "SBO event record. Do not edit, move or copy this file.",
        "Changes to this file can get you banned from the SBO API.",
    )
    internal const val GAP_LIMIT_MS = AFK_TIMEOUT_SECONDS * 1000L
    private const val SAVE_EVERY_TICKS = 20 * 30
    private const val SYNC_RETRY_MS = 60_000L

    internal const val UNKNOWN_GRIFFIN = "UNKNOWN"
    internal const val NO_GRIFFIN = "COMMON"

    internal data class Counts(
        val burrows: Long = 0,
        val playtimeMs: Long = 0,
        val griffin: Map<String, Long> = emptyMap(),
        val mobs: Map<String, Long> = emptyMap(),
    )

    /** Profile id to mayor year to counts. */
    private var profiles: MutableMap<String, MutableMap<Int, Counts>> = mutableMapOf()
    private var owner = ""
    /** Profiles and terms that had no counts in the file. Everything counted for them is new play. */
    private val startedHere = mutableSetOf<Pair<String, Int>>()
    private var lastActivityAt: Long? = null
    private var lastActivityKey: Pair<String, Int>? = null
    @Volatile private var dirty = false
    @Volatile private var syncedFor: String? = null
    internal val synced: Boolean get() = syncedFor == SboFolder.uuid
    private var syncTriedAt = 0L

    private val saver = Executors.newSingleThreadExecutor { Thread(it, "SBO event record saves").apply { isDaemon = true } }

    internal fun init() {
        Register.onTick(SAVE_EVERY_TICKS) { if (dirty) save() }
    }

    private fun counting(): Boolean =
        Mayor.mayorElectedYear != 0 && !HypixelModApi.isAlpha && !DataManager.alphaActive && SboFolder.sameAccount() &&
            ProfileData.current != ProfileData.UNASSIGNED

    @Synchronized
    internal fun onTracked(burrows: Int, now: Long = TimeUtil.currentTimeMillis(), griffin: String = summonedGriffin()) {
        updateCounts { key, counts ->
            val playtime = if (lastActivityKey == key) addedPlaytime(lastActivityAt, now, GAP_LIMIT_MS) else 0L
            lastActivityAt = now
            lastActivityKey = key
            added(counts, burrows, playtime, griffin)
        }
    }

    /** The burrow itself and the kill are tracked separately. */
    @Synchronized
    internal fun onMobBurrow(griffin: String = summonedGriffin()) {
        updateCounts { _, counts -> counts.copy(mobs = plus(counts.mobs, griffin, 1)) }
    }

    private fun updateCounts(change: (key: Pair<String, Int>, counts: Counts) -> Counts) {
        if (!counting()) return
        ensureLoaded()
        val key = ProfileData.current to Mayor.mayorElectedYear
        val years = profiles.getOrPut(key.first) { mutableMapOf() }
        if (key.second !in years) startedHere += key
        years[key.second] = change(key, years[key.second] ?: Counts())
        dirty = true
    }

    @Synchronized
    internal fun eventProfiles(year: Int): List<BphRecordProfile> {
        ensureLoaded()
        return profiles.mapNotNull { (id, years) ->
            years[year]?.takeIf { it.burrows > 0 || it.playtimeMs > 0 }?.let {
                BphRecordProfile(
                    id, DataManager.profileName(id), it.burrows, it.playtimeMs, it.griffin.ifEmpty { null }, it.mobs.ifEmpty { null },
                )
            }
        }
    }

    @Synchronized
    internal fun current(year: Int): Counts {
        ensureLoaded()
        return profiles[ProfileData.current]?.get(year) ?: Counts()
    }

    /**
     * Once per game and account: merges the server's copy of the record into the local counts, e.g. on a second PC or
     * after the file was lost. The callback runs on the HTTP thread.
     */
    internal fun syncWithServer(now: Long = TimeUtil.currentTimeMillis(), onSynced: () -> Unit) {
        val account = synchronized(this) {
            ensureLoaded()
            if (synced || now - syncTriedAt < SYNC_RETRY_MS) return
            syncTriedAt = now
            owner
        }
        PartyFinderApi.eventRecord(onError = { error ->
            logger.info("[SBO] Event record not synced: ${error.code}")
        }) { copy ->
            if (merge(copy, account)) onSynced()
        }
    }

    @Synchronized
    private fun merge(copy: EventRecordData, account: String): Boolean {
        ensureLoaded()
        if (owner != account || synced) return false
        val year = copy.mayorYear
        copy.profiles.forEach { remote ->
            val years = profiles.getOrPut(remote.id) { mutableMapOf() }
            val server = Counts(remote.burrows, remote.playtimeMs)
            years[year] = merged(years[year] ?: Counts(), server, remote.id to year in startedHere)
        }
        syncedFor = account
        dirty = true
        return true
    }

    @SboEvent
    fun onDisconnect(event: DisconnectEvent) {
        synchronized(this) { lastActivityAt = null }
        if (dirty) save()
    }

    @SboEvent
    fun onGameClose(event: GameCloseEvent) {
        // The game doesn't wait for the background thread, so the queued saves finish first and the last one runs here
        saver.submit {}.get()
        if (dirty) prepareSave()?.run()
    }

    private fun file(): Path = SboFolder.root.resolve(owner).resolve(FILE)

    @Synchronized
    private fun ensureLoaded() {
        val uuid = SboFolder.uuid
        if (uuid.isEmpty() || uuid == owner) return
        owner = uuid
        startedHere.clear()
        syncedFor = null
        syncTriedAt = 0L
        lastActivityAt = null
        lastActivityKey = null
        profiles = runCatching { decode(Files.readString(file(), StandardCharsets.UTF_8), uuid) }.getOrNull()?.toMutableMap()
            ?.mapValues { (_, years) -> years.toMutableMap() }?.toMutableMap() ?: mutableMapOf()
    }

    private fun save() {
        prepareSave()?.let(saver::execute)
    }

    /** Encodes the record under the lock, the returned write runs without it. */
    @Synchronized
    private fun prepareSave(): Runnable? {
        if (owner.isEmpty()) return null
        val year = Mayor.mayorElectedYear
        if (year != 0) profiles = prune(profiles, year).mapValues { (_, years) -> years.toMutableMap() }.toMutableMap()
        val target = file()
        val text = encode(owner, profiles)
        dirty = false
        return Runnable { write(target, text) }
    }

    private fun write(target: Path, text: String) {
        try {
            Files.createDirectories(target.parent)
            val temp = target.resolveSibling("$FILE.tmp")
            Files.writeString(temp, text, StandardCharsets.UTF_8)
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: Exception) {
            dirty = true
            logger.warn("[SBO] Event record not saved: ${e.message}")
        }
    }

    private fun summonedGriffin(): String {
        val summoned = PetReader.summonedPet() ?: return UNKNOWN_GRIFFIN
        return summoned.pet?.takeIf { it.type == "GRIFFIN" }?.tier ?: NO_GRIFFIN
    }

    internal fun added(counts: Counts, burrows: Int, playtime: Long, griffin: String): Counts {
        val split = if (burrows > 0) plus(counts.griffin, griffin, burrows.toLong()) else counts.griffin
        return counts.copy(burrows = counts.burrows + burrows, playtimeMs = counts.playtimeMs + playtime, griffin = split)
    }

    private fun plus(counts: Map<String, Long>, key: String, n: Long): Map<String, Long> = counts + (key to (counts[key] ?: 0L) + n)

    private fun sum(a: Map<String, Long>, b: Map<String, Long>): Map<String, Long> = (a.keys + b.keys).associateWith { (a[it] ?: 0L) + (b[it] ?: 0L) }

    internal fun addedPlaytime(last: Long?, now: Long, gapLimit: Long): Long {
        if (last == null || now <= last) return 0L
        val gap = now - last
        return if (gap <= gapLimit) gap else 0L
    }

    /**
     * Merges the local counts with the server's copy. Counts that started from zero in this game are new play and get
     * added. Counts from a file cover the same play, so the higher one wins.
     */
    internal fun merged(local: Counts, server: Counts, startedHere: Boolean): Counts =
        if (startedHere) {
            Counts(
                server.burrows + local.burrows, server.playtimeMs + local.playtimeMs, sum(server.griffin, local.griffin),
                sum(server.mobs, local.mobs),
            )
        } else {
            higher(local, server)
        }

    internal fun higher(a: Counts, b: Counts): Counts =
        if (b.burrows > a.burrows || b.burrows == a.burrows && b.playtimeMs > a.playtimeMs) b else a

    internal fun prune(all: Map<String, Map<Int, Counts>>, year: Int): Map<String, Map<Int, Counts>> =
        all.mapValues { (_, years) -> years.filterKeys { it == year || it == year - 1 } }.filterValues { it.isNotEmpty() }

    internal fun encode(uuid: String, all: Map<String, Map<Int, Counts>>): String {
        val json = JsonObject().apply {
            addProperty("uuid", uuid)
            add("profiles", JsonObject().apply {
                all.forEach { (id, years) ->
                    add(id, JsonObject().apply {
                        years.forEach { (year, c) ->
                            add(year.toString(), JsonObject().apply {
                                addProperty("burrows", c.burrows)
                                addProperty("playtimeMs", c.playtimeMs)
                                if (c.griffin.isNotEmpty()) add("griffin", counts(c.griffin))
                                if (c.mobs.isNotEmpty()) add("mobs", counts(c.mobs))
                            })
                        }
                    })
                }
            })
        }
        val body = Base64.getEncoder().encodeToString(json.toString().toByteArray(StandardCharsets.UTF_8))
        return (NOTICE + SEPARATOR + body).joinToString("\n", postfix = "\n")
    }

    internal fun decode(text: String, uuid: String): Map<String, Map<Int, Counts>>? = runCatching {
        val body = text.substringAfter("\n$SEPARATOR\n", "").trim()
        if (body.isEmpty()) return null
        val json = JsonParser.parseString(String(Base64.getDecoder().decode(body), StandardCharsets.UTF_8)).asJsonObject
        if (json.get("uuid")?.asString != uuid) return null
        val profiles = json.getAsJsonObject("profiles") ?: return null
        profiles.entrySet().associate { (id, years) ->
            id to (years as JsonObject).entrySet().mapNotNull { (year, counts) ->
                val c = counts as? JsonObject ?: return@mapNotNull null
                val burrows = c.get("burrows")?.asLong ?: 0L
                val playtime = c.get("playtimeMs")?.asLong ?: 0L
                year.toIntOrNull()?.takeIf { burrows >= 0 && playtime >= 0 }
                    ?.let { it to Counts(burrows, playtime, counts(c.get("griffin")), counts(c.get("mobs"))) }
            }.toMap()
        }
    }.getOrNull()

    private fun counts(all: Map<String, Long>): JsonObject = JsonObject().apply { all.forEach { (k, n) -> addProperty(k, n) } }

    private fun counts(json: JsonElement?): Map<String, Long> = (json as? JsonObject)?.entrySet()
        ?.mapNotNull { (k, n) -> runCatching { n.asLong }.getOrNull()?.takeIf { it > 0 }?.let { k to it } }?.toMap().orEmpty()
}
