package net.sbo.mod.utils.data.cloud

import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive

/**
 * Merges the total, year and session of archfiendHelmet.json (see ArchfiendHelmetData), for [CloudDiff].
 *
 * Both PCs count on their own, so what each of them counted since the last sync is added up, also when that is equal on
 * both. Two files with the same time of the last drop hold the same drops, nothing is added there.
 */
internal object CloudHelmet {
    private const val YEAR = "year"
    private const val ELECTION_YEAR = "electionYear"
    private const val LAST_TRACKED = "lastTrackedAt"
    private val PARTS = listOf("total", YEAR, "session")
    private val KINDS = listOf("doubled", "deleted")

    /**
     * The merged file. A part that the player has to pick is missing in it. Of two SkyBlock years only the newer one goes on,
     * the older one is still in the total. [base]: the last sync, null if unknown.
     */
    fun merge(pc: JsonObject, cloud: JsonObject, base: JsonObject?): JsonObject {
        val pcYear = number(pc, ELECTION_YEAR)
        val cloudYear = number(cloud, ELECTION_YEAR)
        val year = maxOf(pcYear, cloudYear)
        val sameDrops = number(pc, LAST_TRACKED) == number(cloud, LAST_TRACKED)
        val out = JsonObject()
        for (part in PARTS) {
            val here = counts(pc, part)
            val there = counts(cloud, part)
            val merged = when {
                part == YEAR && pcYear != cloudYear -> if (pcYear > cloudYear) here else there
                else -> {
                    val endedSince = part == YEAR && base != null && number(base, ELECTION_YEAR) < year
                    mergeCounts(here, there, if (endedSince) emptyMap() else base?.let { counts(it, part) }, sameDrops)
                }
            } ?: continue
            out.add(part, toJson(merged))
        }
        out.addProperty(ELECTION_YEAR, year)
        out.addProperty(LAST_TRACKED, maxOf(number(pc, LAST_TRACKED), number(cloud, LAST_TRACKED)))
        return out
    }

    /**
     * null if SBO cannot decide it: both sides counted, and one of them was reset in between or the last sync is unknown.
     * With [sameDrops] counts still differ when one side was reset after them, or when it has the counts of both PCs already.
     */
    private fun mergeCounts(pc: Map<Item, Long>, cloud: Map<Item, Long>, base: Map<Item, Long>?, sameDrops: Boolean): Map<Item, Long>? {
        fun wasReset(side: Map<Item, Long>) = base.orEmpty().any { (item, count) -> (side[item] ?: 0L) < count }
        return when {
            pc == base -> cloud
            cloud == base -> pc
            base == null -> if (pc.isEmpty()) cloud else if (cloud.isEmpty() || pc == cloud) pc else null
            sameDrops -> listOf(pc, cloud).sortedBy { it.values.sum() }.let { (less, more) -> if (wasReset(less)) less else more }
            wasReset(pc) || wasReset(cloud) -> pc.takeIf { it == cloud }
            else -> (pc.keys + cloud.keys).associateWith { (pc[it] ?: 0L) + (cloud[it] ?: 0L) - (base[it] ?: 0L) }
        }
    }

    /** An item and whether it was doubled or deleted. */
    private data class Item(val kind: String, val name: String)

    private fun counts(tree: JsonObject, part: String): Map<Item, Long> = KINDS.flatMap { kind ->
        val items = (tree.get(part) as? JsonObject)?.get(kind) as? JsonObject ?: return@flatMap emptyList()
        items.keySet().map { Item(kind, it) to number(items, it) }
    }.filter { (_, count) -> count > 0 }.toMap()

    private fun toJson(counts: Map<Item, Long>): JsonObject = JsonObject().apply {
        KINDS.forEach { kind ->
            add(kind, JsonObject().apply { counts.forEach { (item, count) -> if (item.kind == kind) addProperty(item.name, count) } })
        }
    }

    private fun number(tree: JsonObject, key: String): Long = (tree.get(key) as? JsonPrimitive)?.takeIf { it.isNumber }?.asLong ?: 0L
}
