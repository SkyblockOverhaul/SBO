package net.sbo.mod.diana.burrows

import net.sbo.mod.diana.guesses.ArrowGuessBurrow
import net.sbo.mod.diana.guesses.SpadeGuessOptimizer
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.TickEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.waypoint.Waypoint
import net.sbo.mod.utils.waypoint.WaypointKind.ARROW_GUESS
import net.sbo.mod.utils.waypoint.WaypointKind.KNOWN_BURROW
import net.sbo.mod.utils.waypoint.WaypointManager
import java.util.concurrent.TimeUnit

/**
 * Which step of its chain each known burrow and guess is, out of the chain's total from the dig message. Used for the
 * chain end color, the step shown on guesses, and to show a chain end treasure burrow as dug out with one click.
 *
 * Digging step k of a chain shows an arrow at step k + 1 of the same chain, and the spade points at it until the next
 * dig. So an arrow guess is step k + 1 of the dig it starts from (the nearest dig within [ARROW_ORIGIN_DISTANCE] blocks
 * of the arrow, in the last [LINK_NANOS]), and a spade guess made before the next dig is step k + 1 of that dig.
 * A burrow found by its particles takes the step of the guess it replaces: the nearest one within [MATCH_DISTANCE]
 * blocks, as arrow guesses can be that far off.
 *
 * Several chains can run at once. A dig is matched by its step number and by ownership, an exact target,
 * or a single chain within [MATCH_DISTANCE]. Each confirmed dig owns the targets for its next step,
 * with a deadline shared by their waypoints and arrow candidates.
 */
object ChainTracker {
    private const val MATCH_DISTANCE = 10.0
    /** The arrow shows up at the dug burrow, SBO reads it within 7 blocks of it. */
    private const val ARROW_ORIGIN_DISTANCE = 8.0
    private val LINK_NANOS = TimeUnit.SECONDS.toNanos(5)
    private const val PRUNE_TICKS = 20

    class Step(val positions: List<SboVec>, val step: Int, val max: Int, val chain: Int, internal val arrowTime: Long? = null) {
        val isChainEnd: Boolean get() = step == max

        fun distanceTo(pos: SboVec): Double = positions.minOf { it.distanceTo(pos) }
    }

    // Particle packets can change the winning waypoint between two renders in the same tick.
    internal var chainEndVersion = 0L
        private set

    internal fun invalidateChainEnds() {
        chainEndVersion++
    }

    private val steps = mutableListOf<Step>()
    private val deadlines = mutableMapOf<Int, Long>()

    internal data class SavedStep(val positions: List<SboVec>, val step: Int, val total: Int, val chain: Int, val arrowTime: Long? = null)
    internal data class Snapshot(val deadlines: Map<Int, Long>, val steps: List<SavedStep>)

    private class Dig(val pos: SboVec, val step: Int, val max: Int, val chain: Int, val time: Long)

    /** Recent digs whose arrow did not show yet. */
    private val digsWaitingForArrow = mutableListOf<Dig>()
    private var lastDigStep = 0
    private var lastDigMax = 0
    private var lastDigChain = 0
    private var nextChain = 0
    /** The step added for the current spade use, replaced while its guess moves. */
    private var spadeStep: Step? = null
    private var ticks = 0

    /**
     * Called when a burrow is dug.
     * @param current Its step in the chain.
     * @param max The chain's total.
     * @param pos The block dug, if known.
     */
    fun onBurrowDug(current: Int, max: Int, pos: SboVec?, now: Long = System.nanoTime()): Int? {
        expire(now)
        val previous = if (current > 1 && pos != null) ownerAt(pos) { it.step == current && it.max == max } else null
        // A new generation gives every target from this dig the same deadline. The caller retires the old
        // generation after processing the dug waypoint and any pending arrow removals.
        val chain = nextChain++
        DianaChainPersistence.pending?.record(PendingChains.Kind.DIG, pos, now, current, max, chain)
        if (current < max) deadlines[chain] = now + DianaChainClock.LIFETIME_NANOS
        lastDigStep = current
        lastDigMax = max
        lastDigChain = chain
        spadeStep = null
        digsWaitingForArrow.removeAll { now - it.time > LINK_NANOS }
        if (pos != null && current < max) digsWaitingForArrow.add(Dig(pos, current, max, chain, now))
        return previous
    }

    /**
     * Called when an arrow guess is made.
     * @param origin Where the arrow starts, at the burrow that was dug.
     * @param candidates The blocks along the arrow the burrow can be on, the best first.
     */
    fun onArrowGuess(origin: SboVec, candidates: List<SboVec>): Int? {
        if (candidates.isEmpty()) return null
        val now = System.nanoTime()
        expire(now)
        digsWaitingForArrow.removeAll { now - it.time > LINK_NANOS }
        val dig = digsWaitingForArrow.asSequence().filter { it.pos.distanceTo(origin) <= ARROW_ORIGIN_DISTANCE }.minByOrNull { it.pos.distanceTo(origin) } ?: return null
        digsWaitingForArrow.remove(dig)
        // A spade guess for the same burrow made before the arrow showed is replaced
        spadeStep?.takeIf { it.chain == dig.chain }?.let {
            steps.remove(it)
            invalidateChainEnds()
            spadeStep = null
        }
        val arrowTime = ExpiredChains.onArrowGuess(candidates, dig.step + 1, dig.max, TimeUnit.NANOSECONDS.toMillis(now - dig.time))
        DianaChainPersistence.pending?.record(PendingChains.Kind.ARROW, origin, now, owner = dig.chain, targets = candidates)
        add(candidates, dig.step + 1, dig.max, dig.chain, arrowTime)
        BurrowDetector.startedChains.onArrowTargets(dig.pos, dig.step, dig.max, candidates, dig.time)
        candidates.mapNotNull { WaypointManager.getWaypointAt(it, KNOWN_BURROW) }
            .distinct().singleOrNull()?.takeIf { it.burrowType != BurrowType.START }?.let { it.dianaChainIds = setOf(dig.chain) }
        return dig.chain
    }

    /**
     * Called every time the spade guess changes.
     * @param pos The burrow it points at.
     */
    fun onSpadeGuess(pos: SboVec): Int? {
        // Only after a dig that did not finish its chain does the spade point at that chain's next burrow
        expire(System.nanoTime())
        DianaChainPersistence.pending?.record(PendingChains.Kind.SPADE, pos)
        return replaySpade(pos)
    }

    internal fun replaySpade(pos: SboVec): Int? {
        if (lastDigStep == 0 || lastDigStep >= lastDigMax || lastDigChain !in deadlines) return null
        spadeStep?.let {
            steps.remove(it)
            invalidateChainEnds()
        }
        spadeStep = null
        nearest(pos)?.let { return it.chain.takeIf { chain -> chain == lastDigChain } }
        spadeStep = add(listOf(pos), lastDigStep + 1, lastDigMax, lastDigChain)
        return lastDigChain
    }

    /** After a lobby swap the spade points at the nearest burrow, so its guesses are no longer the last chain's next step. */
    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) {
        lastDigStep = 0
        spadeStep = null
        digsWaitingForArrow.clear()
    }

    @SboEvent
    fun onTick(event: TickEvent) {
        expire(System.nanoTime())
        if (steps.isEmpty() || ++ticks % PRUNE_TICKS != 0) return
        val owners = DianaChainPersistence.waypointKinds.flatMap { WaypointManager.getWaypointsOfKind(it) }
            .flatMapTo(mutableSetOf()) { it.dianaChainIds }
        if (steps.removeAll { it.chain !in owners }) invalidateChainEnds()
        val currentSpadeStep = spadeStep
        if (currentSpadeStep != null && currentSpadeStep !in steps) spadeStep = null
    }

    /**
     * Whether [waypoint] is the end of its chain. Burrows are often close together, so of the known burrows only the one
     * closest to the chain end step is it, and none while an arrow guess is closer (arrows hit the burrow's block, it
     * isn't seen yet). A start burrow is always the first of its chain, never the end.
     */
    fun isChainEnd(waypoint: Waypoint): Boolean {
        val step = stepAt(waypoint)?.takeIf { it.isChainEnd } ?: return false
        if (waypoint.kind != KNOWN_BURROW) return true
        if (waypoint.burrowType == BurrowType.START) return false
        val distance = step.distanceTo(waypoint.pos)
        return WaypointManager.getWaypointsOfKind(KNOWN_BURROW).none {
            it.burrowType != BurrowType.START && step.distanceTo(it.pos) < distance
        } && WaypointManager.getWaypointsOfKind(ARROW_GUESS).none { step.distanceTo(it.pos) < distance }
    }

    /** Use ownership first so a nearby waypoint from a different chain cannot change this label. */
    fun stepAt(waypoint: Waypoint): Step? {
        val owners = waypoint.dianaChainIds
        if (owners.isEmpty()) return nearest(waypoint.pos)

        // A single matching step needs no distance calculation. Keep the first on ties.
        var best: Step? = null
        var bestDistance = Double.NaN
        for (step in steps) {
            if (step.chain !in owners) continue
            if (best == null) {
                best = step
                continue
            }
            val distance = step.distanceTo(waypoint.pos)
            if (bestDistance.isNaN()) bestDistance = best.distanceTo(waypoint.pos)
            if (distance < bestDistance) {
                best = step
                bestDistance = distance
            }
        }
        return best
    }

    internal fun ownerAt(pos: SboVec, allowNearby: Boolean = true, matches: (Step) -> Boolean = { true }): Int? {
        val marked = DianaChainPersistence.waypointKinds.flatMap { kind ->
            WaypointManager.getWaypointAt(pos, kind)?.dianaChainIds.orEmpty()
        }.toSet()
        val candidates = steps.filter(matches)
        if (marked.isNotEmpty()) return candidates.asSequence().map { it.chain }.distinct().singleOrNull { it in marked }
        val block = pos.roundLocationToBlock()
        val exact = candidates.filter { step -> step.positions.any { it.roundLocationToBlock() == block } }
        if (exact.isNotEmpty()) return exact.map { it.chain }.distinct().singleOrNull()
        if (!allowNearby) return null
        return candidates.asSequence().filter { it.distanceTo(pos) <= MATCH_DISTANCE }.map { it.chain }.distinct().singleOrNull()
    }

    internal fun failureTarget(pos: SboVec, now: Long = System.nanoTime()): Step? {
        expire(now)
        val owner = ownerAt(pos, allowNearby = false) ?: return null
        return steps.firstOrNull { it.chain == owner && it.arrowTime != null }
            ?: steps.firstOrNull { it.chain == owner }
    }

    internal fun onFailure(step: Step) {
        step.arrowTime?.let(ExpiredChains::onFailure)
        retire(step.chain)
    }

    /** Returns the id of the finished chain, null if it is unclear which one it was. */
    internal fun onFinish(total: Int?, pos: SboVec?): Int? {
        if (total != null && pos != null) ExpiredChains.onBurrowDug(total, total, pos)
        val now = System.nanoTime()
        DianaChainPersistence.pending?.record(PendingChains.Kind.FINISH, pos, now, total = total)
        return finish(total, pos, now)
    }

    internal fun finish(total: Int?, pos: SboVec?, now: Long): Int? {
        expire(now)
        val matches: (Step) -> Boolean = { it.isChainEnd && (total == null || total == it.max) }
        val owner = if (pos == null) steps.asSequence().filter(matches).map { it.chain }.distinct().singleOrNull()
            else ownerAt(pos, matches = matches)
        owner?.let(::retire)
        lastDigStep = 0
        return owner
    }

    internal fun retire(chain: Int) {
        deadlines.remove(chain)
        if (steps.removeAll { it.chain == chain }) invalidateChainEnds()
        digsWaitingForArrow.removeAll { it.chain == chain }
        ArrowGuessBurrow.allGuesses.removeAll { it.chainId == chain }
        for (kind in DianaChainPersistence.waypointKinds) {
            WaypointManager.getWaypointsOfKind(kind).filter { chain in it.dianaChainIds }.forEach { waypoint ->
                waypoint.dianaChainIds -= chain
                if (waypoint.dianaChainIds.isEmpty()) {
                    WaypointManager.removeWaypoint(waypoint)
                    if (kind == KNOWN_BURROW) BurrowDetector.removeFromInternalState(waypoint.pos)
                }
            }
        }
    }

    internal fun expire(now: Long) {
        if (deadlines.values.any { now - it >= 0 }) {
            val expired = deadlines.filterValues { now - it >= 0 }.keys
            if (lastDigStep > 0 && lastDigChain in expired) {
                lastDigStep = 0
                SpadeGuessOptimizer.resumeNearest()
            }
            expired.forEach(::retire)
            SpadeGuessOptimizer.onTargetsExpired()
        }
    }

    internal fun snapshot(clock: DianaChainClock): Snapshot = Snapshot(
        deadlines.mapValues { clock.save(it.value) },
        steps.map { SavedStep(it.positions, it.step, it.max, it.chain, it.arrowTime) }
    )

    internal fun restore(saved: Snapshot, clock: DianaChainClock) {
        clear()
        saved.deadlines.forEach { (id, expiry) -> clock.restore(expiry)?.let { deadlines[id] = it } }
        saved.steps.filter { it.chain in deadlines && it.positions.isNotEmpty() && it.step in 2..it.total }
            .forEach { add(it.positions, it.step, it.total, it.chain, it.arrowTime) }
        nextChain = (deadlines.keys.maxOrNull() ?: -1) + 1
    }

    internal fun latestGeneration() = lastDigChain

    internal fun replayTargets(owner: Int, targets: List<SboVec>, step: Int, total: Int) {
        if (owner in deadlines) {
            digsWaitingForArrow.removeAll { it.chain == owner }
            add(targets, step, total, owner)
        }
    }

    /** Replace the intermediate replay targets with the final solved positions and original deadlines. */
    internal fun replacePendingSteps(owners: Map<Int, Int>, saved: Snapshot, clock: DianaChainClock) {
        for ((old, fresh) in owners) {
            val deadline = saved.deadlines[old]?.let(clock::restore)
            if (deadline == null) retire(fresh)
            else deadlines[fresh] = deadline
        }
        spadeStep = null
        if (steps.removeAll { it.chain in owners.values }) invalidateChainEnds()
        for (step in saved.steps) {
            val owner = owners[step.chain] ?: continue
            if (owner in deadlines) add(step.positions, step.step, step.total, owner, step.arrowTime)
        }
    }

    internal fun isActive(chain: Int): Boolean = chain in deadlines

    fun clear() {
        steps.clear()
        invalidateChainEnds()
        deadlines.clear()
        nextChain = 0
        lastDigStep = 0
        lastDigMax = 0
        spadeStep = null
        digsWaitingForArrow.clear()
    }

    private fun add(positions: List<SboVec>, stepNumber: Int, max: Int, chain: Int, arrowTime: Long? = null): Step {
        val step = Step(positions, stepNumber, max, chain, arrowTime)
        steps.add(step)
        invalidateChainEnds()
        return step
    }

    private fun nearest(pos: SboVec): Step? {
        var best: Step? = null
        var bestDistance = MATCH_DISTANCE
        for (step in steps) {
            for (p in step.positions) {
                val distance = p.distanceTo(pos)
                if (distance <= bestDistance) {
                    bestDistance = distance
                    best = step
                }
            }
        }
        return best
    }
}
