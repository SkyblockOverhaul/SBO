package net.sbo.mod.test

import net.sbo.mod.utils.overlay.snapToPixel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class OverlayPixelGridTest {
    @Test
    fun `a position between two pixels moves to the nearest one`() {
        assertEquals(10f, snapToPixel(10.2f, 2))
        assertEquals(10.5f, snapToPixel(10.3f, 2))
        assertEquals(31f / 3f, snapToPixel(10.25f, 3))
    }

    @Test
    fun `a position on a pixel stays`() {
        assertEquals(10f, snapToPixel(10f, 3))
        assertEquals(10.5f, snapToPixel(10.5f, 2))
        assertEquals(31f / 3f, snapToPixel(31f / 3f, 3))
    }
}
