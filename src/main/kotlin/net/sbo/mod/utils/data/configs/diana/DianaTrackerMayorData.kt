package net.sbo.mod.utils.data.configs.diana

import net.sbo.mod.utils.game.Mayor

data class DianaTrackerMayorData(
    var year: Int = Mayor.mayorElectedYear,
    override var items: DianaItemsData = DianaItemsData(),
    override var mobs: DianaMobsData = DianaMobsData(),
    /** Server time of the last tracked drop or mob, its election year decides when the tracker resets. 0 in files from before. */
    var lastTrackedAt: Long = 0L,
) : DianaTracker {
    fun snapshot(): DianaTrackerMayorData {
        return DianaTrackerMayorData(
            year = this.year,
            items = this.items.copy(),
            mobs = this.mobs.copy(),
            lastTrackedAt = this.lastTrackedAt,
        )
    }
}
