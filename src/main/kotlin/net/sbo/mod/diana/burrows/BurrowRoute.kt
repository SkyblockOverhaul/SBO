package net.sbo.mod.diana.burrows

import net.sbo.mod.settings.categories.Warps
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.waypoint.Waypoint
import net.sbo.mod.utils.waypoint.WaypointManager
import kotlin.math.max
import kotlin.math.min

/**
 * Picks the guess or burrow to go to next, the nearest one without [Warps.groupNearbyBurrows] and [Warps.chainEndsLast].
 *
 * Group Nearby Burrows: the nearest one if it is within [NEAREST_DISTANCE] blocks, you often warp after it anyway so where
 * you end up matters little. Otherwise, of every order of the next [LOOK_AHEAD] stops, the one that gets to them soonest
 * added up, so burrows close together come before a single one only a little nearer. Each trip is flown or warped,
 * whichever is faster. With [Warps.warpByTravelTime] the trips are timed by [TravelTime]. Otherwise they are counted in
 * blocks flown. A burrow that has waited long counts more, so it isn't left behind while new ones keep showing up
 * nearer. The nearest one stays the pick unless another is [SWITCH_GAIN] better, so the line doesn't jump between two
 * about as good.
 *
 * Chain Ends Last: a chain end comes after the burrows around it if that adds at most [END_LAST_EXTRA] blocks, the spade
 * is then used with none of them close by.
 */
object BurrowRoute {
    /** With at most 7 chains this is every guess and burrow shown, more are cut down to the nearest. */
    private const val MAX_STOPS = 10
    private const val NEAREST_DISTANCE = 130.0
    private const val LOOK_AHEAD = 4
    /** A warp takes as long as flying this many blocks, and its landing to the burrow [WARP_LANDING] as long per block. */
    private const val WARP_BLOCKS = 100.0
    private const val WARP_LANDING = 0.64
    /** Waiting longer than this makes a burrow count more, twice as much after [WAIT_DOUBLE_SECONDS] more. */
    private const val WAIT_FREE_SECONDS = 60.0
    private const val WAIT_DOUBLE_SECONDS = 180.0
    private const val SWITCH_GAIN = 0.1
    /** Burrows this close to a chain end are dug before it, if there are at most [MAX_BEFORE_END] of them. */
    private const val END_DISTANCE = 100.0
    private const val MAX_BEFORE_END = 5
    private const val END_LAST_EXTRA = 30.0
    /** A guess or burrow this close to one seen before is the same one, a guess moves as it gets better. */
    private const val SAME_DISTANCE = 8.0
    private const val CACHE_NANOS = 500_000_000L

    private class Seen(var pos: SboVec, val since: Long)

    private val seen = mutableListOf<Seen>()
    private val cache = HashMap<String, Waypoint>()
    private var cacheTime = 0L
    /** The chain end being left for last. It stays so up to twice [END_LAST_EXTRA], so the line doesn't jump while you fly. */
    private var heldEnd: SboVec? = null

    /**
     * The guess or burrow to go to first from [from].
     * @param targets Every guess and burrow shown.
     */
    fun first(from: SboVec, targets: List<Waypoint>): Waypoint? {
        if (targets.size <= 1) return targets.firstOrNull()
        val now = System.nanoTime()
        if (now - cacheTime > CACHE_NANOS) {
            cache.clear()
            cacheTime = now
            updateSeen(targets, now)
        }
        val key = "${from.x.toInt()},${from.z.toInt()};" + targets.joinToString(";") { "${it.pos.x.toInt()},${it.pos.z.toInt()}" }
        // A guess can be replaced by the burrow found at the same block
        cache[key]?.takeIf { it in targets }?.let { return it }
        val nearestOrGroup = if (Warps.groupNearbyBurrows) bestFirst(from, targets, now) else targets.minBy { distance(from, it.pos) }
        val pick = if (Warps.chainEndsLast) endLast(from, nearestOrGroup, targets) else nearestOrGroup
        cache[key] = pick
        return pick
    }

    /** The burrow to go to before the chain end [pick], or [pick] if it isn't a chain end or going around it costs too much. */
    private fun endLast(from: SboVec, pick: Waypoint, targets: List<Waypoint>): Waypoint {
        if (!ChainTracker.isChainEnd(pick)) return pick
        val around = targets.filter {
            it !== pick && it.pos.distanceToIgnoringY(pick.pos) <= END_DISTANCE && !ChainTracker.isChainEnd(it)
        }
        if (around.isEmpty() || around.size > MAX_BEFORE_END) return pick

        val endFirst = from.distanceToIgnoringY(pick.pos) + shortest(pick.pos, around, null)
        val first = around.minBy { from.distanceToIgnoringY(it.pos) + shortest(it.pos, around - it, pick.pos) }
        val extra = from.distanceToIgnoringY(first.pos) + shortest(first.pos, around - first, pick.pos) - endFirst
        val allowed = if (heldEnd == pick.pos) END_LAST_EXTRA * 2 else END_LAST_EXTRA
        if (extra > allowed) {
            if (heldEnd == pick.pos) heldEnd = null
            return pick
        }
        heldEnd = pick.pos
        return first
    }

    /** The shortest way from [from] through all of [stops], then to [to] if given. */
    private fun shortest(from: SboVec, stops: List<Waypoint>, to: SboVec?): Double {
        if (stops.isEmpty()) return to?.let { from.distanceToIgnoringY(it) } ?: 0.0
        return stops.minOf { from.distanceToIgnoringY(it.pos) + shortest(it.pos, stops - it, to) }
    }

    private fun bestFirst(from: SboVec, targets: List<Waypoint>, now: Long): Waypoint {
        val byDistance = targets.sortedBy { distance(from, it.pos) }
        if (distance(from, byDistance[0].pos) <= NEAREST_DISTANCE) return byDistance[0]
        val stops = byDistance.take(MAX_STOPS)
        val n = stops.size

        val weight = DoubleArray(n) { 1 + max(0.0, waited(stops[it].pos, now) - WAIT_FREE_SECONDS) / WAIT_DOUBLE_SECONDS }
        val depthLimit = minOf(n, LOOK_AHEAD)
        // Each trip is flown or warped, whichever is faster, the fastest warp to a stop is the same from everywhere
        val byTime = Warps.warpByTravelTime
        val warp = DoubleArray(n) { if (byTime) TravelTime.warpSeconds(stops[it].pos) else warpBlocks(stops[it].pos) }
        val start = DoubleArray(n) { min(fly(from, stops[it].pos, byTime), warp[it]) }
        val legs = Array(n) { i -> DoubleArray(n) { j -> if (i == j) 0.0 else min(fly(stops[i].pos, stops[j].pos, byTime), warp[j]) } }

        // The best cost of the orders starting at each stop
        val bestFrom = DoubleArray(n) { Double.MAX_VALUE }
        val used = BooleanArray(n)

        fun search(depth: Int, last: Int, travelled: Double, cost: Double, first: Int) {
            if (cost >= bestFrom[first]) return
            if (depth == depthLimit) {
                bestFrom[first] = cost
                return
            }
            for (i in 0 until n) {
                if (used[i]) continue
                val arrival = travelled + legs[last][i]
                used[i] = true
                search(depth + 1, i, arrival, cost + weight[i] * arrival, first)
                used[i] = false
            }
        }
        for (i in 0 until n) {
            used[i] = true
            search(1, i, start[i], weight[i] * start[i], i)
            used[i] = false
        }
        val best = bestFrom.indices.minBy { bestFrom[it] }
        return if (bestFrom[best] < bestFrom[0] * (1 - SWITCH_GAIN)) stops[best] else stops[0]
    }

    /** How long flying from [from] to [to] takes, in seconds [byTime] or else in blocks. */
    private fun fly(from: SboVec, to: SboVec, byTime: Boolean): Double =
        if (byTime) TravelTime.flySeconds(from, to) else distance(from, to)

    /** How long getting to [to] with the best warp takes, in blocks flown. [Double.MAX_VALUE] without warps. */
    private fun warpBlocks(to: SboVec): Double =
        WaypointManager.allowedWarps().minOfOrNull { WARP_BLOCKS + (distance(it.pos, to) + it.extraBlocks) * WARP_LANDING } ?: Double.MAX_VALUE

    private fun distance(a: SboVec, b: SboVec): Double = if (Warps.ignoreYLevel) a.distanceToIgnoringY(b) else a.distanceTo(b)

    private fun updateSeen(targets: List<Waypoint>, now: Long) {
        val kept = targets.map { target ->
            seen.firstOrNull { it.pos.distanceToIgnoringY(target.pos) <= SAME_DISTANCE }?.also { it.pos = target.pos }
                ?: Seen(target.pos, now)
        }
        seen.clear()
        seen.addAll(kept.distinct())
    }

    private fun waited(pos: SboVec, now: Long): Double {
        val since = seen.firstOrNull { it.pos.distanceToIgnoringY(pos) <= SAME_DISTANCE }?.since ?: now
        return (now - since) / 1e9
    }
}
