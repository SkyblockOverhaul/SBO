package net.sbo.mod.test

import net.sbo.mod.diana.burrows.BurrowDetector
import net.sbo.mod.diana.burrows.ChainTracker
import net.sbo.mod.diana.burrows.DianaChainClock
import net.sbo.mod.diana.burrows.BurrowType
import net.sbo.mod.diana.guesses.GuessEntry
import net.sbo.mod.diana.guesses.SpadeGuessOptimizer
import net.sbo.mod.settings.categories.Burrows
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.waypoint.AdditionalHubWarps
import net.sbo.mod.utils.waypoint.Waypoint
import net.sbo.mod.utils.waypoint.WaypointKind.SPADE_GUESS
import net.sbo.mod.utils.waypoint.WaypointManager
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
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
    fun `a search goes to the wizard and castle warps once and skips what finds nothing new`() {
        fun stops(known: SboVec, allowed: Set<AdditionalHubWarps> = AdditionalHubWarps.entries.toSet()): Pair<Int?, Int?> {
            optimizer.reset()
            return optimizer.pickStop(listOf(known)) { it in allowed } to optimizer.pickStop(listOf(known)) { it in allowed }
        }
        assertTrue(optimizer.isSpot(SboVec(-74.0, 72.0, 12.0)))
        val (wizard, castle) = stops(SboVec(-74.0, 72.0, 12.0))
        assertNotNull(wizard)
        assertNotNull(castle)
        assertNotEquals(wizard, castle)
        assertNull(optimizer.pickStop(listOf(SboVec(-74.0, 72.0, 12.0))) { true })
        assertEquals(castle to null, stops(AdditionalHubWarps.WIZARD.pos))
        assertEquals(wizard to null, stops(AdditionalHubWarps.CASTLE.pos))
        assertEquals(castle to null, stops(SboVec(-74.0, 72.0, 12.0), setOf(AdditionalHubWarps.CASTLE)))
        assertFalse(optimizer.isSpot(AdditionalHubWarps.CASTLE.pos))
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

    @Test
    fun `an arrow guess is as likely as burrows are frequent on its block, blocks with hardly any do not count`() {
        val often = SboVec(-62.0, 74.0, -204.0)
        val alsoOften = SboVec(192.0, 72.0, 112.0)
        val hardly = SboVec(-186.0, 75.0, -8.0)
        val never = SboVec(0.0, 90.0, 0.0)
        val blocks = listOf(often, alsoOften, hardly, never)
        assertEquals(listOf(97, 69, 0, 0), blocks.map { optimizer.frequencyAt(it) })
        assertEquals(listOf(true, true, true, false), blocks.map { optimizer.isSpot(it) })

        val tie = GuessEntry(blocks.toMutableList())
        assertEquals(listOf(often, alsoOften), tie.getLikely())
        assertEquals(58, tie.getChance())
        assertNull(GuessEntry(mutableListOf(often, hardly, never)).getChance())

        // Ground added by a Hub update has no frequency yet, every block of it can be the one
        val newGround = GuessEntry(mutableListOf(never, SboVec(0.0, 91.0, 0.0)))
        assertEquals(2, newGround.getLikely().size)
        assertNull(newGround.getChance())
    }

    @Test
    fun `a spade guess is added at a burrow hidden by its setting`() {
        val pos = SboVec(5.0, 70.0, 5.0)
        WaypointManager.addWaypoint(Waypoint(BurrowType.MOB, 5.0, 70.0, 5.0), false)
        WaypointManager.addSpadeGuess(pos)
        assertNull(WaypointManager.getWaypointAt(pos, SPADE_GUESS))
        val detection = Burrows.closeBurrowDetection
        try {
            Burrows.closeBurrowDetection = false
            WaypointManager.addSpadeGuess(pos)
            assertNotNull(WaypointManager.getWaypointAt(pos, SPADE_GUESS))
        } finally {
            Burrows.closeBurrowDetection = detection
        }
    }
}
