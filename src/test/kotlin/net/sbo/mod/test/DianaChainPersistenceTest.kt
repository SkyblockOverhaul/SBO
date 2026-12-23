package net.sbo.mod.test

import com.google.gson.Gson
import net.sbo.mod.diana.burrows.BurrowDetector
import net.sbo.mod.diana.burrows.ChainTracker
import net.sbo.mod.diana.burrows.DianaChainClock
import net.sbo.mod.diana.burrows.DianaChainPersistence
import net.sbo.mod.diana.burrows.StartedChainTracker
import net.sbo.mod.diana.burrows.BurrowType
import net.sbo.mod.diana.guesses.ArrowGuessBurrow
import net.sbo.mod.diana.guesses.GuessEntry
import net.sbo.mod.diana.guesses.SpadeGuessOptimizer
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.waypoint.Waypoint
import net.sbo.mod.utils.waypoint.WaypointKind.ARROW_GUESS
import net.sbo.mod.utils.waypoint.WaypointKind.ARROW_SUB_GUESS
import net.sbo.mod.utils.waypoint.WaypointKind.OTHER_CHAT_COORDINATES
import net.sbo.mod.utils.waypoint.WaypointKind.DEBUG_WAYPOINT
import net.sbo.mod.utils.waypoint.WaypointKind.DIANA_RARE_MOB
import net.sbo.mod.utils.waypoint.WaypointKind.KNOWN_BURROW
import net.sbo.mod.utils.waypoint.WaypointKind.SPADE_GUESS
import net.sbo.mod.utils.waypoint.WaypointManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.ResourceLock
import java.time.ZoneOffset
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class DianaChainPersistenceTest {
    private val minuteMs = TimeUnit.MINUTES.toMillis(1)
    private val minuteNs = TimeUnit.MINUTES.toNanos(1)
    private val oldClock = DianaChainClock(0, 5_000 * minuteMs)
    private val restartedClock = DianaChainClock(0, oldClock.epochMillis + 27 * minuteMs)
    private val arrow = SboVec(20.0, 75.0, 20.0)
    private val alternative = SboVec(25.0, 75.0, 25.0)
    private val known = SboVec(30.0, 75.0, 30.0)
    private val spade = SboVec(35.0, 75.0, 35.0)

    private val main = DianaChainPersistence.Scope("account", "profile", false)

    private fun startChain(clock: DianaChainClock) {
        val deadline = clock.nanoTime + 30 * minuteNs
        BurrowDetector.startedChains.onDig(1, 10, null, clock.nanoTime)
        ChainTracker.restore(ChainTracker.Snapshot(
            mapOf(0 to clock.save(deadline)),
            listOf(ChainTracker.SavedStep(listOf(arrow, alternative), 2, 10, 0))
        ), clock)
        WaypointManager.addArrowGuess(arrow, 0, deadline)
        WaypointManager.addArrowSubGuess(alternative, 0, deadline)
        ArrowGuessBurrow.allGuesses.add(GuessEntry(mutableListOf(arrow, alternative), 0, deadline))
    }

    @Test
    @ResourceLock("Diana waypoint chains")
    fun `version one waypoint identifiers survive a restart and unsupported kinds are ignored`() {
        val clock = DianaChainClock()
        val expiry = clock.epochMillis + minuteMs
        val labels = listOf("Start", "Mob", "Treasure", "Guess")
        val types = listOf(BurrowType.START, BurrowType.MOB, BurrowType.TREASURE, BurrowType.UNKNOWN)
        val legacy = labels.mapIndexed { index, label ->
            DianaChainPersistence.SavedWaypoint("burrow", label, known.add(index.toDouble(), 0.0, 0.0), 0, true, emptySet(), expiry)
        } + listOf(
            DianaChainPersistence.SavedWaypoint("guess", "Spade Guess", spade, 0, false, emptySet(), expiry),
            DianaChainPersistence.SavedWaypoint("arrow", "Guess", arrow, 0, false, emptySet(), expiry),
            DianaChainPersistence.SavedWaypoint("subGuess", "Possible", alternative, 0, false, emptySet(), expiry),
            DianaChainPersistence.SavedWaypoint("futureKind", "Unknown", known, 0, false, emptySet(), expiry)
        )
        try {
            BurrowDetector.clearChainState()
            val gson = Gson()
            val saved = DianaChainPersistence.capture(clock).copy(waypoints = legacy)
            val tree = gson.toJsonTree(saved).asJsonObject
            assertEquals(1, tree["version"].asInt)
            DianaChainPersistence.restore(DianaChainPersistence.decode(gson, tree, DianaChainPersistence.Snapshot::class.java), clock)
            assertEquals(types, WaypointManager.getWaypointsOfKind(KNOWN_BURROW).map { it.burrowType })
            val captured = DianaChainPersistence.capture(clock).waypoints
            assertEquals(legacy.dropLast(1).map { it.type }, captured.map { it.type })
            assertEquals(labels, captured.take(4).map { it.text })
        } finally {
            BurrowDetector.clearChainState()
        }
    }

    @Test
    fun `recovery shows local date and time across midnight`() {
        assertEquals("1969-12-31 20:30:00", DianaChainPersistence.recoveryTime(0, ZoneOffset.of("-03:30")))
        assertEquals("1970-01-01 03:00:00", DianaChainPersistence.recoveryTime(0, ZoneOffset.ofHours(3)))
    }

    @Test
    fun `only the full Diana confirmation matches after chat formatting is stripped`() {
        val message = "§6Poof! §r§eYou have cleared your griffin burrows!".removeFormatting()
        val pattern = BurrowDetector.burrowResetPattern
        assertTrue(pattern.matcher(message).find())
        assertFalse(pattern.matcher("Party > Player: $message").find())
        assertFalse(pattern.matcher("$message extra").find())
    }

    @Test
    @ResourceLock("Diana waypoint chains")
    fun `Diana replaces every chain and restarts nearest search without removing shared waypoints`() {
        val clock = DianaChainClock()
        val shared = listOf(OTHER_CHAT_COORDINATES, DIANA_RARE_MOB, DEBUG_WAYPOINT).map { Waypoint(it.id, known.x, known.y, known.z, it) }
        try {
            BurrowDetector.clearChainState()
            startChain(clock)
            val burrow = Waypoint(BurrowType.MOB, known.x, known.y, known.z)
            WaypointManager.addWaypoint(burrow, false)
            BurrowDetector.restoreBurrow(burrow, true)
            shared.forEach { WaypointManager.addWaypoint(it, false) }
            ChainTracker.onBurrowDug(1, 4, known)
            WaypointManager.addSpadeGuess(spade, ChainTracker.onSpadeGuess(spade))
            BurrowDetector.pendingUseSpadeTitle = "Use Spade!"
            SpadeGuessOptimizer.checkTargetCount(7)
            SpadeGuessOptimizer.onChainDig()
            assertFalse(SpadeGuessOptimizer.startup)
            assertFalse(SpadeGuessOptimizer.pointsAtNearest)

            BurrowDetector.onBurrowsReset()

            val saved = DianaChainPersistence.capture(clock)
            assertTrue(saved.waypoints.isEmpty())
            assertTrue(saved.arrows.isEmpty())
            assertTrue(saved.waypointChains.deadlines.isEmpty())
            assertTrue(saved.waypointChains.steps.isEmpty())
            assertTrue(BurrowDetector.burrows.isEmpty())
            assertEquals(StartedChainTracker.Estimate(0, 0, false), BurrowDetector.startedChains.estimate())
            assertNull(BurrowDetector.pendingUseSpadeTitle)
            assertNull(ChainTracker.onSpadeGuess(spade))
            assertNull(ChainTracker.onArrowGuess(known, listOf(arrow)))
            shared.forEach { assertTrue(it in WaypointManager.getWaypointsOfKind(it.kind)) }
            assertTrue(SpadeGuessOptimizer.pointsAtNearest)
            SpadeGuessOptimizer.checkTargetCount(6)
            assertTrue(SpadeGuessOptimizer.startup)
            SpadeGuessOptimizer.checkTargetCount(7)
            assertFalse(SpadeGuessOptimizer.startup)
        } finally {
            shared.forEach(WaypointManager::removeWaypoint)
            BurrowDetector.clearChainState()
        }
    }

    @Test
    @ResourceLock("Diana waypoint chains")
    fun `rejoining after a failed save restores both trackers from memory with the original expiry`() {
        var reads = 0
        val session = DianaChainPersistence.Session({ reads++; null }, { _, _ -> CompletableFuture.completedFuture(false) })
        val clock = DianaChainClock()
        try {
            session.join(main, now = clock)
            startChain(clock)
            session.disconnect()
            session.disconnect()
            assertNull(WaypointManager.getWaypointAt(arrow, ARROW_GUESS))
            val rejoin = DianaChainClock(clock.nanoTime + 3 * minuteNs, clock.epochMillis + 3 * minuteMs)
            session.join(main, now = rejoin)
            assertEquals(1, reads)
            assertEquals(StartedChainTracker.Estimate(1, 1, false), BurrowDetector.startedChains.estimate(rejoin.nanoTime))
            val restored = requireNotNull(WaypointManager.getWaypointAt(arrow, ARROW_GUESS))
            assertEquals(2, ChainTracker.stepAt(restored)?.step)
            assertNotNull(WaypointManager.getWaypointAt(alternative, ARROW_SUB_GUESS))
            assertEquals(1, ArrowGuessBurrow.allGuesses.size)
            val expiry = clock.nanoTime + 30 * minuteNs
            ChainTracker.expire(expiry)
            assertFalse(ChainTracker.isActive(0))
            assertTrue(ArrowGuessBurrow.allGuesses.isEmpty())
            assertEquals(0, BurrowDetector.startedChains.estimate(expiry).max)
        } finally {
            BurrowDetector.clearChainState()
        }
    }

    @Test
    @ResourceLock("Diana waypoint chains")
    fun `disconnect saves before clearing and isolates account profile and network on rejoin`() {
        val files = mutableMapOf<DianaChainPersistence.Scope, DianaChainPersistence.Snapshot>()
        fun newSession() = DianaChainPersistence.Session(files::get, { key, data ->
            files[key] = data
            CompletableFuture.completedFuture(true)
        })
        val clock = DianaChainClock()
        try {
            val session = newSession()
            session.join(main, now = clock)
            startChain(clock)
            session.disconnect()
            session.save()
            assertEquals(2, files.getValue(main).waypoints.size)
            for (other in listOf(main.copy(alpha = true), main.copy(profile = "other"), main.copy(account = "other"))) {
                session.join(other)
                assertEquals(0, BurrowDetector.startedChains.estimate().max)
                assertNull(WaypointManager.getWaypointAt(arrow, ARROW_GUESS))
                session.join(main)
                assertEquals(1, BurrowDetector.startedChains.estimate().max)
                assertNotNull(WaypointManager.getWaypointAt(arrow, ARROW_GUESS))
                session.disconnect()
            }
            val restarted = newSession()
            restarted.join(main)
            assertTrue(ChainTracker.isActive(0))
            assertEquals(1, BurrowDetector.startedChains.estimate().max)
            restarted.disconnect()
            restarted.join(main, now = DianaChainClock(clock.nanoTime + 31 * minuteNs, clock.epochMillis + 31 * minuteMs))
            assertFalse(ChainTracker.isActive(0))
            assertEquals(0, BurrowDetector.startedChains.estimate().max)
            assertNull(WaypointManager.getWaypointAt(arrow, ARROW_GUESS))
        } finally {
            BurrowDetector.clearChainState()
        }
    }

    @Test
    @ResourceLock("Diana waypoint chains")
    fun `step lookup preserves ownership distance limits and tie order`() {
        val expiry = oldClock.save(30 * minuteNs)
        try {
            ChainTracker.restore(ChainTracker.Snapshot(
                mapOf(0 to expiry, 1 to expiry),
                listOf(
                    ChainTracker.SavedStep(listOf(arrow), 2, 10, 0),
                    ChainTracker.SavedStep(listOf(known), 3, 10, 1)
                )
            ), oldClock)
            val middle = Waypoint(BurrowType.TREASURE, alternative.x, alternative.y, alternative.z)
            assertEquals(1, ChainTracker.stepAt(middle)?.chain)
            middle.dianaChainIds = setOf(0, 1)
            assertEquals(0, ChainTracker.stepAt(middle)?.chain)

            val far = Waypoint(BurrowType.TREASURE, 50.0, 75.0, 50.0)
            assertNull(ChainTracker.stepAt(far))
            far.dianaChainIds = setOf(0, 1)
            assertEquals(1, ChainTracker.stepAt(far)?.chain)
            far.dianaChainIds = setOf(0)
            assertEquals(0, ChainTracker.stepAt(far)?.chain)
            far.dianaChainIds = setOf(2)
            assertNull(ChainTracker.stepAt(far))
        } finally {
            ChainTracker.clear()
        }
    }

    @Test
    @ResourceLock("Diana waypoint chains")
    fun `mob death can retire an exact owner after its waypoint disappears`() {
        val deadline = 30 * minuteNs
        try {
            ChainTracker.restore(ChainTracker.Snapshot(
                mapOf(0 to oldClock.save(deadline), 1 to oldClock.save(deadline)),
                listOf(
                    ChainTracker.SavedStep(listOf(arrow, alternative), 3, 10, 0),
                    ChainTracker.SavedStep(listOf(known, alternative), 3, 10, 1)
                )
            ), oldClock)
            WaypointManager.addArrowGuess(arrow, 0, deadline)
            WaypointManager.addArrowSubGuess(alternative, 0, deadline)
            WaypointManager.addArrowSubGuess(alternative, 1, deadline)
            WaypointManager.addArrowGuess(known, 1, deadline)
            assertNull(ChainTracker.failureTarget(alternative, now = 0))
            assertNull(ChainTracker.failureTarget(spade, now = 0))
            val failed = requireNotNull(ChainTracker.failureTarget(arrow, now = 0))
            WaypointManager.removeWaypointAt(arrow, ARROW_GUESS)

            ChainTracker.onFailure(failed)

            assertFalse(ChainTracker.isActive(0))
            assertTrue(ChainTracker.isActive(1))
            assertEquals(setOf(1), WaypointManager.getWaypointAt(alternative, ARROW_SUB_GUESS)?.dianaChainIds)
            assertNotNull(WaypointManager.getWaypointAt(known, ARROW_GUESS))
        } finally {
            BurrowDetector.clearChainState()
        }
    }

    @Test
    fun `Started snapshot retains ambiguity and takes offline time off both deadlines`() {
        val tracker = StartedChainTracker()
        tracker.onDig(1, 10, null, 0)
        tracker.onDig(1, 10, null, 10 * minuteNs)
        tracker.onDig(2, 10, null, 25 * minuteNs)
        val gson = Gson()
        val saved = gson.fromJson(gson.toJson(tracker.snapshot(oldClock)), StartedChainTracker.Snapshot::class.java)
        val restarted = StartedChainTracker()
        restarted.restore(saved, restartedClock)

        assertEquals(StartedChainTracker.Estimate(2, 2, false), restarted.estimate(0))
        assertEquals(StartedChainTracker.Estimate(1, 2, true), restarted.estimate(3 * minuteNs))
        assertEquals(StartedChainTracker.Estimate(1, 1, false), restarted.estimate(13 * minuteNs))
    }

    @Test
    @ResourceLock("Diana waypoint chains")
    fun `restored waypoints keep progression and promotion cannot restart their TTL`() {
        val gson = Gson()
        val deadline = 30 * minuteNs
        val laterDeadline = 35 * minuteNs
        val unrelated = Waypoint("Mob", 70.0, 75.0, 70.0, DIANA_RARE_MOB)
        try {
            ChainTracker.restore(ChainTracker.Snapshot(
                mapOf(0 to oldClock.save(deadline), 1 to oldClock.save(laterDeadline)),
                listOf(
                    ChainTracker.SavedStep(listOf(arrow, alternative, spade), 4, 10, 0),
                    ChainTracker.SavedStep(listOf(known), 10, 10, 1)
                )
            ), DianaChainClock(5 * minuteNs, oldClock.epochMillis + 5 * minuteMs))
            BurrowDetector.startedChains.onDig(1, 10, null, 0)
            WaypointManager.addArrowGuess(arrow, 0, deadline)
            WaypointManager.addArrowSubGuess(alternative, 0, deadline)
            ArrowGuessBurrow.allGuesses.add(GuessEntry(mutableListOf(arrow, alternative), 0, deadline))
            WaypointManager.addSpadeGuess(spade, 0)
            val burrow = Waypoint(BurrowType.TREASURE, known.x, known.y, known.z)
            burrow.dianaChainIds = setOf(1)
            burrow.timesDug = 1
            WaypointManager.addWaypoint(burrow, playSound = false)
            BurrowDetector.restoreBurrow(burrow, confirmedByParticles = true)
            WaypointManager.addWaypoint(unrelated, playSound = false)

            val saved = DianaChainPersistence.capture(oldClock, 25 * minuteNs)
            assertFalse(saved.waypoints.any { it.type == "rareMob" || it.type == "world" })
            val reloaded = gson.fromJson(gson.toJson(saved), DianaChainPersistence.Snapshot::class.java)
            DianaChainPersistence.restore(reloaded, restartedClock)
            assertEquals(1, BurrowDetector.startedChains.estimate(0).max)
            val restoredBurrow = requireNotNull(WaypointManager.getWaypointAt(known, KNOWN_BURROW))
            assertEquals(1, restoredBurrow.timesDug)
            assertTrue(ChainTracker.isChainEnd(restoredBurrow))
            assertTrue(BurrowDetector.isParticleConfirmed(known))
            assertNotNull(WaypointManager.getWaypointAt(spade, SPADE_GUESS))
            val restoredArrow = ArrowGuessBurrow.allGuesses.single()
            assertTrue(restoredArrow.moveToNext())
            assertNull(WaypointManager.getWaypointAt(arrow, ARROW_GUESS))
            assertNull(WaypointManager.getWaypointAt(alternative, ARROW_SUB_GUESS))
            val promoted = requireNotNull(WaypointManager.getWaypointAt(alternative, ARROW_GUESS))
            assertEquals(4, ChainTracker.stepAt(promoted)?.step)

            ChainTracker.expire(3 * minuteNs)
            assertNull(WaypointManager.getWaypointAt(spade, SPADE_GUESS))
            assertNull(WaypointManager.getWaypointAt(alternative, ARROW_GUESS))
            assertTrue(ArrowGuessBurrow.allGuesses.isEmpty())
            assertEquals(restoredBurrow, WaypointManager.getWaypointAt(known, KNOWN_BURROW))
            ChainTracker.expire(8 * minuteNs)
            assertNull(WaypointManager.getWaypointAt(known, KNOWN_BURROW))
            assertFalse(BurrowDetector.hasKnownBurrowAt(known))
        } finally {
            BurrowDetector.clearChainState()
            WaypointManager.removeWaypoint(unrelated)
        }
    }

    @Test
    @ResourceLock("Diana waypoint chains")
    fun `removing one arrow preserves another chain's shared alternative through restart and promotion`() {
        val deadline = 30 * minuteNs
        val uniqueAlternative = spade
        try {
            ChainTracker.restore(ChainTracker.Snapshot(
                mapOf(0 to oldClock.save(deadline), 1 to oldClock.save(deadline)),
                listOf(
                    ChainTracker.SavedStep(listOf(arrow, alternative, uniqueAlternative), 4, 10, 0),
                    ChainTracker.SavedStep(listOf(known, alternative), 5, 10, 1)
                )
            ), oldClock)
            WaypointManager.addArrowGuess(arrow, 0, deadline)
            WaypointManager.addArrowSubGuess(alternative, 0, deadline)
            WaypointManager.addArrowSubGuess(uniqueAlternative, 0, deadline)
            WaypointManager.addArrowGuess(known, 1, deadline)
            WaypointManager.addArrowSubGuess(alternative, 1, deadline)
            ArrowGuessBurrow.allGuesses.add(GuessEntry(mutableListOf(arrow, alternative, uniqueAlternative), 0, deadline))
            ArrowGuessBurrow.allGuesses.add(GuessEntry(mutableListOf(known, alternative), 1, deadline))

            ArrowGuessBurrow.removeFromInternalState(arrow)
            assertNull(WaypointManager.getWaypointAt(uniqueAlternative, ARROW_SUB_GUESS))
            assertEquals(setOf(1), WaypointManager.getWaypointAt(alternative, ARROW_SUB_GUESS)?.dianaChainIds)

            val gson = Gson()
            val saved = DianaChainPersistence.capture(oldClock, 25 * minuteNs)
            val reloaded = gson.fromJson(gson.toJson(saved), DianaChainPersistence.Snapshot::class.java)
            DianaChainPersistence.restore(reloaded, restartedClock)
            val survivingArrow = ArrowGuessBurrow.allGuesses.single()
            assertEquals(listOf(alternative), survivingArrow.getRemaining())
            assertTrue(survivingArrow.moveToNext())
            assertNull(WaypointManager.getWaypointAt(alternative, ARROW_SUB_GUESS))
            assertEquals(setOf(1), WaypointManager.getWaypointAt(alternative, ARROW_GUESS)?.dianaChainIds)
            ChainTracker.expire(3 * minuteNs)
            assertNull(WaypointManager.getWaypointAt(alternative, ARROW_GUESS))
        } finally {
            BurrowDetector.clearChainState()
        }
    }

    @Test
    @ResourceLock("Diana waypoint chains")
    fun `a late arrow particle cannot finish detection across a lobby swap`() {
        val start = arrow.add(0.5, 2.0, 0.5)
        val shaft = (0 until 20).map { start.add(it * 0.1, 0.0, 0.0) }
        val firstHead = start.add(1.8, 0.08, 0.0)
        val secondHead = start.add(1.8, -0.08, 0.0)
        val solved = GuessEntry(mutableListOf(known, alternative), 1, 30 * minuteNs)
        try {
            ArrowGuessBurrow.allGuesses.add(solved)
            ArrowGuessBurrow.recentArrowOriginCandidates.add(arrow)
            (shaft + firstHead).forEach { assertNull(ArrowGuessBurrow.findArrow(it)) }

            ArrowGuessBurrow.resetArrowDetection()
            assertEquals(listOf(solved), ArrowGuessBurrow.allGuesses)
            assertNull(ArrowGuessBurrow.findArrow(secondHead))

            // A fresh click at the same coordinates must not pick up the previous lobby's partial shaft.
            ArrowGuessBurrow.recentArrowOriginCandidates.add(arrow)
            assertNull(ArrowGuessBurrow.findArrow(secondHead))
            shaft.forEach { assertNull(ArrowGuessBurrow.findArrow(it)) }
            assertNotNull(ArrowGuessBurrow.findArrow(firstHead))

            // A fully detected ray must also be eligible again in the next lobby.
            ArrowGuessBurrow.resetArrowDetection()
            ArrowGuessBurrow.recentArrowOriginCandidates.add(arrow)
            (shaft + firstHead).forEach { assertNull(ArrowGuessBurrow.findArrow(it)) }
            assertNotNull(ArrowGuessBurrow.findArrow(secondHead))
        } finally {
            BurrowDetector.clearChainState()
        }
    }

    @Test
    @ResourceLock("Diana waypoint chains")
    fun `only the chain that received a confirmed dig gets a fresh deadline`() {
        val firstDeadline = oldClock.epochMillis + 30 * minuteMs
        val secondDeadline = oldClock.epochMillis + 40 * minuteMs
        val digClock = DianaChainClock(29 * minuteNs, oldClock.epochMillis + 29 * minuteMs)
        try {
            ChainTracker.restore(ChainTracker.Snapshot(
                mapOf(0 to firstDeadline, 1 to secondDeadline),
                listOf(ChainTracker.SavedStep(listOf(arrow), 3, 10, 0),
                    ChainTracker.SavedStep(listOf(known), 3, 10, 1))
            ), digClock)
            val retired = requireNotNull(ChainTracker.onBurrowDug(3, 10, known, digClock.nanoTime))
            assertEquals(1, retired)
            ChainTracker.retire(retired)
            assertEquals(mapOf(0 to firstDeadline, 2 to digClock.epochMillis + 30 * minuteMs),
                ChainTracker.snapshot(digClock).deadlines)
        } finally {
            BurrowDetector.clearChainState()
        }
    }
}
