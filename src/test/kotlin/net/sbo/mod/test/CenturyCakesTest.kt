package net.sbo.mod.test

import net.sbo.mod.diana.guide.CakeRead
import net.sbo.mod.diana.guide.CenturyCakes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class CenturyCakesTest {
    @Test
    fun `a new cake and a refreshed cake are read`() {
        assertEquals("Magic Find" to 48, CenturyCakes.eaten("Yum! You gain +1✯ Magic Find for 48 hours!"))
        assertEquals("Magic Find" to 48, CenturyCakes.eaten("Big Yum! You refresh +1✯ Magic Find for 48 hours!"))
        assertEquals("Magic Find" to 48, CenturyCakes.eaten("Yum! You gain +1 Magic Find ✯ for 48 hours!"))
        assertEquals("Tracking" to 48, CenturyCakes.eaten("Yum! You gain +1 Tracking for 48 hours!"))
    }

    @Test
    fun `other messages are no cake`() {
        assertNull(CenturyCakes.eaten("Party > Alice: Yum! You gain +1✯ Magic Find for 48 hours!"))
        assertNull(CenturyCakes.eaten("Yum! That was tasty!"))
    }

    @Test
    fun `a cake ends after its hours`() {
        assertEquals(48 * 3_600_000L + 5, CakeRead(5, 48).endsAt)
    }
}
