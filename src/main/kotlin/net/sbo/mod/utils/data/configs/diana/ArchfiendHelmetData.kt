package net.sbo.mod.utils.data.configs.diana

/** How many of each item the High Class Archfiend Helmet doubled and deleted, by the name in its message. */
data class HelmetCounts(
    val doubled: MutableMap<String, Int> = mutableMapOf(),
    val deleted: MutableMap<String, Int> = mutableMapOf(),
)

/**
 * What the helmet did to any drop, not only Diana loot. Its own file, so none of it counts as Diana data: no past events
 * and no profile with Diana trackers come from it. The coins are never saved, the tracker prices the items live.
 */
data class ArchfiendHelmetData(
    var total: HelmetCounts = HelmetCounts(),
    var event: HelmetCounts = HelmetCounts(),
    /** The election year [event] belongs to, 0 before the first drop. */
    var eventYear: Int = 0,
    var session: HelmetCounts = HelmetCounts(),
    /** Server time of the last drop. Cloud Sync tells by it whether two PCs counted on their own, see CloudHelmet. */
    var lastTrackedAt: Long = 0,
) {
    /**
     * Counts [amount] of an item that dropped at [now]. An event of an earlier election [year] is over, a later one only
     * means that the time was off before.
     */
    fun count(item: String, amount: Int, doubled: Boolean, year: Int, now: Long) {
        if (eventYear < year) event = HelmetCounts()
        eventYear = year
        lastTrackedAt = now
        for (counts in listOf(total, event, session)) (if (doubled) counts.doubled else counts.deleted).merge(item, amount, Int::plus)
    }
}
