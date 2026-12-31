package net.sbo.mod.diana.burrows

import net.sbo.mod.diana.burrows.DianaChainPersistence.SavedWaypoint
import net.sbo.mod.diana.burrows.DianaChainPersistence.Snapshot
import net.sbo.mod.diana.guesses.ArrowGuessBurrow
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.waypoint.WaypointKind.KNOWN_BURROW
import net.sbo.mod.utils.waypoint.WaypointKind.SPADE_GUESS
import net.sbo.mod.utils.waypoint.WaypointManager
import java.util.concurrent.TimeUnit

/**
 * Only active between invalidation and confirmation. Keep the inputs that can retire an
 * existing chain, plus the final observations. A snapshot alone cannot express a finish.
 * Never serialize the previous profile's baseline into another profile's recovery file.
 */
internal class PendingChains(private var baseline: Snapshot?, private val clock: DianaChainClock) {
    enum class Kind { DIG, FINISH, FAILURE, FIRST_HIT, ARROW, SPADE }

    data class Event(
        val kind: Kind, val at: Long, val block: SboVec?, val step: Int = 0, val total: Int? = null,
        val owner: Int? = null, val targets: List<SboVec> = emptyList(), val type: String? = null
    ) {
        val burrowType: BurrowType? get() = type?.let(BurrowType::fromSavedId)
    }

    private val events = mutableListOf<Event>()
    private var cleared = false

    fun record(
        kind: Kind, block: SboVec?, now: Long = System.nanoTime(), step: Int = 0, total: Int? = null,
        owner: Int? = null, targets: List<SboVec> = emptyList(), type: BurrowType? = null
    ) {
        if (kind == Kind.SPADE && events.lastOrNull()?.kind == Kind.SPADE) events.removeAt(events.lastIndex)
        events.add(Event(kind, clock.save(now), block, step, total, owner, targets.toList(), type?.savedId))
    }

    fun clear() {
        baseline = null
        events.clear()
        cleared = true
    }

    // Expiry and pruning can remove inherited markers between transfers. Keep the survivors
    // only if no action was recorded and every remaining observation came from the baseline.
    fun canRetain(live: Snapshot): Boolean {
        val old = baseline ?: return false
        if (cleared || events.isNotEmpty()) return false
        if (old == live) return true
        if (live.started.uncertainUntil != null && live.started.uncertainUntil != old.started.uncertainUntil) return false
        if (live.started.possibilities.any { chains -> old.started.possibilities.none { it.containsAll(chains) } }) return false
        return old.waypointChains.deadlines.entries.containsAll(live.waypointChains.deadlines.entries) &&
            old.waypointChains.steps.containsAll(live.waypointChains.steps) &&
            old.waypoints.containsAll(live.waypoints) && old.arrows.containsAll(live.arrows)
    }

    fun checkpoint(live: Snapshot): Recovery? {
        val old = baseline
        val previous = old?.waypointChains?.deadlines.orEmpty()
        val deadlines = live.waypointChains.deadlines.filterKeys { it !in previous }
        val steps = live.waypointChains.steps.filter { it.chain in deadlines }
        val waypoints = live.waypoints.mapNotNull { point ->
            val owners = point.owners.intersect(deadlines.keys)
            val prior = old?.waypoints?.find { it.type == point.type && it.pos == point.pos }
            if (prior != null && owners.isEmpty() && prior.copy(owners = point.owners) == point) return@mapNotNull null
            // A former profile's arrow can advance or be pruned by the live solver during a warp.
            if (owners.isEmpty() && point.owners.isNotEmpty() && !point.confirmedByParticles &&
                point.type != KNOWN_BURROW.id) return@mapNotNull null
            point.copy(owners = owners)
        }
        val arrows = live.arrows.filter { arrow ->
            if (arrow.owner == null) old == null || arrow !in old.arrows else arrow.owner in deadlines
        }
        if (!cleared && events.isEmpty() && waypoints.isEmpty() && arrows.isEmpty() && deadlines.isEmpty()) return null
        return Recovery(clock.epochMillis, cleared, events.toList(), ChainTracker.Snapshot(deadlines, steps), waypoints, arrows)
    }

    data class Recovery(
        val startedAt: Long, val cleared: Boolean, val events: List<Event>, val chains: ChainTracker.Snapshot,
        val waypoints: List<SavedWaypoint>, val arrows: List<DianaChainPersistence.SavedArrow>
    ) {
        /** A manual replay must not roll back progress made after this interval began. */
        fun canRecover(current: Snapshot, now: DianaChainClock): Boolean {
            val lifetime = TimeUnit.NANOSECONDS.toMillis(DianaChainClock.LIFETIME_NANOS)
            val latest = startedAt + lifetime
            if (current.waypointChains.deadlines.values.any { it > latest } ||
                current.started.possibilities.any { set -> set.any { it.expiresAt > latest } } ||
                current.waypoints.any { it.observationExpiry > latest }) return false
            return events.any { it.at + lifetime > now.epochMillis } ||
                waypoints.any { it.observationExpiry > now.epochMillis } ||
                cleared && latest > now.epochMillis
        }

        /** Rebuild tracker state only. Never dispatch chat, particles, sounds, counters or API calls. */
        fun applyTo(saved: Snapshot?, clock: DianaChainClock) {
            val start = DianaChainClock(timeOf(startedAt, clock), startedAt)
            if (saved == null || cleared) BurrowDetector.clearChainState()
            else DianaChainPersistence.restore(saved, start)

            val owners = mutableMapOf<Int, Int>()
            val digs = mutableMapOf<Int, Event>()
            val started = BurrowDetector.startedChains
            for (event in events) {
                if (event.kind != Kind.ARROW && event.kind != Kind.SPADE) BurrowDetector.clearPendingMob()
                val now = timeOf(event.at, clock)
                val block = event.block
                when (event.kind) {
                    Kind.DIG -> {
                        val total = requireNotNull(event.total)
                        val owner = requireNotNull(event.owner)
                        started.onDig(event.step, total, block, now)
                        ChainTracker.onBurrowDug(event.step, total, block, now)?.let(ChainTracker::retire)
                        owners[owner] = ChainTracker.latestGeneration()
                        digs[owner] = event
                        if (block != null) removeDug(block)
                    }
                    Kind.FINISH -> {
                        started.onFinish(event.total, block, now)
                        ChainTracker.finish(event.total, block, now)
                        if (block != null) removeDug(block)
                    }
                    Kind.FAILURE -> if (block != null) {
                        val target = ChainTracker.failureTarget(block, now)
                        started.onFailure(block, now, target?.positions.orEmpty())
                        target?.let { ChainTracker.retire(it.chain) }
                        removeDug(block)
                    }
                    Kind.FIRST_HIT -> if (block != null) {
                        val marker = DianaChainPersistence.waypointKinds.firstNotNullOfOrNull {
                            WaypointManager.getWaypointAt(block, it)
                        }
                        if (marker?.burrowType == BurrowType.START) removeDug(block)
                        else if (marker != null && event.type != null) {
                            val owner = ChainTracker.ownerAt(block)
                            val deadline = clock.save(marker.observationDeadline())
                            val confirmed = BurrowDetector.isParticleConfirmed(block)
                            removeDug(block)
                            WaypointManager.removeWaypoint(marker)
                            val hit = SavedWaypoint(KNOWN_BURROW.id, event.type, block, 1,
                                confirmed, setOfNotNull(owner), deadline)
                            DianaChainPersistence.restoreObservations(listOf(hit), emptyList(), clock)
                        }
                        if (event.burrowType == BurrowType.MOB) BurrowDetector.restorePendingMob(block, now)
                    }
                    Kind.SPADE -> if (block != null) ChainTracker.replaySpade(block)
                    Kind.ARROW -> {
                        val dig = digs[event.owner] ?: continue
                        started.onArrowTargets(dig.block ?: continue, dig.step, requireNotNull(dig.total),
                            event.targets, timeOf(dig.at, clock))
                        ChainTracker.replayTargets(owners.getValue(requireNotNull(event.owner)), event.targets, dig.step + 1, dig.total)
                    }
                }
            }
            ChainTracker.replacePendingSteps(owners, chains, clock)
            started.estimate(clock.nanoTime)
            ChainTracker.expire(clock.nanoTime)
            DianaChainPersistence.restoreObservations(waypoints.mapNotNull { point ->
                val mapped = point.owners.mapNotNullTo(mutableSetOf()) { owners[it] }
                if (mapped.isEmpty() && point.owners.isNotEmpty()) return@mapNotNull null
                if (point.type == KNOWN_BURROW.id && point.burrowType != BurrowType.START) {
                    if (mapped.isEmpty()) ChainTracker.ownerAt(point.pos)?.let(mapped::add)
                    ArrowGuessBurrow.removeArrowGuessFromSubGuess(point.pos)
                    ArrowGuessBurrow.removeFromInternalState(point.pos)
                    WaypointManager.removeWaypointAt(point.pos, SPADE_GUESS)
                }
                point.copy(owners = mapped)
            }, arrows.mapNotNull { arrow ->
                if (arrow.owner == null) arrow else arrow.copy(owner = owners[arrow.owner] ?: return@mapNotNull null)
            }, clock)
        }

        private fun timeOf(epoch: Long, clock: DianaChainClock) =
            clock.nanoTime + TimeUnit.MILLISECONDS.toNanos(epoch - clock.epochMillis)

        private fun removeDug(block: SboVec) {
            ArrowGuessBurrow.removeArrowGuessFromSubGuess(block)
            ArrowGuessBurrow.removeFromInternalState(block)
            for (kind in DianaChainPersistence.waypointKinds) {
                val point = WaypointManager.getWaypointAt(block, kind) ?: continue
                if (point.dianaChainIds.isEmpty()) WaypointManager.removeWaypoint(point)
            }
            if (WaypointManager.getWaypointAt(block, KNOWN_BURROW) == null) BurrowDetector.removeFromInternalState(block)
        }
    }
}
