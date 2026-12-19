package net.sbo.mod.test

import net.sbo.mod.utils.data.configs.overlay.OverlayValues
import net.sbo.mod.utils.overlay.Overlay
import net.sbo.mod.utils.overlay.withEye
import net.sbo.mod.utils.overlay.HudBounds
import net.sbo.mod.utils.overlay.HudSnap
import net.sbo.mod.utils.overlay.chatBounds
import net.sbo.mod.utils.overlay.nearestFree
import net.sbo.mod.utils.overlay.positionForChat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OverlayLayoutTest {
    private val chat = requireNotNull(chatBounds(450, 320, 1f, 20, 9))

    @Test
    fun chatUsesOnlyOccupiedRowsAndScalesThePaddedBackground() {
        assertNull(chatBounds(450, 320, 1f, 0, 9))
        assertEquals(HudBounds(0f, 230f, 332f, 180f), chat)
        assertEquals(HudBounds(0f, 398f, 166f, 12f), chatBounds(450, 160, 0.5f, 2, 12))
    }

    @Test
    fun overlappingStatsAndChainsStayPutAboveChat() {
        val stats = HudBounds(198.42f, 10.722656f, 240f, 130f)
        val chains = HudBounds(201.26f, 140.16992f, 120f, 30f)
        assertTrue(stats.intersects(chains))
        val bases = listOf(stats, chains, HudBounds(332f, 230f, 100f, 90f))
        assertEquals(bases, positionForChat(bases, chat, 800f, 450f))
    }

    @Test
    fun chatReservesLaterOverlaysAndTheInputBeforeRelocating() {
        val obscuring = HudBounds(310f, 390f, 80f, 30f)
        val fixed = HudBounds(334f, 390f, 80f, 30f)
        val (moved, unchanged) = positionForChat(listOf(obscuring, fixed), chat, 800f, 450f)
        assertEquals(fixed, unchanged)
        assertFalse(moved.intersects(chat))
        assertFalse(moved.intersects(fixed))
        assertTrue(moved.bottom <= 434f)
    }

    @Test
    fun stackedEditorElementsGetDistinctSpotsWhenSpacePermits() {
        val existing = HudBounds(0f, 0f, 100f, 50f)
        val second = requireNotNull(existing.nearestFree(800f, 450f, listOf(existing)))
        assertEquals(existing.copy(y = 52f), second)
        val third = requireNotNull(existing.nearestFree(800f, 450f, listOf(existing, second)))
        assertFalse(third.intersects(existing))
        assertFalse(third.intersects(second))
        assertNull(existing.nearestFree(100f, 50f, listOf(existing)))
    }

    @Test
    fun statsSortRowClearsInventoryAndFollowsRecipeBookShift() {
        val stats = HudBounds(198.42383f, 10.722656f, 190f, 140f).withEye(false)
        val inventory = HudBounds(312f, 142f, 176f, 166f)
        val moved = requireNotNull(stats.nearestFree(800f, 450f, listOf(inventory)))
        assertEquals(0f, moved.y)
        assertEquals(stats.x, moved.x)
        assertFalse(moved.intersects(inventory))
        assertEquals(stats, stats.nearestFree(800f, 450f, listOf(inventory.copy(x = 460f))))
    }

    @Test
    fun eyeReservesSpaceOnEitherSideAndAFullButtonHeight() {
        val row = HudBounds(100f, 60f, 70f, 5f)
        assertEquals(HudBounds(100f, 60f, 81f, 10f), row.withEye(false))
        assertEquals(HudBounds(89f, 60f, 81f, 10f), row.withEye(true))
    }

    @Test
    fun snappingAndEditingUseTheClampedPreviewWithoutApplyingItsOffsetTwice() {
        val overlay = Overlay("Helmet", 390f, 20f, allowedScreens = emptyList())
        overlay.pushX = -42.5f
        overlay.pushY = 85f
        overlay.placeAt(40f, 10f, 400, 200)
        assertEquals(390f, overlay.x)
        assertEquals(20f, overlay.y)
        assertEquals(317.5f, overlay.renderX)
        assertEquals(105f, overlay.renderY)

        val target = HudSnap.Span(overlay.renderX, 40f)
        val snap = HudSnap.snap(359f, 20f, 400f, listOf(target), snap = true, grid = false)
        assertEquals(357.5f, snap.start)

        overlay.beginEdit()
        overlay.x += 1f
        overlay.placeAt(40f, 10f, 400, 200)
        assertEquals(318.5f, overlay.renderX)
        assertEquals(105f, overlay.renderY)
        assertEquals(overlay.x, overlay.renderX)
        assertEquals(overlay.y, overlay.renderY)
    }

    @Test
    fun resizeDoesNotAdoptEditorOffsets() {
        val saved = OverlayValues(10f, 20f, 1f)
        val overlay = Overlay("Helmet", saved.x, saved.y, allowedScreens = emptyList())
        overlay.pushX = 42f
        overlay.pushY = 85f
        overlay.resize(1.5f, saved)
        assertEquals(OverlayValues(10f, 20f, 1.5f), saved)
        assertEquals(saved.x, overlay.x)
        assertEquals(saved.y, overlay.y)
        assertEquals(42f, overlay.pushX)
        assertEquals(85f, overlay.pushY)
    }
}
