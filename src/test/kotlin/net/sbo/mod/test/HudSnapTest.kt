package net.sbo.mod.test

import net.sbo.mod.utils.overlay.HudSnap
import net.sbo.mod.utils.overlay.HudSnap.Snapped
import net.sbo.mod.utils.overlay.HudSnap.Span
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HudSnapTest {
    private val screen = 400f

    @Test
    fun `the center of the element snaps onto the center of the screen`() {
        // 40 wide from 182: its center at 202 is 2 px from the middle
        assertEquals(Snapped(180f, 200f), HudSnap.snap(182f, 40f, screen, emptyList(), snap = true, grid = false))
    }

    @Test
    fun `edges snap onto the edges of other elements`() {
        val other = Span(100f, 50f)
        // The start onto the other's end
        assertEquals(Snapped(150f, 150f), HudSnap.snap(153f, 30f, screen, listOf(other), snap = true, grid = false))
        // The end onto the other's start
        assertEquals(Snapped(70f, 100f), HudSnap.snap(68f, 30f, screen, listOf(other), snap = true, grid = false))
    }

    @Test
    fun `the end snaps onto the edge of the screen`() {
        assertEquals(Snapped(360f, 400f), HudSnap.snap(357f, 40f, screen, emptyList(), snap = true, grid = false))
    }

    @Test
    fun `the nearest line wins`() {
        val others = listOf(Span(103f, 10f), Span(99f, 10f))
        assertEquals(Snapped(99f, 99f), HudSnap.snap(100f, 30f, screen, others, snap = true, grid = false))
    }

    @Test
    fun `without a line near it goes onto the grid counted from the center`() {
        // Odd screen: the grid runs through the drawn middle line at 200
        assertEquals(Snapped(130f, null), HudSnap.snap(132f, 25f, 401f, emptyList(), snap = true, grid = true))
        assertEquals(Snapped(132f, null), HudSnap.snap(132f, 25f, 401f, emptyList(), snap = true, grid = false))
    }

    @Test
    fun `without snapping only the grid counts`() {
        assertEquals(Snapped(180f, null), HudSnap.snap(182f, 40f, screen, emptyList(), snap = false, grid = true))
        assertEquals(Snapped(182f, null), HudSnap.snap(182f, 40f, screen, emptyList(), snap = false, grid = false))
    }

    @Test
    fun `grid lines include the center`() {
        val lines = HudSnap.gridLines(405)
        assertTrue(202 in lines)
        assertEquals(2, lines.first())
        assertEquals(10, lines[1] - lines[0])
    }

    @Test
    fun `on an odd screen size snapping uses the drawn center line`() {
        // 405 wide: the center cross and the grid are drawn at 202, not 202.5
        assertEquals(Snapped(182f, 202f), HudSnap.snap(184f, 40f, 405f, emptyList(), snap = true, grid = false))
        assertEquals(Snapped(192f, null), HudSnap.snap(193f, 40f, 405f, emptyList(), snap = false, grid = true))
    }

    @Test
    fun `a line touches an element at its start, center or end only`() {
        assertTrue(HudSnap.touches(100f, 100f, 40f))
        assertTrue(HudSnap.touches(120f, 100f, 40f))
        assertTrue(HudSnap.touches(140f, 100f, 40f))
        assertFalse(HudSnap.touches(110f, 100f, 40f))
    }
}
