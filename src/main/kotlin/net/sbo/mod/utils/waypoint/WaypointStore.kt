package net.sbo.mod.utils.waypoint

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.sbo.mod.SBO
import net.sbo.mod.diana.burrows.Burrow
import net.sbo.mod.diana.burrows.BurrowDetector
import net.sbo.mod.diana.burrows.ChainTracker
import net.sbo.mod.diana.guesses.ArrowGuessBurrow
import net.sbo.mod.diana.guesses.GuessEntry
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.data.LocalStore
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.events.impl.game.GameCloseEvent
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.time.TimeUtil
import java.util.concurrent.TimeUnit

/**
 * Keeps burrows, guesses and running chains over restarts. They belong to the player and not to a lobby, and stay until
 * their 30 minutes are over. Rare mobs and shared coordinates only exist in their lobby, so they are not saved.
 */
@SboModule
object WaypointStore {
    private const val SAVE_TICKS = 20 * 10

    @Serializable
    internal data class Pos(val x: Double, val y: Double, val z: Double) {
        fun toVec() = SboVec(x, y, z)
    }

    /** [positions] has more than one block only for arrow guesses, the current one first. */
    @Serializable
    internal data class SavedWaypoint(val text: String, val positions: List<Pos>, val timesDug: Int, val interactedWith: Boolean, val expiresAt: Long)

    @Serializable
    internal data class SavedStep(val positions: List<Pos>, val step: Int, val max: Int, val chain: Int, val expiresAt: Long)

    @Serializable
    internal data class State(
        val burrows: List<SavedWaypoint> = emptyList(),
        val spadeGuesses: List<SavedWaypoint> = emptyList(),
        val arrowGuesses: List<SavedWaypoint> = emptyList(),
        val steps: List<SavedStep> = emptyList(),
        val chains: List<Long> = emptyList(),
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val store by lazy { LocalStore("waypoints.json") }
    /**
     * What the file holds, with the expiry times in whole seconds. The file only needs a new write when this differs,
     * and not every 10 seconds.
     */
    private var lastSaved = State()

    fun init() {
        load()
        Register.onTick(SAVE_TICKS) { save() }
    }

    @SboEvent
    fun onGameClose(event: GameCloseEvent) = save()

    private fun load() {
        val text = store[Player.accountUuid()] ?: return
        runCatching { restore(json.decodeFromString(text)) }
            .onSuccess { lastSaved = inSeconds(capture()) }
            .onFailure { SBO.logger.warn("[WaypointStore] could not restore the waypoints", it) }
    }

    private fun save() {
        val state = capture()
        val compared = inSeconds(state)
        if (compared == lastSaved) return
        runCatching { store[Player.accountUuid()] = if (state == State()) null else json.encodeToString(state) }
            .onSuccess { lastSaved = compared }
            .onFailure { SBO.logger.warn("[WaypointStore] could not save the waypoints", it) }
    }

    /**
     * The [state] with every expiry time in whole seconds. They are worked out again on each capture and can be 1 ms
     * off, which alone is no reason to write the file again.
     */
    private fun inSeconds(state: State) = State(
        state.burrows.map { it.copy(expiresAt = it.expiresAt / 1000) },
        state.spadeGuesses.map { it.copy(expiresAt = it.expiresAt / 1000) },
        state.arrowGuesses.map { it.copy(expiresAt = it.expiresAt / 1000) },
        state.steps.map { it.copy(expiresAt = it.expiresAt / 1000) },
        state.chains.map { it / 1000 },
    )

    internal fun capture() = State(
        burrows = WaypointManager.getWaypointsOfType("burrow").map { saved(it, listOf(it.pos)) },
        spadeGuesses = WaypointManager.getWaypointsOfType("guess").map { saved(it, listOf(it.pos)) },
        arrowGuesses = ArrowGuessBurrow.allGuesses.mapNotNull { guess ->
            WaypointManager.getWaypointAt(guess.getCurrent(), "arrow")?.let { saved(it, guess.getVisibleChain()) }
        },
        steps = ChainTracker.runningSteps().map { SavedStep(it.positions.map(::posOf), it.step, it.max, it.chain, wallTime(it.expiresAtNanos)) },
        chains = BurrowDetector.chainExpirations().map(::wallTime),
    )

    internal fun restore(state: State) {
        state.burrows.filter { isRunning(it.expiresAt) }.forEach(::restoreBurrow)
        state.spadeGuesses.filter { isRunning(it.expiresAt) }.forEach { restoreWaypoint(it, "guess") }
        state.arrowGuesses.filter { isRunning(it.expiresAt) }.forEach(::restoreArrowGuess)
        ChainTracker.restore(state.steps.filter { isRunning(it.expiresAt) }.map {
            ChainTracker.Step(it.positions.map(Pos::toVec), it.step, it.max, it.chain, nanoTime(it.expiresAt) - ChainTracker.EXPIRE_NANOS)
        })
        BurrowDetector.restoreChains(state.chains.filter(::isRunning).map(::nanoTime))
    }

    private fun restoreBurrow(saved: SavedWaypoint) {
        val waypoint = restoreWaypoint(saved, "burrow")
        // Its particles were counted for the burrow map before the restart
        val burrow = Burrow(waypoint.pos, fromParticles = true, type = saved.text.takeIf { it != "Guess" }, waypoint = waypoint)
        BurrowDetector.restoreBurrow(burrow)
    }

    private fun restoreArrowGuess(saved: SavedWaypoint) {
        val guess = GuessEntry(saved.positions.map(Pos::toVec).toMutableList())
        ArrowGuessBurrow.allGuesses.add(guess)
        restoreWaypoint(saved, "arrow")
        guess.getRemaining().forEach(WaypointManager::addArrowSubGuess)
    }

    private fun restoreWaypoint(saved: SavedWaypoint, type: String): Waypoint {
        val pos = saved.positions.first()
        val secondsLeft = TimeUnit.MILLISECONDS.toSeconds(saved.expiresAt - TimeUtil.currentTimeMillis()).coerceAtLeast(1)
        val waypoint = Waypoint(saved.text, pos.x, pos.y, pos.z, type = type, ttl = secondsLeft)
        waypoint.timesDug = saved.timesDug
        waypoint.userInteractedWith = saved.interactedWith
        WaypointManager.addWaypoint(waypoint, playSound = false)
        return waypoint
    }

    private fun saved(waypoint: Waypoint, positions: List<SboVec>) = SavedWaypoint(
        waypoint.text, positions.map(::posOf), waypoint.timesDug, waypoint.userInteractedWith,
        wallTime(waypoint.creationNs + TimeUnit.SECONDS.toNanos(waypoint.ttl)),
    )

    private fun posOf(pos: SboVec) = Pos(pos.x, pos.y, pos.z)

    private fun isRunning(expiresAt: Long) = expiresAt > TimeUtil.currentTimeMillis()

    private fun wallTime(nanos: Long) = TimeUtil.currentTimeMillis() + TimeUnit.NANOSECONDS.toMillis(nanos - System.nanoTime())

    private fun nanoTime(wallTime: Long) = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(wallTime - TimeUtil.currentTimeMillis())
}
