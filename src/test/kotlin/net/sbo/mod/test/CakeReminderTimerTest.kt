package net.sbo.mod.test

import net.sbo.mod.general.CakeReminderTimer
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CakeReminderTimerTest {
    private val minute = 60_000L

    @Test
    fun `one reminder on the join and then one per hour`() {
        val timer = CakeReminderTimer()
        assertTrue(timer.due(0, join = true, hourly = true))
        assertFalse(timer.due(5 * minute, join = false, hourly = true))
        assertTrue(timer.due(60 * minute, join = false, hourly = true))
        assertFalse(timer.due(119 * minute, join = false, hourly = true))
        assertTrue(timer.due(120 * minute, join = false, hourly = true))
    }

    @Test
    fun `a quick rejoin shows no second reminder`() {
        val timer = CakeReminderTimer()
        assertTrue(timer.due(0, join = true, hourly = true))
        assertFalse(timer.due(2 * minute, join = true, hourly = true))
        assertTrue(timer.due(20 * minute, join = true, hourly = true))
    }

    @Test
    fun `each reminder can be off`() {
        val hourlyOnly = CakeReminderTimer()
        assertFalse(hourlyOnly.due(0, join = false, hourly = true))
        assertTrue(hourlyOnly.due(60 * minute, join = false, hourly = true))
        val joinOnly = CakeReminderTimer()
        assertTrue(joinOnly.due(0, join = true, hourly = false))
        assertFalse(joinOnly.due(300 * minute, join = false, hourly = false))
    }
}
