package net.sbo.mod.diana

import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * The name stands that could belong to a mob you spawned. Waits a moment for all of them and matches none when they
 * can't be told apart.
 *
 * @param useLoadTime Whether the mob shows up right after the spawn, so the load time can decide between close stands.
 */
internal class SpawnCandidates(private val spawnTimeNs: Long, private val useLoadTime: Boolean) {
    private inner class Candidate(val uuid: UUID, val distance: Double, val loadTimeNs: Long, val seenNs: Long) {
        val delayNs = abs(loadTimeNs - spawnTimeNs)
    }

    private val candidates = mutableMapOf<UUID, Candidate>()
    val uuids: Set<UUID> get() = candidates.keys

    fun observe(uuid: UUID, distance: Double, loadTimeNs: Long, now: Long) {
        if (uuid !in candidates) candidates[uuid] = Candidate(uuid, distance, loadTimeNs, now)
    }

    fun loadTimeNs(uuid: UUID): Long = candidates.getValue(uuid).loadTimeNs

    fun remove(uuids: Collection<UUID>) {
        candidates.keys.removeAll(uuids.toSet())
    }

    /** Up to [count] stands that are yours, [lastChance] skips the wait for more candidates. */
    fun findMatches(now: Long, owned: Set<UUID>, count: Int = 1, lastChance: Boolean = false): List<UUID> {
        val firstSeen = candidates.values.minOfOrNull { it.seenNs } ?: return emptyList()
        if (now - firstSeen < COLLECT_CANDIDATES_NS && !lastChance) return emptyList()

        // Keep candidates that died or unloaded in the comparison. Their absence is not evidence of ownership.
        val unclaimed = candidates.values.filter { it.uuid !in owned }
        val matches = if (unclaimed.size <= count) unclaimed else findNearest(unclaimed, count) ?: findTimely(unclaimed, count)
        return matches.orEmpty().map { it.uuid }
    }

    private fun findNearest(unclaimed: List<Candidate>, count: Int): List<Candidate>? {
        val sorted = unclaimed.sortedBy { it.distance }
        val farthest = sorted[count - 1].distance
        return sorted.take(count).takeIf {
            farthest <= CLOSE_SPAWN_DISTANCE && sorted[count].distance - farthest >= SPAWN_DISTANCE_MARGIN
        }
    }

    private fun findTimely(unclaimed: List<Candidate>, count: Int): List<Candidate>? {
        if (!useLoadTime) return null
        val sorted = unclaimed.sortedBy { it.delayNs }
        val timely = sorted.take(count)
        val latest = timely.last().delayNs
        val farthest = timely.maxOf { it.distance }
        val nearest = unclaimed.map { it.distance }.sorted()[count - 1]
        return timely.takeIf {
            farthest <= CLOSE_SPAWN_DISTANCE && farthest - nearest < SPAWN_DISTANCE_MARGIN &&
                latest <= CLOSE_SPAWN_TIME_NS && sorted[count].delayNs - latest >= SPAWN_TIME_MARGIN_NS
        }
    }

    private companion object {
        const val CLOSE_SPAWN_DISTANCE = 6.0
        const val SPAWN_DISTANCE_MARGIN = 2.0
        val COLLECT_CANDIDATES_NS = TimeUnit.MILLISECONDS.toNanos(500L)
        val CLOSE_SPAWN_TIME_NS = TimeUnit.MILLISECONDS.toNanos(500L)
        val SPAWN_TIME_MARGIN_NS = TimeUnit.MILLISECONDS.toNanos(250L)
    }
}
