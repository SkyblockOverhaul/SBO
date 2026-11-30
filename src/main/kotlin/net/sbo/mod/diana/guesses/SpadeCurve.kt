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

    init {
        val last = DoubleArray(4)
        val point = DoubleArray(4)
        for (i in 0..PIECES) {
            weigh(i * PIECE_T, point)
            if (i > 0) {
                pieceX[i - 1] = point[0] - last[0]
                pieceY[i - 1] = point[1] - last[1]
                pieceZ[i - 1] = point[2] - last[2]
                pieceEnd[i - 1] = point[3] - last[3]
            }
            point.copyInto(last)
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
        for (end in ends(points)) {
            val cx = floor(end.x)
            val cy = (end.y - 1).roundToInt().toDouble()
            val cz = floor(end.z)
            for (dx in -PICK_SIDE..PICK_SIDE) for (dz in -PICK_SIDE..PICK_SIDE) for (dy in -PICK_UP..PICK_UP) {
                val block = SboVec(cx + dx, cy + dy, cz + dz)
                val error = error(points, block)
                if (bestOfAny == null || error < bestOfAny.second) bestOfAny = block to error
                if ((best == null || error < best.second) && canHold(block)) best = block to error
            }
        }
        if (best != null && best.second <= MAX_ERROR) return best
        return if (bestOfAny != null && bestOfAny.second <= MAX_ERROR) bestOfAny else best
    }

    /** Whether the particles are on the curve with the burrow on [block]. */
    fun fits(points: List<SboVec>, block: SboVec) = error(points, block) <= MAX_ERROR

    /** How far the particle farthest off the curve is from it, with the burrow on [block]. */
    private fun error(points: List<SboVec>, block: SboVec): Double {
        val x = block.x + 0.5
        val y = block.y + 1
        val z = block.z + 0.5
        val n = stepCount(x, y, z)
        if (n < points.size - 1) return Double.MAX_VALUE
        var worst = 0.0
        val point = DoubleArray(4)
        for (i in 1..<points.size) {
            weigh(i / n, point)
            val dx = point[0] + point[3] * x - points[i].x
            val dy = point[1] + point[3] * y - points[i].y
            val dz = point[2] + point[3] * z - points[i].z
            worst = max(worst, dx * dx + dy * dy + dz * dz)
        }
        return sqrt(worst)
    }

    /**
     * The places the curve can end. For a given step count the end is linear in the particles, so it is solved for every
     * step count and kept where the curve to that end comes closest to having that step count.
     */
    private fun ends(points: List<SboVec>): List<SboVec> {
        val ends = ArrayList<SboVec>()
        val point = DoubleArray(4)
        var end = SboVec.ZERO
        var off = Double.MAX_VALUE
        var offBefore = Double.MAX_VALUE
        val first = ceil((max(N_MIN, points.size - 1.0) - N_MIN) / N_STEP).toInt()
        for (k in first..<N_COUNT) {
            val n = N_MIN + k * N_STEP
            var x = 0.0
            var y = 0.0
            var z = 0.0
            var weight = 0.0
            for (i in 1..<points.size) {
                weigh(i / n, point)
                x += point[3] * (points[i].x - point[0])
                y += point[3] * (points[i].y - point[1])
                z += point[3] * (points[i].z - point[2])
                weight += point[3] * point[3]
            }
            x /= weight
            y /= weight
            z /= weight
            val offNow = abs(stepCount(x, y, z) - n)
            if (off < N_SLACK && off <= offBefore && off <= offNow) ends.add(end)
            offBefore = off
            off = offNow
            if (off < N_SLACK) end = SboVec(x, y, z)
        }
        if (off < N_SLACK && off <= offBefore) ends.add(end)
        return ends
    }

    /** The step count of the curve ending at (x, y, z). */
    private fun stepCount(x: Double, y: Double, z: Double): Double {
        var length = 0.0
        for (i in 0..<PIECES) {
            val dx = pieceX[i] + pieceEnd[i] * x
            val dy = pieceY[i] + pieceEnd[i] * y
            val dz = pieceZ[i] + pieceEnd[i] * z
            length += sqrt(dx * dx + dy * dy + dz * dz)
        }
        return length / STEP_LENGTH
    }

    /** The curve's point at [t] is the first three values put in [point] + the fourth * P3. */
    private fun weigh(t: Double, point: DoubleArray) {
        val u = 1 - t
        val a = u * u * u
        val b = 3 * u * u * t
        val c = 3 * u * t * t
        point[0] = a * p0.x + b * p1.x
        point[1] = a * p0.y + b * p1.y + 3 * c
        point[2] = a * p0.z + b * p1.z
        point[3] = c + t * t * t
    }

    companion object {
        /** The particles are off by the rounding to floats, at most 0.00005 was measured. */
        const val MAX_ERROR = 0.0001

        private const val STEP_LENGTH = 1.8875
        private const val PIECES = 19
        private const val PIECE_T = 0.05
        private const val PICK_SIDE = 3
        private const val PICK_UP = 2

        // The step counts tried for the curve: N_MIN, N_MIN + N_STEP, ... up to 260
        private const val N_MIN = 1.0
        private const val N_STEP = 0.02
        private const val N_COUNT = 12951
        /** How far the step count of an end may be off the one it was solved for. */
        private const val N_SLACK = 0.1
    }
}
