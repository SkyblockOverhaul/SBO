@file:CommonCode

package net.sbo.mod.guis.events

import net.sbo.mod.utils.events.annotations.CommonCode
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** One event in the chart; [profitPerHour] and [chimeraRate] are null when there is nothing to divide by. */
internal data class ChartPoint(
    val year: Int,
    val profit: Long,
    val profitPerHour: Long?,
    val chimeras: Int,
    val current: Boolean,
    /** Profit split into [PARTS], in that order. */
    val parts: List<Long>,
    /** Chimeras per inquisitor in percent (lootshare included). */
    val chimeraRate: Double?,
)

/** Labels of the profit parts; the colors are `.ev-part-0` … in events.css. */
internal val PARTS = listOf("Chimeras", "Sticks & Relics", "Other drops", "Coins", "CoA")

internal fun ChartPoint.metricValue(metric: String): Double? = when (metric) {
    "profitPerHour" -> profitPerHour?.toDouble()
    "chimeras" -> chimeras.toDouble()
    else -> profit.toDouble()
}

/** A line of the line chart: label, CSS class for its color and the value per point. */
internal class ChartSeries(val id: String, val label: String, val colorClass: String, val values: List<Long>)

internal fun profitSeries(points: List<ChartPoint>): List<ChartSeries> = buildList {
    add(ChartSeries("total", "Total", "ev-sc-total", points.map { it.parts.sum() }))
    PARTS.forEachIndexed { n, label ->
        val values = points.map { it.parts[n] }
        if (values.any { it > 0 }) add(ChartSeries("part$n", label, "ev-sc-$n", values))
    }
}

/** 0 and about 4 round steps up to at least [max] (1, 2, 2.5 or 5 times a power of ten). */
internal fun profitAxisTicks(max: Long): List<Long> {
    if (max <= 0L) return listOf(0L, 1L)
    val raw = max / 4.0
    val power = 10.0.pow(floor(log10(raw)))
    val step = listOf(1.0, 2.0, 2.5, 5.0, 10.0).first { it * power >= raw } * power
    val steps = ceil(max / step).toInt()
    return (0..steps).map { (it * step).toLong() }
}
