package net.sbo.mod.diana.guesses

import net.sbo.mod.utils.math.SboVec
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The spade's dripping lava trail, a cubic Bézier curve:
 * - P0 is the first particle, 1 block out from the eyes along the look
 * - P1 is P0 + 4 * look + 3 blocks up
 * - P2 is P3 + 3 blocks up
 * - P3 is the top center of the burrow
 *
 * Particle i is at t = i / n. The step count n is the curve's length / [STEP_LENGTH], with the length measured along
 * straight pieces between t = 0, 0.05, 0.1, ..., 0.95. Measured in game this is exact, the particles are only off by
 * the rounding of their coordinates to floats.
 *
 * So the burrow is the only unknown, and from the second particle on a block either fits or it doesn't.
 *
 * @param p0 The first particle.
 * @param look The look the server used.
 */
internal class SpadeCurve(private val p0: SboVec, look: SboVec) {
    private val p1 = p0 + look * 4.0 + SboVec(0.0, 3.0, 0.0)

    // Each piece of the length is (pieceX, pieceY, pieceZ) + pieceEnd * P3
    private val pieceX = DoubleArray(PIECES)
    private val pieceY = DoubleArray(PIECES)
    private val pieceZ = DoubleArray(PIECES)
    private val pieceEnd = DoubleArray(PIECES)
    private val distanceToSteps: Double
    private val lengthBoundSlack: Double

    init {
        val last = DoubleArray(4)
        for (i in 0..PIECES) {
            weigh(i * PIECE_T) { x, y, z, endWeight ->
                if (i > 0) {
                    pieceX[i - 1] = x - last[0]
                    pieceY[i - 1] = y - last[1]
                    pieceZ[i - 1] = z - last[2]
                    pieceEnd[i - 1] = endWeight - last[3]
                }
                last[0] = x
                last[1] = y
                last[2] = z
                last[3] = endWeight
            }
        }
        distanceToSteps = pieceEnd.sum() / STEP_LENGTH
        lengthBoundSlack = if (withinBoundRange(p0.x, p0.y, p0.z) && withinBoundRange(p1.x, p1.y, p1.z)) {
            stepCount(p0.x, p0.y, p0.z) + N_SLACK + BOUND_ROUNDING_ALLOWANCE
        } else {
            Double.POSITIVE_INFINITY
        }
    }

    /**
     * The block that fits the particles best, with its error, see [error]. A block [canHold] accepts is used unless only
     * another one fits within [MAX_ERROR].
     * @param points The particles, from the first on, at least 2.
     * @param canHold Whether a burrow can be on a block.
     */
    fun solve(points: List<SboVec>, canHold: (SboVec) -> Boolean): Pair<SboVec, Double>? {
        var best: Pair<SboVec, Double>? = null
        var bestOfAny: Pair<SboVec, Double>? = null
        val ends = ends(points)
        for ((index, end) in ends.withIndex()) {
            val cx = floor(end.x)
            val cy = (end.y - 1).roundToInt().toDouble()
            val cz = floor(end.z)
            for (dx in -PICK_SIDE..PICK_SIDE) for (dz in -PICK_SIDE..PICK_SIDE) for (dy in -PICK_UP..PICK_UP) {
                val x = cx + dx
                val y = cy + dy
                val z = cz + dz
                // Preserve the first visit and tie order without allocating a set of blocks.
                if (index > 0 && alreadyTried(ends, index, x, y, z)) continue
                val error = error(points, x, y, z, best?.second ?: Double.POSITIVE_INFINITY)
                if (best != null && error >= best.second) continue
                val block = SboVec(x, y, z)
                if (bestOfAny == null || error < bestOfAny.second) bestOfAny = block to error
                if (canHold(block)) best = block to error
            }
        }
        if (best != null && best.second <= MAX_ERROR) return best
        return if (bestOfAny != null && bestOfAny.second <= MAX_ERROR) bestOfAny else best
    }

    private fun alreadyTried(ends: List<SboVec>, index: Int, x: Double, y: Double, z: Double): Boolean {
        for (i in 0..<index) {
            val end = ends[i]
            if (abs(x - floor(end.x)) <= PICK_SIDE && abs(z - floor(end.z)) <= PICK_SIDE &&
                abs(y - (end.y - 1).roundToInt()) <= PICK_UP
            ) return true
        }
        return false
    }

    /** Whether the particles are on the curve with the burrow on [block]. */
    fun fits(points: List<SboVec>, block: SboVec) = error(points, block.x, block.y, block.z, MAX_ERROR) <= MAX_ERROR

    /** Once a particle exceeds the limit this block cannot improve either incumbent. */
    private fun error(points: List<SboVec>, bx: Double, by: Double, bz: Double, limit: Double): Double {
        val x = bx + 0.5
        val y = by + 1
        val z = bz + 0.5
        val n = stepCount(x, y, z)
        if (n < points.size - 1) return Double.MAX_VALUE
        val limitSq = limit * limit
        var worst = 0.0
        for (i in 1..<points.size) {
            weigh(i / n) { baseX, baseY, baseZ, endWeight ->
                val particle = points[i]
                val dx = baseX + endWeight * x - particle.x
                val dy = baseY + endWeight * y - particle.y
                val dz = baseZ + endWeight * z - particle.z
                worst = max(worst, dx * dx + dy * dy + dz * dz)
            }
            if (worst > limitSq && sqrt(worst) > limit) return Double.POSITIVE_INFINITY
        }
        return sqrt(worst)
    }

    /**
     * The places the curve can end. For a given step count the end is linear in the particles, so it is solved for every
     * step count and kept where the curve to that end comes closest to having that step count.
     */
    private fun ends(points: List<SboVec>): List<SboVec> {
        val ends = ArrayList<SboVec>()
        var endX = 0.0
        var endY = 0.0
        var endZ = 0.0
        var off = Double.MAX_VALUE
        var offBefore = Double.MAX_VALUE
        val size = points.size
        val weights = Array(size - 1) { sweepWeights(it + 1) }
        val first = ceil((max(N_MIN, size - 1.0) - N_MIN) / N_STEP).toInt()
        for (k in first..<N_COUNT) {
            val n = N_MIN + k * N_STEP
            var x = 0.0
            var y = 0.0
            var z = 0.0
            var weight = 0.0
            for (i in 1..<size) {
                val w = weights[i - 1]
                val offset = k * 4
                val a = w[offset]
                val b = w[offset + 1]
                val c = w[offset + 2]
                val endWeight = w[offset + 3]
                val particle = points[i]
                x += endWeight * (particle.x - (a * p0.x + b * p1.x))
                y += endWeight * (particle.y - (a * p0.y + b * p1.y + 3 * c))
                z += endWeight * (particle.z - (a * p0.z + b * p1.z))
                weight += endWeight * endWeight
            }
            x /= weight
            y /= weight
            z /= weight
            val offNow = stepCountError(x, y, z, n)
            if (off < N_SLACK && off <= offBefore && off <= offNow) ends.add(SboVec(endX, endY, endZ))
            offBefore = off
            off = offNow
            endX = x
            endY = y
            endZ = z
        }
        if (off < N_SLACK && off <= offBefore) ends.add(SboVec(endX, endY, endZ))
        return ends
    }

    private fun stepCountError(x: Double, y: Double, z: Double, n: Double): Double {
        val dx = x - p0.x
        val dy = y - p0.y
        val dz = z - p0.z
        val straightSteps = sqrt(dx * dx + dy * dy + dz * dz) * distanceToSteps
        // Moving the endpoint adds a nonnegative multiple of (dx, dy, dz) to each piece. By the triangle
        // inequality in both directions, their summed length differs from the straight length by at most
        // the summed length with the endpoint at p0.
        if (abs(straightSteps - n) > lengthBoundSlack && withinBoundRange(x, y, z)) {
            return Double.POSITIVE_INFINITY
        }
        return abs(stepCount(x, y, z) - n)
    }

    private fun withinBoundRange(x: Double, y: Double, z: Double): Boolean =
        abs(x) <= BOUND_COORDINATE_LIMIT && abs(y) <= BOUND_COORDINATE_LIMIT && abs(z) <= BOUND_COORDINATE_LIMIT

    /** The step count of the curve ending at (x, y, z). */
    private fun stepCount(x: Double, y: Double, z: Double): Double {
        var length = 0.0
        for (i in 0..<PIECES) length += pieceLength(i, x, y, z)
        return length / STEP_LENGTH
    }

    private fun pieceLength(i: Int, x: Double, y: Double, z: Double): Double {
        val dx = pieceX[i] + pieceEnd[i] * x
        val dy = pieceY[i] + pieceEnd[i] * y
        val dz = pieceZ[i] + pieceEnd[i] * z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /** The curve's point at [t] is the base coordinates plus the end weight times P3. */
    private inline fun weigh(t: Double, use: (Double, Double, Double, Double) -> Unit) {
        val u = 1 - t
        val a = u * u * u
        val b = 3 * u * u * t
        val c = 3 * u * t * t
        use(
            a * p0.x + b * p1.x,
            a * p0.y + b * p1.y + 3 * c,
            a * p0.z + b * p1.z,
            c + t * t * t,
        )
    }

    companion object {
        /** The particles are off by the rounding to floats, at most 0.00005 was measured. */
        const val MAX_ERROR = 0.0001

        private const val STEP_LENGTH = 1.8875
        private const val PIECES = 19
        private const val PIECE_T = 0.05
        private const val PICK_SIDE = 3
        private const val PICK_UP = 2

        // Within this coordinate range each 19-piece sum stays below 2e11 blocks. Allow for rounding in both
        // sums and the straight length before rejecting a candidate.
        private const val BOUND_COORDINATE_LIMIT = 1e9
        private const val BOUND_ROUNDING_ALLOWANCE = 0.002

        // The step counts tried for the curve: N_MIN, N_MIN + N_STEP, ... up to 260
        private const val N_MIN = 1.0
        private const val N_STEP = 0.02
        private const val N_COUNT = 12951
        // Early guesses use at most eight samples after p0. Populate each row only when needed.
        private val sweep = arrayOfNulls<DoubleArray>(8)

        private fun sweepWeights(i: Int): DoubleArray {
            if (i <= sweep.size) sweep[i - 1]?.let { return it }
            val row = DoubleArray(4 * N_COUNT)
            for (k in 0..<N_COUNT) {
                val t = i / (N_MIN + k * N_STEP)
                val u = 1 - t
                row[4 * k] = u * u * u
                row[4 * k + 1] = 3 * u * u * t
                val c = 3 * u * t * t
                row[4 * k + 2] = c
                row[4 * k + 3] = c + t * t * t
            }
            if (i <= sweep.size) sweep[i - 1] = row
            return row
        }

        /** How far the step count of an end may be off the one it was solved for. */
        private const val N_SLACK = 0.1
    }
}
