package net.sbo.mod.test

import net.sbo.mod.diana.tracker.Claws
import net.sbo.mod.diana.tracker.Counters
import net.sbo.mod.utils.data.configs.diana.DianaTrackerSessionData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SupercraftClawsTest {
    @Test
    fun `supercraft message reads one and many claws`() {
        assertEquals(1, Claws.supercraftAmount("You Supercrafted Enchanted Ancient Claw!"))
        assertEquals(10, Claws.supercraftAmount("You Supercrafted Enchanted Ancient Claw x10!"))
        assertEquals(90, Claws.supercraftAmount("You Supercrafted Enchanted Ancient Claw x90!"))
        assertEquals(1200, Claws.supercraftAmount("You Supercrafted Enchanted Ancient Claw x1,200!"))
    }

    @Test
    fun `other messages are no supercraft`() {
        assertNull(Claws.supercraftAmount("You Supercrafted Enchanted Gold x10!"))
        assertNull(Claws.supercraftAmount("[SkyHanni] CLICK HERE to grab x90 Enchanted Ancient Claw from sacks!"))
        assertNull(Claws.supercraftAmount("Party > Alice: You Supercrafted Enchanted Ancient Claw x10!"))
    }

    @Test
    fun `supercrafted claws in a sack message are neither compact nor drop`() {
        val claws = Claws.splitSack(addedEnchanted = 10, removedClaws = 1600, supercrafted = 10)
        assertEquals(Claws.SackClaws(compacted = 0, dropped = 0), claws)
    }

    @Test
    fun `auto compact next to a supercraft still compacts`() {
        val claws = Claws.splitSack(addedEnchanted = 12, removedClaws = 1920, supercrafted = 10)
        assertEquals(Claws.SackClaws(compacted = 2, dropped = 0), claws)
    }

    @Test
    fun `a dropped enchanted claw next to a supercraft counts`() {
        val claws = Claws.splitSack(addedEnchanted = 11, removedClaws = 1600, supercrafted = 10)
        assertEquals(Claws.SackClaws(compacted = 0, dropped = 1), claws)
    }

    @Test
    fun `without a supercraft the sack works like before`() {
        assertEquals(Claws.SackClaws(compacted = 1, dropped = 0), Claws.splitSack(1, 160, 0))
        assertEquals(Claws.SackClaws(compacted = 0, dropped = 1), Claws.splitSack(1, 0, 0))
        assertEquals(Claws.SackClaws(compacted = 0, dropped = 0), Claws.splitSack(0, 320, 0))
    }

    @Test
    fun `pending claws are taken once`() {
        val pending = Claws.Pending(60_000)
        pending.add(10)
        assertEquals(4, pending.take(4))
        assertEquals(6, pending.take(10))
        assertEquals(0, pending.take(10))
    }

    @Test
    fun `pending claws are forgotten after the window`() {
        val pending = Claws.Pending(-1)
        pending.add(10)
        assertEquals(0, pending.take(10))
    }

    @Test
    fun `a supercraft turns tracked claws into enchanted ones and keeps the profit`() {
        val tracker = DianaTrackerSessionData()
        Counters.add(tracker, "ANCIENT_CLAW", 2000)
        val amount = Claws.supercraftAmount("You Supercrafted Enchanted Ancient Claw x10!")!!
        Counters.compact(tracker, "ANCIENT_CLAW", "ENCHANTED_ANCIENT_CLAW", Claws.PER_ENCHANTED, amount)
        assertEquals(400, tracker.items.ANCIENT_CLAW)
        assertEquals(10, tracker.items.ENCHANTED_ANCIENT_CLAW)
    }
}
