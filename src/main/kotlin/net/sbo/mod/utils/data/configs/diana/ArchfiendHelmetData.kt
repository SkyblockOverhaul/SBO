package net.sbo.mod.utils.data.configs.diana

/** How many of each item the High Class Archfiend Helmet doubled and deleted, by the name in its message. */
data class HelmetCounts(
    val doubled: MutableMap<String, Int> = mutableMapOf(),
    val deleted: MutableMap<String, Int> = mutableMapOf(),
)

/**
 * What the helmet did to any drop, not only Diana loot. A tracker of its own with its own file and resets. None of it
 * counts as Diana data: no past events and no profile with Diana trackers come from it. The coins are never saved, the
 * tracker prices the items live.
 */
data class ArchfiendHelmetData(
    val total: HelmetCounts = HelmetCounts(),
    /** Since the mayor of [electionYear] was elected. */
    var year: HelmetCounts = HelmetCounts(),
    /** The SkyBlock year [year] belongs to, 0 before the first drop. */
    var electionYear: Int = 0,
    var session: HelmetCounts = HelmetCounts(),
    /** Server time of the last drop. Cloud Sync tells by it whether two PCs counted on their own, see CloudHelmet. */
    var lastTrackedAt: Long = 0,
) {
    /**
     * Counts [amount] of an item that dropped at [now]. The counts of an earlier election [year] are over. A later one
     * only means that the time was off before.
     */
    fun count(item: String, amount: Int, doubled: Boolean, year: Int, now: Long) {
        if (electionYear < year) this.year = HelmetCounts()
        electionYear = year
        lastTrackedAt = now
        for (counts in listOf(total, this.year, session)) (if (doubled) counts.doubled else counts.deleted).merge(item, amount, Int::plus)
    }

    /** The counts of the [current] election year. Empty once a new mayor was elected, before the first drop of that year. */
    fun yearOf(current: Int): HelmetCounts = if (electionYear < current) HelmetCounts() else year
}
