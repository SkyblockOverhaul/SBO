package net.sbo.mod.utils.data

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import net.sbo.mod.utils.data.configs.diana.DianaStatsData
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.floor

/**
 * Diana data per SkyBlock profile, inside the same files as before.
 *
 * Per profile: the three trackers, the past events and the drop counters (mobs since Inquisitor, best Magic Find...).
 * Everything else in the account folder (settings, achievements, overlays, party finder...) is the same on every
 * profile, see SboFolder.
 *
 * ```
 * dianaTrackerTotal.json, dianaTrackerMayor.json, dianaTrackerSession.json, pastDianaEvents.json, dianaStats.json:
 * {
 *   "profiles": { "<profile id>": { ...that profile's tracker, past events or drop counters... } }
 * }
 * ```
 *
 * The drop counters were in SboData.json before, the first start moves them to dianaStats.json ([statsFromSboData]).
 *
 * SBO 0.8 and older never read these files, they use the old files in config/sbo (see SboFolder). For their cloud
 * save, Cloud Sync adds all profiles up ([oldFormat]).
 *
 * The DataManager fields (dianaTrackerTotalData...) always hold the profile the player is on ([current]), so the rest
 * of the mod does not need to know about profiles. The other profiles stay as JSON until the player switches to them.
 * Hypixel names the profile in chat after every SkyBlock join ("Profile ID: ..."). Until then, e.g. in the main menu,
 * the last profile of this account is shown.
 *
 * Data from before the profiles has no profile: it is [UNASSIGNED] and the first profile without data of its own that
 * the player joins takes it over. SBO then asks in chat which profile it belongs to, see DataManager.askAboutOldData.
 */
internal object ProfileData {
    const val UNASSIGNED = "unassigned"
    private const val PROFILES = "profiles"

    const val TOTAL = "dianaTrackerTotal.json"
    const val MAYOR = "dianaTrackerMayor.json"
    const val SESSION = "dianaTrackerSession.json"
    const val PAST_EVENTS = "pastDianaEvents.json"
    const val STATS = "dianaStats.json"
    val FILES = setOf(TOTAL, MAYOR, SESSION, PAST_EVENTS, STATS)

    /** The profile whose data the DataManager fields hold. Changed only on the data saver thread, see DataManager. */
    @Volatile var current: String = UNASSIGNED
        internal set

    /** File name (without folder) to profile id to that profile's JSON, for every profile but [current]. */
    private val others = ConcurrentHashMap<String, MutableMap<String, JsonObject>>()

    fun isProfileFile(fileName: String) = baseName(fileName) in FILES

    private fun baseName(fileName: String) = fileName.substringAfterLast('/')

    internal fun othersOf(fileName: String): MutableMap<String, JsonObject> =
        others.getOrPut(baseName(fileName)) { ConcurrentHashMap() }

    /** The profile ids that have data in any of the files, [current] included. */
    fun profiles(): Set<String> = others.values.flatMap { it.keys }.toSet() + current

    /** Load: the tree of the [current] profile. The other profiles of the file are kept until the next save. */
    fun split(fileName: String, tree: JsonObject): JsonObject {
        val (mine, rest) = splitTree(tree, current)
        othersOf(fileName).apply { clear(); putAll(rest) }
        return mine
    }

    /** Save: the tree of the [current] profile together with all other profiles of the file. */
    fun join(fileName: String, currentTree: JsonObject): JsonObject = joinTree(current, currentTree, othersOf(fileName))

    /** Forgets the other profiles of a file, e.g. all sessions when the game restarts. */
    fun clearOthers(fileName: String) = othersOf(fileName).clear()

    // === PURE PARTS, also used by Cloud Sync and the tests ===

    /**
     * The tree of profile [id] and the trees of all other profiles. A file without profiles is from before them, it
     * belongs to [id] as a whole (which is [UNASSIGNED] until the first profile took it over).
     */
    internal fun splitTree(tree: JsonObject, id: String): Pair<JsonObject, Map<String, JsonObject>> {
        val copy = tree.deepCopy()
        val profiles = copy.remove(PROFILES) as? JsonObject ?: return copy to emptyMap()
        val all = profiles.entrySet().mapNotNull { (key, value) -> (value as? JsonObject)?.let { key to it } }.toMap()
        return (all[id] ?: JsonObject()) to all - id
    }

    internal fun hasProfiles(tree: JsonObject) = tree.get(PROFILES) is JsonObject

    internal fun joinTree(id: String, currentTree: JsonObject, others: Map<String, JsonObject>): JsonObject {
        val all = LinkedHashMap(others)
        all[id] = currentTree.deepCopy().apply { remove(PROFILES); remove("seal") }
        return JsonObject().apply { add(PROFILES, JsonObject().apply { all.forEach { (key, value) -> add(key, value) } }) }
    }

    /** A file the way SBO 0.8 and older read it, for their cloud save: all profiles added up ([summary]). */
    internal fun oldFormat(fileName: String, tree: JsonObject): JsonObject {
        if (!hasProfiles(tree)) return tree
        val profiles = (tree.get(PROFILES) as JsonObject).entrySet().mapNotNull { (_, value) -> value as? JsonObject }
        return summary(baseName(fileName), profiles)
    }

    /** What SBO 0.7 and 0.8 read: every profile added up, for the event tracker only the profiles of the newest event. */
    internal fun summary(fileName: String, profiles: Collection<JsonObject>): JsonObject {
        if (fileName == PAST_EVENTS) {
            val events = JsonArray()
            profiles.forEach { profile -> (profile.get("events") as? JsonArray)?.forEach(events::add) }
            return JsonObject().apply { add("events", events) }
        }
        val counted = if (fileName == MAYOR) {
            val year = profiles.maxOfOrNull { number(it, "year") } ?: 0.0
            profiles.filter { number(it, "year") == year }
        } else profiles.toList()
        if (counted.size == 1) return counted.single().deepCopy()
        val out = JsonObject()
        counted.flatMap { it.keySet() }.distinct().forEach { key ->
            val values = counted.mapNotNull { it.get(key) }
            out.add(key, when (key) {
                "items", "mobs" -> addUp(values.filterIsInstance<JsonObject>())
                "edited" -> JsonPrimitive(values.any { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean && it.asBoolean })
                "year", "lastTrackedAt" -> JsonPrimitive(values.maxOf { numberOf(it) }.toLong())
                // Goes up with a reset on any profile, so the SBO server still sees every reset
                "resetCount" -> JsonPrimitive(values.sumOf { numberOf(it) }.toLong())
                else -> values.first()
            })
        }
        return out
    }

    /**
     * Counters are added up. -1 means "not set" (the CoA time of old data), it only stays when no profile has a value.
     */
    private fun addUp(objects: List<JsonObject>): JsonObject {
        val out = JsonObject()
        objects.flatMap { it.keySet() }.distinct().forEach { key ->
            val values = objects.mapNotNull { it.get(key) }
            val numbers = values.filter { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }.map { it.asDouble }
            if (numbers.size != values.size) return@forEach out.add(key, values.first())
            val set = numbers.filter { it >= 0 }
            val sum = if (set.isEmpty()) numbers.min() else set.sum()
            out.add(key, JsonPrimitive(if (sum == floor(sum)) sum.toLong() else sum))
        }
        return out
    }

    /** 0, false, "" or nothing in it. */
    private fun isUnset(value: JsonElement): Boolean = when {
        value.isJsonNull -> true
        value is JsonObject -> value.size() == 0
        value is JsonArray -> value.isEmpty
        value.asJsonPrimitive.isBoolean -> !value.asBoolean
        value.asJsonPrimitive.isNumber -> value.asDouble <= 0
        else -> value.asString.isEmpty()
    }

    private fun number(tree: JsonObject, key: String): Double = tree.get(key)?.let(::numberOf) ?: 0.0

    private fun numberOf(element: JsonElement): Double =
        runCatching { if (element.isJsonPrimitive && element.asJsonPrimitive.isNumber) element.asDouble else 0.0 }.getOrDefault(0.0)

    /** True when a tracker, past events or drop counters tree counted nothing. */
    internal fun isEmpty(fileName: String, tree: JsonObject): Boolean {
        if (baseName(fileName) == PAST_EVENTS) return (tree.get("events") as? JsonArray)?.isEmpty != false
        if (baseName(fileName) == STATS) return tree.entrySet().all { (_, value) -> isUnset(value) }
        return listOf("items", "mobs").all { part ->
            (tree.get(part) as? JsonObject)?.entrySet()?.all { (key, value) -> key in COA_MARKS || numberOf(value) <= 0 } != false
        }
    }

    /** What the Crown of Avarice overlay notes as soon as the crown is worn, also on a profile without any Diana data. */
    private val COA_MARKS = setOf("COA Start Coins", "CoA Time")

    // === DIANA STATS: the drop counters, in SBO Data before ===

    /** The fields of [DianaStatsData], by their name in the files. */
    val STATS_FIELDS: List<String> = DianaStatsData::class.java.declaredFields
        .filter { !Modifier.isStatic(it.modifiers) }.map { it.name }

    /** The drop counters an SBO Data tree from before dianaStats.json has, null if it has none. */
    internal fun statsOf(sboData: JsonObject): JsonObject? =
        JsonObject().apply { STATS_FIELDS.forEach { name -> sboData.get(name)?.let { add(name, it) } } }.takeIf { it.size() > 0 }

    /**
     * dianaStats.json made from the SBO Data of SBO 0.8 or older: its counters are data from before the profiles
     * ([UNASSIGNED]) and go to the first profile like the trackers. Null if it has no counters.
     */
    internal fun statsFromSboData(sboData: JsonObject): JsonObject? {
        val counters = statsOf(sboData) ?: return null
        return JsonObject().apply { add(PROFILES, JsonObject().apply { add(UNASSIGNED, counters) }) }
    }

    // === BPH ===

    /** One profile's event tracker for the BPH report, see [eventProfiles]. */
    internal data class EventProfile(val id: String, val burrows: Long, val playtimeMs: Long, val resetCount: Int, val edited: Boolean)

    /**
     * The event tracker of [year] of each profile, for the BPH report: the SBO server judges every profile on its own and
     * compares it with Hypixel's burrows of that profile. [current] is the tracker of the profile the player is on
     * ([currentId]), with [currentPlaytimeMs] from its running timer. Profiles still on an older event are left out.
     */
    internal fun eventProfiles(
        year: Int,
        currentId: String,
        current: JsonObject,
        currentPlaytimeMs: Long,
        others: Map<String, JsonObject> = othersOf(MAYOR),
    ): List<EventProfile> = (listOf(Triple(currentId, current, currentPlaytimeMs)) + others.map { (id, tree) -> Triple(id, tree, null) })
        .filter { (_, tree, _) -> number(tree, "year").toInt() == year }
        .map { (id, tree, playtime) ->
            val items = tree.get("items") as? JsonObject ?: JsonObject()
            EventProfile(
                id,
                number(items, "Total Burrows").toLong(),
                playtime ?: number(items, "time").toLong(),
                number(tree, "resetCount").toInt(),
                tree.get("edited")?.takeIf { it.isJsonPrimitive }?.asBoolean == true,
            )
        }
}
