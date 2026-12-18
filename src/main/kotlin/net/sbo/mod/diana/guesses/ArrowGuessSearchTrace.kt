package net.sbo.mod.diana.guesses

import net.sbo.mod.utils.math.SboVec
import kotlin.time.Duration.Companion.nanoseconds

/** Records the actual search decisions. Block details are read and formatted only after a failed search. */
internal class ArrowGuessSearchTrace(private val cacheSizeBefore: Int, private val startedAt: Long) {
    private data class Sample(val block: SboVec, val distance: Double, val lineError: Double, val verdict: String) {
        override fun toString(): String = "block=$block distance=$distance normalizedLineError=$lineError verdict=$verdict"
    }

    private val rejected = mutableListOf<Sample>()
    private val alignedOutsideRange = mutableListOf<Sample>()
    private val closestOffLine = mutableListOf<Sample>()
    private var bestValidOffLine: Sample? = null
    private var outsideRange = 0
    private var offLine = 0
    var cacheHits = 0
        private set

    var stopReason = "no valid in-range block on the ray"
    var exit: SboVec? = null
    var axis: Int? = null
    var steps = 0
    var missingPoints = 0

    fun outsideRange(block: SboVec, distance: Double, lineError: Double, aligned: Boolean) {
        outsideRange++
        if (aligned) alignedOutsideRange.add(Sample(block, distance, lineError, "outside arrow color range"))
    }

    fun offLine(block: SboVec, distance: Double, lineError: Double, valid: Boolean) {
        offLine++
        if (valid && lineError < bestValidOffLine?.lineError ?: Double.POSITIVE_INFINITY) {
            bestValidOffLine = Sample(block, distance, lineError, "closest block passing terrain check outside line tolerance")
        }
        if (closestOffLine.size == NEAREST_OFF_LINE && lineError >= closestOffLine.last().lineError) return
        closestOffLine.add(Sample(block, distance, lineError, "outside line tolerance"))
        closestOffLine.sortBy(Sample::lineError)
        if (closestOffLine.size > NEAREST_OFF_LINE) closestOffLine.removeAt(NEAREST_OFF_LINE)
    }

    fun invalid(block: SboVec, distance: Double, lineError: Double, verdict: String, cacheHit: Boolean) {
        rejected.add(Sample(block, distance, lineError, verdict))
        if (cacheHit) cacheHits++
    }

    fun describe(cacheSizeAfter: Int, describeBlock: (SboVec) -> String): String {
        val elapsed = (System.nanoTime() - startedAt).nanoseconds
        return buildString {
            appendLine("  result=$stopReason timeUntilSnapshot=$elapsed exit=$exit axis=$axis steps=$steps missingPoints=$missingPoints")
            appendLine("  rejected outOfRange=$outsideRange offLine=$offLine alignedInRange=${rejected.size} " +
                "alignedOutOfRange=${alignedOutsideRange.size} invalidCacheHits=$cacheHits cacheSize=$cacheSizeBefore->$cacheSizeAfter")
            for (sample in rejected + alignedOutsideRange + closestOffLine) {
                appendLine("  $sample ${describeBlock(sample.block)}")
            }
            bestValidOffLine?.let { appendLine("  $it ${describeBlock(it.block)}") }
        }
    }

    companion object {
        private const val NEAREST_OFF_LINE = 5
    }
}
