package net.sbo.mod.test

import net.sbo.mod.diana.LootshareDisplay.MeleeDamage
import net.sbo.mod.diana.LootshareDisplay.TargetDiagnostics
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit.MILLISECONDS

class LootshareDiagnosticsTest {
    @Test
    fun laterSplashIsVisibleWithoutReopeningTheHit() {
        val trace = TargetDiagnostics()
        val damage = MeleeDamage()
        trace.recordHit(0)
        damage.recordHit(0)
        val first = MILLISECONDS.toNanos(80)
        val later = MILLISECONDS.toNanos(110)
        assertTrue(damage.matchSplash(first, 155.0))
        trace.observe(first, 1, "155☄", 4.0, false, "MATCHED")
        assertTrue(trace.watching(later))
        assertFalse(damage.matchSplash(later, 4_500_000.0))
        trace.observe(later, 2, "✧4,500,000✧", 1.0, true, null)
        assertEquals(155.0, damage.total)
        assertTrue("Hit #1 +80ms stand=#1 2.00m '155☄' MATCHED removed=false" in trace.trace())
        assertTrue("Hit #1 +110ms stand=#2 1.00m '✧4,500,000✧' NO_PENDING_HIT removed=true" in trace.trace())
        assertFalse(trace.watching(MILLISECONDS.toNanos(901)))
    }

    @Test
    fun overlappingHitsUseOldestEligibleHitAndUpdateRepeatedObservations() {
        val trace = TargetDiagnostics()
        trace.recordHit(0)
        trace.recordHit(MILLISECONDS.toNanos(50))
        val loaded = MILLISECONDS.toNanos(100)
        trace.observe(loaded, 1, "155", 36.0, false, null)
        assertTrue("TOO_FAR" in trace.trace())
        trace.observe(loaded, 1, "155", 4.0, false, "MATCHED")
        trace.observe(loaded + 1, 2, "200", 4.0, false, "MATCHED")
        assertFalse("TOO_FAR" in trace.trace())
        assertTrue("Hit #1 +100ms" in trace.trace())
        assertTrue("Hit #2 +50ms" in trace.trace())
    }
}
