package net.sbo.mod.diana.burrows

import net.sbo.mod.utils.time.TimeUtil
import java.util.concurrent.TimeUnit

/** Translates deadlines between the live monotonic clock and the timestamps stored on disk. */
internal class DianaChainClock(
    val nanoTime: Long = System.nanoTime(),
    val epochMillis: Long = TimeUtil.currentTimeMillis()
) {
    fun save(deadline: Long): Long = epochMillis + TimeUnit.NANOSECONDS.toMillis(deadline - nanoTime)

    fun restore(deadline: Long): Long? {
        if (deadline <= epochMillis || deadline > epochMillis + LIFETIME_MILLIS) return null
        return nanoTime + TimeUnit.MILLISECONDS.toNanos(deadline - epochMillis)
    }

    companion object {
        private val LIFETIME_MILLIS = TimeUnit.MINUTES.toMillis(30)
        val LIFETIME_NANOS = TimeUnit.MILLISECONDS.toNanos(LIFETIME_MILLIS)
    }
}
