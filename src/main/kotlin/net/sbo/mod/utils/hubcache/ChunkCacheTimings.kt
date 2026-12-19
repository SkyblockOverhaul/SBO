package net.sbo.mod.utils.hubcache

import it.unimi.dsi.fastutil.ints.Int2LongAVLTreeMap
import java.util.Locale

/** Client-thread diagnostics. Keep each budget's samples across level changes and reconnects. */
internal class ChunkCacheTimings {
    val replacementCall = Samples()
    val replacementTick = Samples()
    val backgroundTick = Samples()

    // Only active samples count. Keep frequencies at microsecond resolution instead of a list
    // of all calls since launch. Mean and maximum use the original nanosecond measurements.
    class Samples {
        private val micros = Int2LongAVLTreeMap()
        private var count = 0L
        private var total = 0L
        private var max = 0L

        fun record(nanos: Long) {
            count++
            total += nanos
            max = maxOf(max, nanos)
            micros.addTo(((nanos + 500) / 1000).toInt(), 1L)
        }

        private fun atRank(rank: Long): Int {
            var seen = 0L
            for (entry in micros.int2LongEntrySet()) {
                seen += entry.longValue
                if (seen >= rank) return entry.intKey
            }
            error("Rank outside sample range")
        }

        override fun toString(): String {
            if (count == 0L) return "n=0"
            val median = (atRank((count + 1) / 2).toLong() + atRank(count / 2 + 1)) / 2_000.0
            return String.format(
                Locale.ROOT, "n=%d mean=%.3f median=%.3f p95=%.3f max=%.3f",
                count, total / 1e6 / count, median, atRank(count - count / 20) / 1000.0, max / 1e6
            )
        }
    }

    companion object {
        private val byBudget = mutableMapOf<Int, ChunkCacheTimings>()

        fun forBudget(ms: Int): ChunkCacheTimings = byBudget.getOrPut(ms) { ChunkCacheTimings() }
    }
}
