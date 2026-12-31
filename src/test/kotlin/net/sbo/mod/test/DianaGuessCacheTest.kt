package net.sbo.mod.test

import net.sbo.mod.diana.burrows.BurrowDetector
import net.sbo.mod.diana.burrows.ChainTracker
import net.sbo.mod.diana.burrows.DianaChainClock
import net.sbo.mod.diana.burrows.BurrowType
import net.sbo.mod.diana.guesses.ArrowGuessBurrow
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.waypoint.Waypoint
import net.sbo.mod.utils.waypoint.WaypointKind.ARROW_GUESS
import net.sbo.mod.utils.waypoint.WaypointManager
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.ResourceLock

@ResourceLock("Diana waypoint chains")
class DianaGuessCacheTest {
    @BeforeEach
    @AfterEach
    fun clear() {
        BurrowDetector.clearChainState()
    }

    @Test
    fun `chain ends follow changes between renders without reformatting`() {
        val target = SboVec(20.0, 75.0, 20.0)
        val burrow = Waypoint(BurrowType.TREASURE, 21.0, 75.0, 20.0)
        WaypointManager.addWaypoint(burrow, false)
        assertFalse(burrow.isChainEnd())
        val owner = 1
        val clock = DianaChainClock()
        val step = ChainTracker.SavedStep(listOf(target), 4, 4, owner)
        val deadline = clock.save(clock.nanoTime + DianaChainClock.LIFETIME_NANOS)
        ChainTracker.restore(ChainTracker.Snapshot(mapOf(owner to deadline), listOf(step)), clock)
        assertTrue(burrow.isChainEnd())
        val closer = Waypoint(BurrowType.START, 20.0, 75.0, 20.0)
        WaypointManager.addWaypoint(closer, false)
        assertTrue(burrow.isChainEnd())
        closer.burrowType = BurrowType.MOB
        assertFalse(burrow.isChainEnd())
        closer.pos = target.add(2.0, 0.0, 0.0)
        assertTrue(burrow.isChainEnd())
        val arrow = Waypoint("Guess", 20.0, 75.0, 20.0, ARROW_GUESS)
        WaypointManager.addWaypoint(arrow, false)
        assertFalse(burrow.isChainEnd())
        WaypointManager.removeWaypoint(arrow)
        assertTrue(burrow.isChainEnd())
        burrow.dianaChainIds = setOf(owner + 1)
        assertFalse(burrow.isChainEnd())
        burrow.dianaChainIds = setOf(owner)
        assertTrue(burrow.isChainEnd())
        ChainTracker.clear()
        assertFalse(burrow.isChainEnd())
    }

    @Test
    fun `a tip can arrive before the shaft and duplicates cannot complete the head`() {
        val block = SboVec(20.0, 75.0, 20.0)
        ArrowGuessBurrow.recentArrowOriginCandidates.add(block)
        val start = block.add(0.5, 2.0, 0.5)
        val head = start.add(1.8, 0.08, 0.0)
        assertNull(ArrowGuessBurrow.findArrow(head))
        for (i in 19 downTo 0) {
            assertNull(ArrowGuessBurrow.findArrow(start.add(0.1 * i, 0.0, 0.0)))
        }
        assertNull(ArrowGuessBurrow.findArrow(head))
        assertNotNull(ArrowGuessBurrow.findArrow(start.add(1.8, -0.08, 0.0)))
    }
}
