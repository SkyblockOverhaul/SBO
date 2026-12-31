package net.sbo.mod.diana.guesses

import net.sbo.mod.diana.burrows.DianaChainClock
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.waypoint.WaypointKind.ARROW_GUESS
import net.sbo.mod.utils.waypoint.WaypointKind.ARROW_SUB_GUESS
import net.sbo.mod.utils.waypoint.WaypointManager
import kotlin.math.roundToInt

class GuessEntry internal constructor(
    private val guesses: MutableList<SboVec>,
    internal val chainId: Int? = null,
    internal val observationDeadline: Long = System.nanoTime() + DianaChainClock.LIFETIME_NANOS
) {
    /** When the arrow was solved, its burrow is only there since the dig. */
    val time = System.nanoTime()
    private var currentIndex = 0

    fun getCurrent(): SboVec = guesses[currentIndex]

    operator fun contains(vec: SboVec): Boolean = vec in guesses

    fun getRemaining(): List<SboVec> = guesses.subList(currentIndex + 1, guesses.size)

    fun getVisibleChain(): List<SboVec> =
        guesses.subList(currentIndex, guesses.size)

    /**
     * The blocks left that burrows really spawn on, see [SpadeGuessOptimizer.frequencyAt]. All of them if there is none,
     * like on ground a Hub update added. The others are only guessed once these are ruled out.
     */
    fun getLikely(): List<SboVec> {
        val left = getVisibleChain()
        return left.filter { SpadeGuessOptimizer.frequencyAt(it) > 0 }.ifEmpty { left }
    }

    /**
     * The chance in percent that the current guess is the burrow, by how often burrows spawn on each likely block. Null if
     * only one is left or none has a frequency.
     */
    fun getChance(): Int? {
        val likely = getLikely()
        val total = likely.sumOf { SpadeGuessOptimizer.frequencyAt(it) }
        if (likely.size < 2 || total == 0) return null
        return (100.0 * SpadeGuessOptimizer.frequencyAt(getCurrent()) / total).roundToInt()
    }

    fun isEquivalentTo(other: GuessEntry): Boolean = guesses.subList(currentIndex, guesses.size) == other.guesses.subList(other.currentIndex, other.guesses.size)

    fun removeSubGuess(pos: SboVec) {
        val index = guesses.indexOfFirst {
            it.roundLocationToBlock() == pos.roundLocationToBlock()
        }

        if (index == -1 || index <= currentIndex) {
            return
        }

        guesses.removeAt(index)
        WaypointManager.removeArrowWaypoint(pos, ARROW_SUB_GUESS, chainId)
    }

    fun pruneSubGuesses(isValid: (SboVec) -> Boolean) {
        val remaining = guesses.listIterator(currentIndex + 1)
        while (remaining.hasNext()) {
            val pos = remaining.next()
            if (!isValid(pos)) {
                remaining.remove()
                WaypointManager.removeArrowWaypoint(pos, ARROW_SUB_GUESS, chainId)
            }
        }
    }

    /**
     * Keeps only one of the guesses that are left.
     * @param pos The block the burrow is on.
     */
    fun keepOnly(pos: SboVec) {
        removeAllWaypoints()
        val left = guesses.subList(currentIndex, guesses.size)
        left.clear()
        left.add(pos)
        WaypointManager.addArrowGuess(pos, chainId, observationDeadline)
    }

    fun removeAllWaypoints() {
        WaypointManager.removeArrowWaypoint(getCurrent(), ARROW_GUESS, chainId)

        getRemaining().forEach {
            WaypointManager.removeArrowWaypoint(it, ARROW_SUB_GUESS, chainId)
        }
    }

    fun moveToNext(): Boolean {
        val current = getCurrent()
        val currentWaypoint = WaypointManager.getWaypointAt(current, ARROW_GUESS)

        if (currentWaypoint != null) {
            if (currentWaypoint.userInteractedWith && currentWaypoint.dianaChainIds.size <= 1) {
                // If the user interacted with the waypoint, we queue it to be removed when we get the "You dug out a Griffin Burrow!" chat message (dug 2 times).
                ArrowGuessBurrow.queueRemoval(currentWaypoint, chainId) { currentWaypoint.timesDug != 1 }
            } else {
                // Otherwise, we directly remove it (most likely a waypoint that was in a wrong position, so moveToNext was called before player can do any interaction, since this is checked every tick)
                WaypointManager.removeArrowWaypoint(current, ARROW_GUESS, chainId)
            }
        }

        val nextIndex = currentIndex + 1

        if (nextIndex in guesses.indices) {
            val next = guesses[nextIndex]
            currentIndex = nextIndex

            WaypointManager.removeArrowWaypoint(next, ARROW_SUB_GUESS, chainId)
            WaypointManager.addArrowGuess(next, chainId, observationDeadline)

            return true
        }

        return false
    }
}
