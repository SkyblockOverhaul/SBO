package net.sbo.mod.test

import net.sbo.mod.diana.DropMessages
import net.sbo.mod.diana.DropMessages.CustomDrop
import net.sbo.mod.utils.data.configs.diana.DianaStatsData
import net.sbo.mod.utils.data.configs.diana.DianaTrackerMayorData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DropMessagesTest {
    private val stats = DianaStatsData(mantiSinceStinger = 17, mantiSinceLsStinger = 42, mantiSinceCore = 3,
        mantiSinceLsCore = 4, minotaursSinceStick = 19, champsSinceRelic = 28)
    private val tracker = DianaTrackerMayorData(year = 1).apply {
        mobs.MANTICORE = 100
        mobs.MINOTAUR = 20
        mobs.MINOS_CHAMPION = 40
        items.FATEFUL_STINGER = 2
        items.FATEFUL_STINGER_LS = 3
        items.DAEDALUS_STICK = 1
        items.MINOS_RELIC = 4
    }

    private fun message(drop: CustomDrop, ls: Boolean = false, count: Int? = null) =
        DropMessages.formatDrop("{since} #{amount} {percentage}{lstext}", drop, 400, ls, tracker, stats, count, count)

    @Test
    fun stingerUsesItsOwnCounters() {
        assertEquals("17 #5 2.00%", message(CustomDrop.FATEFUL_STINGER))
        assertEquals("42 #5 2.00% (LS)", message(CustomDrop.FATEFUL_STINGER, true))
    }

    @Test
    fun stickAndRelicUseTheirOwnMobsAndIncludeDoubledDropsBeforeTracking() {
        assertEquals("19 #1 5.00%", message(CustomDrop.DAEDALUS_STICK))
        assertEquals("19 #3 15.00% (LS)", message(CustomDrop.DAEDALUS_STICK, true, 3))
        assertEquals("28 #4 10.00% (LS)", message(CustomDrop.MINOS_RELIC, true))
        assertEquals("28 #6 15.00%", message(CustomDrop.MINOS_RELIC, count = 6))
    }

    @Test
    fun everyCustomMessageHasTrackerCounters() {
        for (drop in CustomDrop.entries) {
            message(drop)
            message(drop, true)
        }
    }
}
