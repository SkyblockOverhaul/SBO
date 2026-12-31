package net.sbo.mod.guis.events

import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.modal
import net.sbo.weaveui.core.dsl.classNames
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.segmented
import net.sbo.weaveui.core.dsl.span
import net.sbo.mod.utils.data.DataManager
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import net.sbo.mod.utils.math.NumberUtil
import net.sbo.mod.guis.look.closeButton

/** [points] oldest first; [metric] is the sort of the events list; [onSelect] opens the details of a year. */
internal data class ChartProps(
    val points: List<ChartPoint>,
    val metric: EventSort,
    val onSelect: (Int) -> Unit,
)

internal enum class ChartView(val id: String, val label: String) {
    VALUE("value", "Value"),
    SPLIT("split", "Profit split"),
    LINES("lines", "Lines"),
    LUCK("luck", "Luck");

    companion object {
        fun fromId(id: String) = entries.firstOrNull { it.id == id } ?: VALUE
    }
}

/** Bar chart of the events above the list: the sorted value, where the profit came from, or chimera luck. */
internal val EventsChart = component<ChartProps>("EventsChart") { (points, metric, onSelect) ->
    var view by useState(ChartView.fromId(DataManager.sboData.eventsChartView))
    var expanded by useState(false)

    fun NodeBuilder.chart(big: Boolean) = div(className = classNames("ev-chart", "big" to big)) {
        div(className = "ev-chart-head") {
            span(className = "ev-chart-title") {
                +when (view) {
                    ChartView.SPLIT -> "Where the profit came from"
                    ChartView.LINES -> "Profit per event, total and by source"
                    ChartView.LUCK -> "Chimera luck (chimeras per inquisitor vs. your average)"
                    ChartView.VALUE -> "${metricLabel(metric)} per event"
                }
            }
            segmented(value = view.id, onChange = {
                view = ChartView.fromId(it)
                DataManager.sboData.eventsChartView = it
                DataManager.save(DataManager::sboData)
            }, className = "ev-chart-views") {
                ChartView.entries.forEach { option(it.id, it.label) }
            }
            if (big) {
                closeButton("ev-chart-expand", title = "Close the big view") { expanded = false }
            } else {
                button(className = "ev-chart-expand", title = "Show the chart big", onClick = { expanded = true }) { +"Expand" }
            }
        }
        if (points.isEmpty()) {
            div(className = "ev-chart-empty") { +"No events yet." }
            return@div
        }
        when (view) {
            ChartView.SPLIT -> splitChart(points) { year -> expanded = false; onSelect(year) }
            ChartView.LINES -> ProfitLines(LinesProps(points, { year -> expanded = false; onSelect(year) }, big))
            ChartView.LUCK -> luckChart(points) { year -> expanded = false; onSelect(year) }
            ChartView.VALUE -> valueChart(points, metric) { year -> expanded = false; onSelect(year) }
        }
    }

    chart(big = false)
    modal(open = expanded, onClose = { expanded = false }, className = "ev-chart-modal") {
        chart(big = true)
    }
}

private fun NodeBuilder.yearLabels(points: List<ChartPoint>) {
    div(className = "ev-chart-labels") {
        points.forEach { p -> span(className = classNames("ev-chart-label", "current" to p.current), key = p.year) { +"${p.year}" } }
    }
}

private fun metricLabel(metric: EventSort) = when (metric) {
    EventSort.PROFIT_PER_HOUR -> "Profit/h"
    EventSort.CHIMERAS -> "Chimeras"
    EventSort.PROFIT, EventSort.YEAR -> "Profit"
}

private fun format(value: Double, metric: EventSort) = when (metric) {
    EventSort.CHIMERAS -> NumberUtil.formatNumber(value.toInt())
    EventSort.PROFIT_PER_HOUR -> "${NumberUtil.formatNumber(value)}/h"
    EventSort.PROFIT, EventSort.YEAR -> NumberUtil.formatNumber(value)
}

/** Height in percent of the plot, at least a sliver so a small value still shows. */
private fun height(value: Double, max: Double) = if (max <= 0.0 || value <= 0.0) 0.0 else maxOf(value / max * 100.0, 2.0)

private fun pct(value: Double) = String.format(Locale.ROOT, "%.2f%%", value)

private fun NodeBuilder.valueChart(points: List<ChartPoint>, metric: EventSort, onSelect: (Int) -> Unit) {
    val values = points.map { it.metricValue(metric) }
    val max = values.maxOf { it ?: 0.0 }
    // The average and the best of the finished events, like the badges in the list
    val finished = points.indices.filter { !points[it].current && values[it] != null }
    val avg = if (finished.isEmpty()) null else finished.sumOf { values[it]!! } / finished.size
    val best = finished.maxByOrNull { values[it]!! }?.takeIf { finished.size > 1 }
    div(className = "ev-chart-plot") {
        if (avg != null && max > 0.0) {
            div(className = "ev-chart-avg", style = "bottom: ${pct(avg / max * 100.0)}", title = "Average: ${format(avg, metric)}")
        }
        points.forEachIndexed { i, p ->
            val v = values[i]
            val tip = "Year ${p.year}${if (p.current) " (running)" else ""}: ${v?.let { format(it, metric) } ?: "no playtime"}"
            div(className = "ev-chart-col", key = p.year, title = tip, onClick = { onSelect(p.year) }) {
                div(
                    className = classNames("ev-chart-bar", "current" to p.current, "best" to (i == best)),
                    style = "height: ${pct(height(v ?: 0.0, max))}",
                )
            }
        }
    }
    yearLabels(points)
}

private fun NodeBuilder.splitChart(points: List<ChartPoint>, onSelect: (Int) -> Unit) {
    val max = points.maxOf { p -> p.parts.sum().toDouble() }
    div(className = "ev-chart-plot") {
        points.forEach { p ->
            val total = p.parts.sum()
            val tip = buildString {
                append("Year ${p.year}: ${NumberUtil.formatNumber(total)}")
                PARTS.forEachIndexed { n, label -> if (p.parts[n] > 0) append("\n$label: ${NumberUtil.formatNumber(p.parts[n])}") }
            }
            div(className = "ev-chart-col", key = p.year, title = tip, onClick = { onSelect(p.year) }) {
                div(className = classNames("ev-chart-stack", "current" to p.current), style = "height: ${pct(height(total.toDouble(), max))}") {
                    // Bottom part first: column-reverse in the CSS; only the top part gets the round corners
                    val top = p.parts.indexOfLast { it > 0 }
                    p.parts.forEachIndexed { n, part ->
                        if (part > 0) div(className = classNames("ev-chart-part", "ev-part-$n", "top" to (n == top)), style = "flex-grow: ${part.toDouble() / total}")
                    }
                }
            }
        }
    }
    yearLabels(points)
    div(className = "ev-chart-legend") {
        PARTS.forEachIndexed { n, label ->
            span(className = "ev-chart-key") {
                span(className = "ev-chart-swatch ev-part-$n")
                +label
            }
        }
    }
}

private fun NodeBuilder.luckChart(points: List<ChartPoint>, onSelect: (Int) -> Unit) {
    val rated = points.filter { !it.current && it.chimeraRate != null }
    val avg = if (rated.isEmpty()) null else rated.sumOf { it.chimeraRate!! } / rated.size
    val maxDiff = points.maxOf { p ->
        val rate = p.chimeraRate
        if (avg == null || rate == null) 0.0 else abs(rate - avg)
    }
    div(className = "ev-chart-plot ev-chart-luck") {
        div(className = "ev-chart-zero", title = avg?.let { "Your average: ${pct(it)}" })
        points.forEach { p ->
            val rate = p.chimeraRate
            val diff = if (avg == null || rate == null) 0.0 else rate - avg
            val tip = "Year ${p.year}: " + if (rate == null) "no inquisitors" else "${pct(rate)} (average ${avg?.let(::pct) ?: "–"})"
            div(className = "ev-chart-col", key = p.year, title = tip, onClick = { onSelect(p.year) }) {
                if (rate != null && maxDiff > 0.0 && diff != 0.0) {
                    // Up from the middle line for luck, down for bad luck; the largest difference fills half the plot
                    val size = pct(maxOf(abs(diff) / maxDiff * 50.0, 1.0))
                    div(
                        className = classNames("ev-chart-luck-bar", if (diff > 0) "up" else "down", "current" to p.current),
                        style = if (diff > 0) "bottom: 50%; height: $size" else "top: 50%; height: $size",
                    )
                }
            }
        }
    }
    yearLabels(points)
}

private data class LinesProps(val points: List<ChartPoint>, val onSelect: (Int) -> Unit, val big: Boolean)

private const val MAX_ZOOM = 10f

/**
 * Line chart of the profit per event: the total and every part of [PARTS], each a line through one dot per event.
 * The lines are rotated divs, so the plot's size in px is measured after layout (and again when the window resizes).
 * In the big view the wheel zooms: the plot gets wider than its box (more space between the events) and scrolls
 * sideways (Shift + wheel or the scrollbar).
 */
private val ProfitLines = component<LinesProps>("EventsProfitLines") { (points, onSelect, big) ->
    val plot = useElementRef()
    val scroller = useElementRef()
    var size by useState(0f to 0f)
    var zoom by useState(1f)
    // Where the scroll should go once the plot has its new width: the plot fraction at the mouse and the mouse offset
    val anchor = useRef<Pair<Float, Float>?>(null)
    fun measure() {
        val box = plot.current?.box ?: return
        val now = box.width to box.height
        if (now != size) size = now
        val a = anchor.current
        val s = scroller.current
        if (a != null && s != null && box.width > 0f) {
            s.scrollLeft = a.first * box.width - a.second
            anchor.current = null
        }
    }
    useEffect { measure() }
    useInterval(if (big) 50 else 250) { measure() }
    var hidden by useState(DataManager.sboData.eventsHiddenLines.toSet())

    fun zoomTo(next: Float, mouseX: Float?) {
        val z = next.coerceIn(1f, MAX_ZOOM)
        if (z == zoom) return
        val s = scroller.current
        val w = plot.current?.box?.width ?: 0f
        if (s != null && w > 0f) {
            // Keep the point under the mouse (or the middle) where it is
            val offset = mouseX ?: s.box.width / 2f
            anchor.current = (s.scrollLeft + offset) / w to offset
        }
        zoom = z
    }

    val series = profitSeries(points)
    val shown = series.filter { it.id !in hidden }
    val ticks = profitAxisTicks(shown.maxOfOrNull { s -> s.values.max() } ?: 0L)
    val top = ticks.last().toDouble()
    val (w, h) = size
    fun tickY(t: Long) = if (top <= 0.0) 100.0 else (1.0 - t / top) * 100.0

    div(className = classNames("ev-lines", "big" to big)) {
        div(className = "ev-lines-bar") {
            if (big) {
                div(className = "ev-zoom") {
                    button(className = "ev-zoom-button", title = "Zoom out", disabled = zoom <= 1f, onClick = { zoomTo(zoom / 1.25f, null) }) { +"−" }
                    span(className = "ev-zoom-value", title = "Mouse wheel zooms, Shift + wheel scrolls") { +"${(zoom * 100).toInt()}%" }
                    button(className = "ev-zoom-button", title = "Zoom in", disabled = zoom >= MAX_ZOOM, onClick = { zoomTo(zoom * 1.25f, null) }) { +"+" }
                    button(className = "ev-zoom-button", title = "Reset the zoom", disabled = zoom == 1f, onClick = { zoomTo(1f, null) }) { +"Reset" }
                }
            }
            div(className = "ev-lines-legend") {
                series.forEach { s ->
                    span(
                        className = classNames("ev-lines-key", s.colorClass, "off" to (s.id in hidden)),
                        title = if (s.id in hidden) "Show ${s.label}" else "Hide ${s.label}",
                        onClick = {
                            hidden = if (s.id in hidden) hidden - s.id else hidden + s.id
                            DataManager.sboData.eventsHiddenLines = hidden.toMutableList()
                            DataManager.save(DataManager::sboData)
                        },
                    ) {
                        span(className = "ev-lines-dot-key")
                        +s.label
                    }
                }
            }
        }
        span(className = "ev-lines-axis-title") { +"Profit" }
        div(className = "ev-lines-area") {
            // The profit axis stays put while the plot scrolls
            div(className = "ev-lines-yaxis") {
                ticks.forEach { t -> span(className = "ev-lines-tick", style = "top: ${pct(tickY(t))}", key = "tick$t") { +NumberUtil.formatNumber(t) } }
            }
            div(
                className = "ev-lines-scroll",
                ref = scroller,
                onWheel = { e ->
                    if (big && !e.shiftKey) {
                        e.preventDefault()
                        val rect = scroller.current?.getBoundingClientRect()
                        zoomTo(if (e.deltaY < 0) zoom * 1.15f else zoom / 1.15f, rect?.let { e.clientX - it.x })
                    }
                },
            ) {
                div(className = "ev-lines-inner", style = if (big) "width: ${pct(zoom * 100.0)}" else null) {
                    div(className = "ev-lines-plot", ref = plot) {
                        ticks.forEach { t -> div(className = "ev-lines-grid", style = "top: ${pct(tickY(t))}", key = "grid$t") }
                        if (w > 0f && h > 0f) {
                            fun x(i: Int) = w * (i + 0.5f) / points.size
                            fun y(v: Long) = if (top <= 0.0) h else (h * (1.0 - v / top)).toFloat()
                            shown.forEach { s ->
                                div(className = classNames("ev-lines-series", s.colorClass), key = s.id) {
                                    for (i in 0..<points.size - 1) {
                                        val x1 = x(i)
                                        val y1 = y(s.values[i])
                                        val dx = x(i + 1) - x1
                                        val dy = y(s.values[i + 1]) - y1
                                        val angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
                                        div(
                                            className = classNames("ev-lines-segment", "current" to points[i + 1].current),
                                            style = "left: ${px(x1)}; top: ${px(y1 - 1f)}; width: ${px(hypot(dx, dy))}; " +
                                                "transform: rotate(${String.format(Locale.ROOT, "%.2f", angle)}deg)",
                                        )
                                    }
                                    points.forEachIndexed { i, p ->
                                        val v = s.values[i]
                                        div(
                                            className = classNames("ev-lines-dot", "current" to p.current),
                                            style = "left: ${px(x(i) - 2.5f)}; top: ${px(y(v) - 2.5f)}",
                                            title = "Year ${p.year}${if (p.current) " (running)" else ""} · ${s.label}: ${NumberUtil.formatNumber(v)}",
                                            onClick = { onSelect(p.year) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    div(className = "ev-lines-years") {
                        points.forEach { p -> span(className = classNames("ev-chart-label", "current" to p.current), key = p.year) { +"${p.year}" } }
                    }
                }
            }
        }
    }
}

private fun px(v: Float) = String.format(Locale.ROOT, "%.2fpx", v)
