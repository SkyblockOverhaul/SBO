package net.sbo.mod.test

import net.sbo.mod.diana.burrows.BurrowDetector
import net.sbo.mod.diana.burrows.ChainTracker
import net.sbo.mod.diana.guesses.ArrowGuessBurrow
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.time.TimeUtil
import net.sbo.mod.utils.waypoint.WaypointManager
import net.sbo.mod.utils.waypoint.WaypointStore
import net.sbo.mod.utils.waypoint.WaypointStore.Pos
import net.sbo.mod.utils.waypoint.WaypointStore.SavedStep
import net.sbo.mod.utils.waypoint.WaypointStore.SavedWaypoint
import net.sbo.mod.utils.waypoint.WaypointStore.State
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Isolated
import kotlin.math.abs

@Isolated
class WaypointStoreTest {
    private val inTenMinutes = TimeUtil.currentTimeMillis() + 600_000

    @AfterEach
    fun clear() {
        listOf("burrow", "guess", "arrow", "subGuess").forEach(WaypointManager::removeAllOfType)
        BurrowDetector.burrows.clear()
        ArrowGuessBurrow.allGuesses.clear()
        ChainTracker.clear()
    }

    private fun saved(text: String, expiresAt: Long, vararg positions: Pos) = SavedWaypoint(text, positions.toList(), 1, true, expiresAt)

    @Test
    fun `restored waypoints are captured the same with their old expiry`() {
        val state = State(
            burrows = listOf(saved("Mob", inTenMinutes, Pos(1.0, 80.0, 2.0))),
            spadeGuesses = listOf(saved("Guess", inTenMinutes, Pos(50.0, 80.0, 2.0))),
            arrowGuesses = listOf(saved("Guess", inTenMinutes, Pos(90.0, 80.0, 2.0), Pos(99.0, 81.0, 3.0))),
            steps = listOf(SavedStep(listOf(Pos(1.0, 80.0, 2.0)), 3, 7, 4, inTenMinutes)),
            chains = listOf(inTenMinutes),
        )

        WaypointStore.restore(state)
        val captured = WaypointStore.capture()

        assertEquals(withoutTimes(state), withoutTimes(captured))
        timesOf(captured).forEach { assertTrue(abs(it - inTenMinutes) < 2_000, "expires ${it - inTenMinutes} ms off") }
        assertEquals("Mob", BurrowDetector.burrows.values.single().type)
        assertEquals(SboVec(99.0, 81.0, 3.0), WaypointManager.getWaypointsOfType("subGuess").single().pos)
    }

    @Test
    fun `expired waypoints are not restored`() {
        val expired = TimeUtil.currentTimeMillis() - 1
        val chains = BurrowDetector.chains

        WaypointStore.restore(State(
            burrows = listOf(saved("Mob", expired, Pos(1.0, 80.0, 2.0))),
            arrowGuesses = listOf(saved("Guess", expired, Pos(90.0, 80.0, 2.0))),
            steps = listOf(SavedStep(listOf(Pos(1.0, 80.0, 2.0)), 3, 7, 4, expired)),
            chains = listOf(expired),
        ))

        assertTrue(WaypointManager.getAllGuessesAndBurrows().isEmpty())
        assertTrue(ChainTracker.runningSteps().isEmpty())
        assertEquals(chains, BurrowDetector.chains)
    }

    private fun timesOf(state: State) =
        (state.burrows + state.spadeGuesses + state.arrowGuesses).map { it.expiresAt } + state.steps.map { it.expiresAt } + state.chains

    private fun withoutTimes(state: State) = State(
        state.burrows.map { it.copy(expiresAt = 0) },
        state.spadeGuesses.map { it.copy(expiresAt = 0) },
        state.arrowGuesses.map { it.copy(expiresAt = 0) },
        state.steps.map { it.copy(expiresAt = 0) },
        state.chains.map { 0 },
    )
}
