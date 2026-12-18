@file:CommonCode

package net.sbo.mod.guis.events

import net.sbo.mod.utils.events.annotations.CommonCode
import net.sbo.mod.utils.math.NumberUtil
import net.sbo.mod.utils.time.TimeUtil
import java.util.Locale

/** Amount per hour of [timeMs] playtime, null below one minute of playtime. */
internal fun perHour(value: Double, timeMs: Long): Double? = if (timeMs < 60_000) null else value / (timeMs / 3_600_000.0)

internal fun formatPerHour(value: Double?) = value?.let { "${NumberUtil.formatNumber(it)}/h" } ?: "–"

/** A per hour amount with decimals for small values, so 0.04 chimeras per hour do not show as 0. */
internal fun formatRate(value: Double?): String = value?.let {
    when {
        it >= 100 -> NumberUtil.formatNumber(it)
        it >= 10 -> String.format(Locale.ROOT, "%.1f", it)
        else -> String.format(Locale.ROOT, "%.2f", it)
    } + "/h"
} ?: "–"

/** A duration with seconds below one hour, so 1m 56s does not show as 1m. Longer ones show like [TimeUtil.formatTime]. */
internal fun formatDuration(ms: Long): String {
    if (ms >= 3_600_000) return TimeUtil.formatTime(ms)
    val seconds = ms / 1000
    return if (seconds < 60) "${seconds}s" else "${seconds / 60}m ${seconds % 60}s"
}

/** A plain number with up to two decimals, the same steps as [formatRate]. */
internal fun formatRatio(value: Double): String = when {
    value >= 100 -> NumberUtil.formatNumber(value)
    value >= 10 -> String.format(Locale.ROOT, "%.1f", value)
    else -> String.format(Locale.ROOT, "%.2f", value)
}
