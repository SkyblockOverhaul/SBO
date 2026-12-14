package net.sbo.mod.diana.highlight

import net.sbo.mod.diana.DianaMobDetect
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * A mob you dug out, finds out which name stand is yours. Like [DianaMobDetect.OwnSpawn] it waits a moment for all
 * candidates and takes none when they can't be told apart.
 */
internal class DugMob(private val mob: String, private val timeNs: Long, private val fromCocoon: Boolean = false) {
    private class Candidate(val uuid: UUID, val distance: Double, val delayNs: Long, val seenNs: Long)

    private val group = ExtraHighlightMob.of(mob)
    private val windowNs = if (fromCocoon) DianaMobDetect.COCOON_HATCH_WINDOW_NS else DIG_WINDOW_NS
    private val maxDistance = if (fromCocoon) COCOON_DISTANCE else DIG_DISTANCE
    private val candidates = mutableMapOf<UUID, Candidate>()

    /** How many of its stands are not known yet. */
    private var left = if (group == ExtraHighlightMob.LYNX) 2 else 1

    /** The name of a stand comes up to a second after it. */
    fun isOver(now: Long): Boolean = left == 0 || now - timeNs > windowNs + MOB_LEAD_NS

    fun canMatch(name: String, loadTimeNs: Long, distance: Double): Boolean {
        // What hatches from a cocoon is a new stand, one that was already there is another mob
        val earliest = if (fromCocoon) 0L else -MOB_LEAD_NS
        if (loadTimeNs - timeNs !in earliest..windowNs || distance > maxDistance) return false
        return if (group == ExtraHighlightMob.LYNX) ExtraHighlightMob.of(name) == group else mob in name
    }

    fun observeCandidate(uuid: UUID, distance: Double, loadTimeNs: Long, now: Long) {
        if (uuid !in candidates) candidates[uuid] = Candidate(uuid, distance, abs(loadTimeNs - timeNs), now)
    }

    /** The stands that turned out to be yours since the last call. */
    fun takeMatches(now: Long, owned: Set<UUID>): List<UUID> {
        // Candidates that died or unloaded stay in the comparison, being gone doesn't make the other one yours
        val open = candidates.values.filter { it.uuid !in owned }
        val firstSeen = open.minOfOrNull { it.seenNs } ?: return emptyList()
        if (now - firstSeen < DianaMobDetect.COLLECT_CANDIDATES_NS) return emptyList()

        val matches = if (open.size <= left) open else findNearest(open) ?: findTimely(open) ?: return emptyList()
        left -= matches.size
        return matches.map { it.uuid }.onEach { candidates.remove(it) }
    }

    private fun findNearest(open: List<Candidate>): List<Candidate>? {
        val sorted = open.sortedBy { it.distance }
        val last = sorted[left - 1]
        return sorted.take(left).takeIf {
            last.distance <= DianaMobDetect.CLOSE_SPAWN_DISTANCE &&
                sorted[left].distance - last.distance >= DianaMobDetect.SPAWN_DISTANCE_MARGIN
        }
    }

    private fun findTimely(open: List<Candidate>): List<Candidate>? {
        // A cocoon can hatch at any time
        if (fromCocoon) return null
        val sorted = open.sortedBy { it.delayNs }
        val last = sorted[left - 1]
        val farthest = sorted.take(left).maxOf { it.distance }
        val expected = open.map { it.distance }.sorted()[left - 1]
        return sorted.take(left).takeIf {
            farthest <= DianaMobDetect.CLOSE_SPAWN_DISTANCE && farthest - expected < DianaMobDetect.SPAWN_DISTANCE_MARGIN &&
                last.delayNs <= DianaMobDetect.CLOSE_SPAWN_TIME_NS &&
                sorted[left].delayNs - last.delayNs >= DianaMobDetect.SPAWN_TIME_MARGIN_NS
        }
    }

    private companion object {
        const val DIG_DISTANCE = 8.0
        const val COCOON_DISTANCE = 20.0
        /** The mob can show up a moment before the message. */
        val MOB_LEAD_NS = TimeUnit.MILLISECONDS.toNanos(1500L)
        val DIG_WINDOW_NS = TimeUnit.SECONDS.toNanos(3L)
    }
}
