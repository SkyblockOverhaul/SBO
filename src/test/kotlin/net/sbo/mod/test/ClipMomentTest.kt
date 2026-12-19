package net.sbo.mod.test

import net.sbo.mod.utils.clips.ClipMoment
import net.sbo.mod.utils.clips.ClipPart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ClipMomentTest {
    private val chimera = ClipPart.drop("Chimera Drop", 2)
    private val dye = ClipPart.drop("Mythological Dye Drop", 2)
    private fun achievement(name: String) = ClipPart.achievement(name)

    @Test
    fun `one drop keeps its name`() {
        assertEquals("Chimera Drop #2", ClipPart.title(listOf(chimera)))
    }

    @Test
    fun `the first drop leads, other drops by name and achievements as a count`() {
        val parts = listOf(achievement("Inquisitor Double Trouble"), chimera, achievement("Back-to-Back Chimera"), dye, achievement("Back-to-Back Goat"))
        assertEquals("Chimera Drop #2 + Mythological Dye, 3 achievements", ClipPart.title(parts))
        assertEquals("Chimera Drop #2 + 1 achievement", ClipPart.title(listOf(chimera, achievement("Back-to-Back Chimera"))))
    }

    @Test
    fun `without a drop the first achievement leads`() {
        assertEquals("Achievement Back-to-Back Stick", ClipPart.title(listOf(achievement("Back-to-Back Stick"))))
        assertEquals("Achievement Back-to-Back Stick + 2 more", ClipPart.title(listOf(achievement("Back-to-Back Stick"), achievement("A"), achievement("B"))))
        assertEquals("Clip", ClipPart.title(emptyList()))
    }

    private var now = 0L
    private val moment = ClipMoment<ClipPart> { now }

    @Test
    fun `only the first part of a moment starts it, taking ends it`() {
        assertTrue(moment.add(chimera))
        assertFalse(moment.add(dye))
        now = 2_000
        assertEquals(listOf(chimera, dye), moment.takeIfClosed()?.items)
        assertTrue(moment.add(dye))
    }

    @Test
    fun `achievements a second apart stay in the moment of their drop`() {
        moment.add(chimera)
        for (second in 1..4) {
            now = second * 1_000L
            assertNull(moment.takeIfClosed(), "closed before the achievement at $second s")
            moment.add(achievement("A$second"))
        }
        assertEquals(6_000, moment.closesAt())
        now = 5_999
        assertNull(moment.takeIfClosed())
        now = 6_000
        val closed = moment.takeIfClosed()
        assertEquals(5, closed?.items?.size)
        assertEquals(6_000, closed?.openMs)
    }

    @Test
    fun `the hold of the first part keeps it open, a long chain closes at the cap`() {
        moment.add(chimera, holdMs = 5_000)
        assertEquals(5_000, moment.closesAt())
        now = 5_000
        assertEquals(1, moment.takeIfClosed()?.items?.size)
        now = 10_000
        moment.add(chimera)
        for (second in 1..20) {
            now = 10_000 + second * 1_000L
            moment.add(achievement("A$second"))
        }
        assertEquals(10_000 + ClipMoment.MAX_MS, moment.closesAt())
        assertEquals(21, moment.takeIfClosed()?.items?.size)
        now = 40_000
        moment.add(dye, holdMs = 30_000)
        assertEquals(70_000, moment.closesAt())
    }
}
