package net.sbo.mod.test

import net.sbo.mod.diana.guesses.ArrowGuessBurrow
import net.sbo.mod.diana.guesses.ArrowGuessRetry
import net.sbo.mod.diana.guesses.ArrowGuessRetry.Aim
import net.sbo.mod.diana.guesses.ArrowGuessRetry.Attempt
import net.sbo.mod.diana.guesses.ArrowGuessRetry.Source
import net.sbo.mod.utils.math.RaycastUtils
import net.sbo.mod.utils.math.SboVec
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit

class ArrowGuessRetryTest {
    private val origin = SboVec(20.5, 75.5, 20.5)
    private val original = Aim(RaycastUtils.Ray(origin, SboVec(1.0, 0.0, 0.0)), 0.0..<118.0)
    private val fitted = original.copy(ray = RaycastUtils.Ray(origin, SboVec(1.0, 0.0, 0.00003).normalize()))
    private val redraw = original.copy(ray = RaycastUtils.Ray(origin, SboVec(1.0, 0.01, 0.0).normalize()))
    private val startedAt = time(5000)

    @Test
    fun `no redraw still gives the original ray three retries before exhaustion`() {
        val retry = ArrowGuessRetry(original, null, startedAt, recheckCachedBlocksFirst = false)
        assertNull(retry.nextDue(startedAt + time(99)))
        assertFalse(retry.exhausted)
        assertEquals(Attempt(original, Source.ORIGINAL), retry.nextDue(startedAt + time(100)))
        assertNull(retry.nextDue(startedAt + time(399)))
        assertEquals(Attempt(original, Source.ORIGINAL), retry.nextDue(startedAt + time(400)))
        assertFalse(retry.exhausted)
        assertNull(retry.nextDue(startedAt + time(1199)))
        assertEquals(Attempt(original, Source.ORIGINAL), retry.nextDue(startedAt + time(1200)))
        assertTrue(retry.exhausted)
        assertNull(retry.nextDue(startedAt + time(2000)))
        assertFalse(retry.offerRedraw(redraw))
    }

    @Test
    fun `cached failure rechecks the original and a distinct late redraw can use the last retry`() {
        val retry = ArrowGuessRetry(original, fitted, startedAt, recheckCachedBlocksFirst = true)
        assertFalse(retry.offerRedraw(original))
        assertEquals(Attempt(original, Source.ORIGINAL), retry.nextDue(startedAt + time(100)))
        assertEquals(Attempt(fitted, Source.SHAFT_FIT), retry.nextDue(startedAt + time(400)))
        assertTrue(retry.offerRedraw(redraw))
        assertFalse(retry.offerRedraw(redraw))
        assertEquals(Attempt(redraw, Source.REDRAW), retry.nextDue(startedAt + time(1200)))
        assertTrue(retry.exhausted)
    }

    @Test
    fun `freshly reconstructed rays take precedence over refitting the initial draw`() {
        val retry = ArrowGuessRetry(original, fitted, startedAt, recheckCachedBlocksFirst = false)
        assertTrue(retry.offerRedraw(redraw))
        assertEquals(Attempt(redraw, Source.REDRAW), retry.nextDue(startedAt + time(100)))
        assertFalse(retry.offerRedraw(redraw))
        assertEquals(Attempt(fitted, Source.SHAFT_FIT), retry.nextDue(startedAt + time(400)))
    }

    @Test
    fun `refitting a complete arrow can correct a biased tip without loosening line tolerance`() {
        val start = origin.up(1.5)
        val tip = start.add(1.9, 0.00004, 0.0)
        val initial = RaycastUtils.Ray(origin, (tip - start).normalize())
        val shaft = (0 until 19).mapTo(mutableSetOf()) { start.add(it * 0.1, 0.0, 0.0) }
        val head = setOf(start.add(1.8, 0.08, 0.0), start.add(1.8, -0.08, 0.0))
        val target = origin.add(100, 0, 0)

        assertNull(ArrowGuessBurrow.refitArrow(initial, shaft + tip))
        val fittedRay = requireNotNull(ArrowGuessBurrow.refitArrow(initial, shaft + tip + head))
        assertEquals(origin, fittedRay.origin)
        assertTrue(RaycastUtils.findDistanceToRay(initial, target) > 100 * 0.00001)
        assertTrue(RaycastUtils.findDistanceToRay(fittedRay, target) <= 100 * 0.00001)
    }

    private fun time(millis: Long) = TimeUnit.MILLISECONDS.toNanos(millis)
}
