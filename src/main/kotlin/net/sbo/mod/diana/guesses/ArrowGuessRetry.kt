package net.sbo.mod.diana.guesses

import net.sbo.mod.utils.math.RaycastUtils
import java.util.concurrent.TimeUnit

/** Gives redraws time to arrive, even when the first retry can already recheck the block data. */
internal class ArrowGuessRetry(
    private val original: Aim,
    private val refitted: Aim?,
    val startedAt: Long,
    private var recheckCachedBlocksFirst: Boolean
) {
    data class Aim(val ray: RaycastUtils.Ray, val range: OpenEndRange<Double>)

    enum class Source { REDRAW, SHAFT_FIT, ORIGINAL }

    data class Attempt(val aim: Aim, val source: Source)

    private val redraws = linkedSetOf<Aim>()
    private val tried = hashSetOf(original)
    var attempts = 0
        private set

    val exhausted: Boolean get() = attempts == DELAYS_MS.size

    fun offerRedraw(aim: Aim): Boolean =
        aim !in tried && redraws.size < DELAYS_MS.size - attempts && redraws.add(aim)

    fun nextDue(now: Long): Attempt? {
        if (exhausted || now - startedAt < TimeUnit.MILLISECONDS.toNanos(DELAYS_MS[attempts])) return null
        attempts++

        if (recheckCachedBlocksFirst) {
            recheckCachedBlocksFirst = false
            return Attempt(original, Source.ORIGINAL)
        }

        val drawn = redraws.firstOrNull()
        if (drawn != null) {
            redraws.remove(drawn)
            tried.add(drawn)
            return Attempt(drawn, Source.REDRAW)
        }

        if (refitted != null && tried.add(refitted)) return Attempt(refitted, Source.SHAFT_FIT)
        return Attempt(original, Source.ORIGINAL)
    }

    companion object {
        private val DELAYS_MS = longArrayOf(100, 400, 1200)
    }
}
