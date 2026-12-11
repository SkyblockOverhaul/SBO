package net.sbo.mod.utils.data.configs.diana

interface DianaTracker {
    var items: DianaItemsData
    var mobs: DianaMobsData

    fun reset(): DianaTracker {
        items = DianaItemsData()
        mobs = DianaMobsData()
        if (this is DianaTrackerMayorData) {
            year = 0
            lastTrackedAt = 0L
        }
        return this
    }

    fun getAmountOf(itemId: String): Int =
        ITEM_COUNT_GETTERS[itemId]?.invoke(items)
            ?: (ITEM_PROPERTIES[itemId]?.get(items) as? Number)?.toInt()
            ?: 0
}
