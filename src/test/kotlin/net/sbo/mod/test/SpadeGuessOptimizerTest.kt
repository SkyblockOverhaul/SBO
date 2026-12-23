package net.sbo.mod.test

import net.sbo.mod.diana.burrows.BurrowDetector
import net.sbo.mod.diana.burrows.ChainTracker
import net.sbo.mod.diana.burrows.DianaChainClock
import net.sbo.mod.diana.burrows.BurrowType
import net.sbo.mod.diana.guesses.SpadeGuessOptimizer
import net.sbo.mod.utils.waypoint.Waypoint
import net.sbo.mod.utils.waypoint.WaypointKind.SPADE_GUESS
import net.sbo.mod.utils.waypoint.WaypointManager
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.ResourceLock

@ResourceLock("Diana waypoint chains")
class SpadeGuessOptimizerTest {
    private val optimizer = SpadeGuessOptimizer

    @BeforeEach
    @AfterEach
    fun clear() {
        BurrowDetector.clearChainState()
        optimizer.reset(chainFinished = true)
    }

    @Test
    fun `lobby swap resumes nearest search below seven targets and respects the cap`() {
        optimizer.onChainDig()
        optimizer.checkTargetCount(7)
        assertFalse(optimizer.startup)
        optimizer.onLobbySwap()
        optimizer.checkTargetCount(6)
        assertTrue(optimizer.pointsAtNearest)
        assertTrue(optimizer.startup)
        optimizer.checkTargetCount(7)
        optimizer.onLobbySwap()
        optimizer.checkTargetCount(7)
        assertFalse(optimizer.startup)
    }

    @Test
    fun `lobby swap gives a stopped search four fresh repeats`() {
        repeat(4) { optimizer.recordThrow(true, false) }
        assertFalse(optimizer.startup)
        optimizer.onLobbySwap()
        repeat(3) { optimizer.recordThrow(true, false) }
        assertTrue(optimizer.startup)
        optimizer.recordThrow(true, false)
        assertFalse(optimizer.startup)
    }

    @Test
    fun `only the last dig's expiry releases the spade even when all waypoints disappear first`() {
        val now = System.nanoTime()
        ChainTracker.onBurrowDug(1, 4, null, now)
        optimizer.onChainDig()
        ChainTracker.onBurrowDug(1, 4, null, now + 100)
        optimizer.onChainDig()
        optimizer.checkTargetCount(7)
        optimizer.restartIfNeeded()
        assertTrue(optimizer.startup)
        assertFalse(optimizer.pointsAtNearest)
        ChainTracker.expire(now + DianaChainClock.LIFETIME_NANOS)
        assertFalse(optimizer.pointsAtNearest)
        ChainTracker.expire(now + 100 + DianaChainClock.LIFETIME_NANOS)
        assertTrue(optimizer.pointsAtNearest)
    }

    @Test
    fun `a newly detected start does not mask expiry of the last old target`() {
        val old = Waypoint(BurrowType.START, 0.0, 70.0, 0.0)
        WaypointManager.addWaypoint(old, false)
        optimizer.checkTargetCount(7)
        WaypointManager.addWaypoint(Waypoint(BurrowType.START, 40.0, 70.0, 0.0), false)
        optimizer.onTargetsExpired()
        optimizer.restartIfNeeded()
        assertFalse(optimizer.startup)
        WaypointManager.removeWaypoint(old)
        optimizer.onTargetsExpired()
        optimizer.restartIfNeeded()
        assertTrue(optimizer.startup)
        optimizer.checkTargetCount(1)
        optimizer.checkTargetCount(6)
        assertTrue(optimizer.startup)
        optimizer.checkTargetCount(7)
        assertFalse(optimizer.startup)
    }

    @Test
    fun `a guess arriving after expiry before the tick does not prevent a fresh four repeat search`() {
        repeat(4) { optimizer.recordThrow(true, false) }
        assertFalse(optimizer.startup)
        optimizer.onTargetsExpired()
        WaypointManager.addWaypoint(Waypoint("Guess", 1.0, 70.0, 1.0, kind = SPADE_GUESS), false)
        optimizer.restartIfNeeded()
        optimizer.checkTargetCount(1)
        repeat(3) { optimizer.recordThrow(true, false) }
        assertTrue(optimizer.startup)
        optimizer.recordThrow(false, false)
        repeat(3) { optimizer.recordThrow(true, false) }
        optimizer.recordThrow(true, true)
        assertTrue(optimizer.startup)
        optimizer.recordThrow(true, false)
        assertFalse(optimizer.startup)
    }
}
