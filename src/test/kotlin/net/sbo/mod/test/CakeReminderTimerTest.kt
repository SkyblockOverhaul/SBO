package net.sbo.mod.test

import net.sbo.mod.general.CakeReminderTimer
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CakeReminderTimerTest {
    private val minute = 60_000L
    /** A cake that ran out before the game started. */
    private val old = listOf(-100 * minute)

    @Test
    fun `one reminder on the join and then one per hour`() {
        val timer = CakeReminderTimer()
        assertTrue(timer.due(0, join = true, hourly = true, old))
        assertFalse(timer.due(5 * minute, join = false, hourly = true, old))
        assertTrue(timer.due(60 * minute, join = false, hourly = true, old))
        assertFalse(timer.due(119 * minute, join = false, hourly = true, old))
        assertTrue(timer.due(120 * minute, join = false, hourly = true, old))
    }

    @Test
    fun `a quick rejoin shows no second reminder`() {
        val timer = CakeReminderTimer()
        assertTrue(timer.due(0, join = true, hourly = true, old))
        assertFalse(timer.due(2 * minute, join = true, hourly = true, old))
        assertTrue(timer.due(20 * minute, join = true, hourly = true, old))
    }

    @Test
    fun `each reminder can be off`() {
        val hourlyOnly = CakeReminderTimer()
        assertFalse(hourlyOnly.due(0, join = false, hourly = true, old))
        assertTrue(hourlyOnly.due(60 * minute, join = false, hourly = true, old))
        val joinOnly = CakeReminderTimer()
        assertTrue(joinOnly.due(0, join = true, hourly = false, old))
        assertFalse(joinOnly.due(300 * minute, join = false, hourly = false, old))
    }

    @Test
    fun `a cake that runs out while playing is due right away and then once per hour`() {
        val timer = CakeReminderTimer()
        val ends = listOf(5 * minute)
        assertFalse(timer.due(0, join = false, hourly = true, ends))
        assertFalse(timer.due(5 * minute - 1, join = false, hourly = true, ends))
        assertTrue(timer.due(5 * minute, join = false, hourly = true, ends))
        assertFalse(timer.due(6 * minute, join = false, hourly = true, ends))
        assertFalse(timer.due(64 * minute, join = false, hourly = true, ends))
        assertTrue(timer.due(65 * minute, join = false, hourly = true, ends))
    }

    @Test
    fun `cakes that run out shortly after each other get one reminder`() {
        val timer = CakeReminderTimer()
        val ends = listOf(5 * minute, 5 * minute + 20_000)
        assertFalse(timer.due(0, join = false, hourly = true, ends))
        assertFalse(timer.due(5 * minute, join = false, hourly = true, ends))
        assertTrue(timer.due(5 * minute + 20_000, join = false, hourly = true, ends))
        assertFalse(timer.due(5 * minute + 25_000, join = false, hourly = true, ends))
    }

    @Test
    fun `cakes that run out far apart each get a reminder`() {
        val timer = CakeReminderTimer()
        val ends = listOf(5 * minute, 15 * minute)
        assertFalse(timer.due(0, join = false, hourly = true, ends))
        assertTrue(timer.due(5 * minute, join = false, hourly = true, ends))
        assertFalse(timer.due(10 * minute, join = false, hourly = true, ends))
        assertTrue(timer.due(15 * minute, join = false, hourly = true, ends))
    }

    @Test
    fun `a cake that ran out during a break is due on the quick rejoin`() {
        val timer = CakeReminderTimer()
        val ends = listOf(-minute, 3 * minute)
        assertTrue(timer.due(0, join = true, hourly = true, ends))
        assertTrue(timer.due(5 * minute, join = true, hourly = true, ends))
        assertFalse(timer.due(6 * minute, join = true, hourly = true, ends))
    }

    @Test
    fun `nothing is due while the cakes are active or unknown`() {
        val timer = CakeReminderTimer()
        assertFalse(timer.due(0, join = false, hourly = true, emptyList()))
        assertFalse(timer.due(90 * minute, join = false, hourly = true, emptyList()))
        assertFalse(timer.due(91 * minute, join = false, hourly = true, listOf(500 * minute)))
    }

    @Test
    fun `another profile starts over, the same one does not`() {
        val timer = CakeReminderTimer()
        assertFalse(timer.switchTo("a"))
        assertTrue(timer.due(0, join = true, hourly = true, old))
        assertFalse(timer.switchTo("a"))
        assertFalse(timer.due(2 * minute, join = true, hourly = true, old))
        assertTrue(timer.switchTo("b"))
        assertTrue(timer.due(3 * minute, join = true, hourly = true, old))
        assertFalse(timer.due(62 * minute, join = false, hourly = true, old))
        assertTrue(timer.due(63 * minute, join = false, hourly = true, old))
    }
}
