package net.sbo.mod.test

import net.sbo.mod.overlays.DianaLoot
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.utils.data.configs.diana.DianaTrackerSessionData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Isolated

@Isolated
class DianaLootTest {
    @Test
    fun npcOnlyShowsLeveledCoinsWithoutAddingCoaProfit() {
        val tracker = DianaTrackerSessionData()
        tracker.items.COA_COINS = 88_086_415L
        tracker.items.COINS = 1_234L
        val previous = Trackers.priceSource
        try {
            Trackers.priceSource = Trackers.PriceSource.NPC_ONLY
            val row = DianaLoot.coaRow(tracker, hidden = false)
            assertEquals("88.1m", row.value)
            assertEquals("-", row.price)
            assertEquals(0L, DianaLoot.coaProfit(tracker))
            assertEquals(1_234L, DianaLoot.shownProfit(tracker))
        } finally {
            Trackers.priceSource = previous
        }
    }
}
