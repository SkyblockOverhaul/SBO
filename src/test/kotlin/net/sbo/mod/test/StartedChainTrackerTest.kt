package net.sbo.mod.test

import net.sbo.mod.diana.burrows.StartedChainTracker
import net.sbo.mod.diana.burrows.StartedChainTracker.Estimate
import net.sbo.mod.utils.math.SboVec
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit

class StartedChainTrackerTest {
    private val minute = TimeUnit.MINUTES.toNanos(1)
    private val first = SboVec(-20.0, 75.0, 0.0)
    private val second = SboVec(20.0, 75.0, 0.0)
    private val target = SboVec(15.0, 75.0, 12.0)

    @Test
    fun `digging the younger chain refreshes its deadline and lets the older one expire`() {
        val tracker = StartedChainTracker()
        tracker.onDig(1, 4, first, 0)
        tracker.onDig(1, 4, second, 10 * minute)
        tracker.onArrowTargets(second, 1, 4, listOf(target.center()), 10 * minute)
        tracker.onDig(2, 4, target, 29 * minute)

        assertEquals(Estimate(1, 1, false), tracker.estimate(30 * minute))
        assertEquals(Estimate(1, 1, false), tracker.estimate(40 * minute))
        assertEquals(Estimate(0, 0, false), tracker.estimate(59 * minute))
    }

    @Test
    fun `numbered chat advances a chain whose arrow never produced a target`() {
        val tracker = StartedChainTracker()
        tracker.onDig(1, 4, first, 0)
        tracker.onDig(1, 5, second, 10 * minute)
        tracker.onDig(2, 5, null, 29 * minute)

        assertEquals(Estimate(1, 1, false), tracker.estimate(40 * minute))
        tracker.onDig(3, 5, null, 41 * minute)
        assertEquals(Estimate(1, 1, false), tracker.estimate(59 * minute))
    }

    @Test
    fun `ambiguous dig keeps both possible deadlines until later evidence resolves it`() {
        val tracker = StartedChainTracker()
        tracker.onDig(1, 4, first, 0)
        tracker.onDig(1, 4, second, 10 * minute)
        tracker.onArrowTargets(second, 1, 4, listOf(target), 10 * minute)
        tracker.onDig(2, 4, null, 29 * minute)

        assertEquals(Estimate(2, 2, false), tracker.estimate(29 * minute))
        assertEquals(Estimate(1, 2, true), tracker.estimate(30 * minute))
        tracker.onDig(2, 4, target, 31 * minute)
        assertEquals(Estimate(2, 2, false), tracker.estimate(31 * minute))
    }

    @Test
    fun `a missed start can be recovered from a middle dig`() {
        val tracker = StartedChainTracker()
        tracker.onDig(3, 4, null, 0)
        assertEquals(Estimate(1, 1, false), tracker.estimate(0))

        tracker.onFinish(null, null, 1)
        assertEquals(Estimate(0, 0, false), tracker.estimate(1))
    }

    @Test
    fun `numbered finish matches its total and two consecutive finishes both count`() {
        val tracker = StartedChainTracker()
        tracker.onDig(3, 4, null, 0)
        tracker.onDig(4, 5, null, 1)
        tracker.onFinish(4, null, 2)
        assertEquals(Estimate(1, 1, false), tracker.estimate(2))
        tracker.onDig(5, 5, null, 3)
        assertEquals(Estimate(0, 0, false), tracker.estimate(3))
    }

    @Test
    fun `plain finish uses the clicked target rather than the oldest record`() {
        val tracker = StartedChainTracker()
        tracker.onDig(1, 4, null, 0)
        tracker.onDig(2, 4, null, 0)
        tracker.onDig(3, 4, first, 0)
        tracker.onDig(1, 4, null, 10 * minute)
        tracker.onDig(2, 4, null, 10 * minute)
        tracker.onDig(3, 4, second, 10 * minute)
        tracker.onArrowTargets(second, 3, 4, listOf(target), 10 * minute)
        tracker.onFinish(null, target, 29 * minute)

        assertEquals(Estimate(1, 1, false), tracker.estimate(29 * minute))
        assertEquals(Estimate(0, 0, false), tracker.estimate(30 * minute))
    }

    @Test
    fun `failing a mob burrow ends its chain before the final step`() {
        val tracker = StartedChainTracker()
        tracker.onDig(1, 4, first, 0)
        tracker.onDig(1, 4, second, 10 * minute)
        tracker.onArrowTargets(second, 1, 4, listOf(target), 10 * minute)
        tracker.onFailure(target, 29 * minute)

        assertEquals(Estimate(1, 1, false), tracker.estimate(29 * minute))
        assertEquals(Estimate(0, 0, false), tracker.estimate(30 * minute))
    }

    @Test
    fun `overflow retains the new dig and marks the capped count uncertain`() {
        val warnings = mutableListOf<String>()
        val tracker = StartedChainTracker { warnings.add(it) }
        repeat(7) { tracker.onDig(1, 4, null, 0) }
        tracker.onDig(1, 5, target, 10 * minute)

        assertEquals(Estimate(7, 7, true), tracker.estimate(10 * minute))
        assertTrue(warnings.single().contains("1/5"))
        assertFalse(warnings.single().contains("Candidates"))
        assertFalse(warnings.single().contains(target.toString()))
        assertEquals(Estimate(1, 1, true), tracker.estimate(30 * minute))
        assertEquals(Estimate(0, 0, false), tracker.estimate(40 * minute))
    }

    @Test
    fun `overflow details follow the debug switch without resetting progress`() {
        var debug = true
        val warnings = mutableListOf<String>()
        val tracker = StartedChainTracker({ debug }) { warnings.add(it) }
        repeat(7) { tracker.onDig(1, 4, first, 0) }
        tracker.onDig(1, 5, target, minute)
        assertTrue(warnings.single().contains("Candidates"))
        assertTrue(warnings.single().contains(first.toString()))
        debug = false
        tracker.onDig(1, 5, second, 2 * minute)
        assertEquals(2, warnings.size)
        assertFalse(warnings.last().contains("Candidates"))
        assertEquals(Estimate(7, 7, true), tracker.estimate(2 * minute))
    }
}
