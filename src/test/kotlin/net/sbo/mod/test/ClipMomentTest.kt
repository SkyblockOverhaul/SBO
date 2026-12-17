package net.sbo.mod.test

import net.sbo.mod.utils.clips.ClipMoment
import net.sbo.mod.utils.clips.ClipPart
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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

    @Test
    fun `only the first part of a moment starts it, taking ends it`() {
        val moment = ClipMoment<ClipPart>()
        assertTrue(moment.add(chimera))
        assertFalse(moment.add(dye))
        assertEquals(listOf(chimera, dye), moment.take())
        assertTrue(moment.add(dye))
    }
}
