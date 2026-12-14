package net.sbo.mod.guis.events

import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.classNames
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.span
import net.sbo.weaveui.core.event.MouseEvent
import net.sbo.mod.utils.math.NumberUtil
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.hypot

/** One part of the donut: a drop, a kind of coins or the CoA profit, with its worth in coins. [amount] is shown next to the label. */
internal data class Slice(val label: String, val coins: Long, val amount: String? = null)

/** [slices] best first, [total] is the profit shown in the middle. */
internal data class PortfolioProps(val slices: List<Slice>, val total: Long)

/** The Minecraft text colors by § code, the same colors the Diana loot overlay draws its lines in. */
private val MC_COLORS = mapOf(
    '0' to 0x000000, '1' to 0x0000AA, '2' to 0x00AA00, '3' to 0x00AAAA, '4' to 0xAA0000, '5' to 0xAA00AA, '6' to 0xFFAA00, '7' to 0xAAAAAA,
    '8' to 0x555555, '9' to 0x5555FF, 'a' to 0x55FF55, 'b' to 0x55FFFF, 'c' to 0xFF5555, 'd' to 0xFF55FF, 'e' to 0xFFFF55, 'f' to 0xFFFFFF,
)

/** How the n-th slice of the same color is shaded: below 1 darker, above 1 mixed with white by the part above 1. */
private val SHADES = listOf(1.0, 0.72, 1.35, 0.52, 1.6, 0.85, 1.2)

/** The inset of the donut hole in the CSS as a part of the donut size (18px of 120px). */
private const val HOLE = 0.15

private fun hex(rgb: Int) = String.format(Locale.ROOT, "#%06x", rgb and 0xFFFFFF)

private fun shade(rgb: Int, f: Double): Int {
    fun ch(shift: Int): Int {
        val c = rgb.shr(shift) and 0xFF
        val v = if (f <= 1.0) c * f else c + (255 - c) * (f - 1.0)
        return v.toInt().coerceIn(0, 255)
    }
    return ch(16).shl(16) or ch(8).shl(8) or ch(0)
}

/** A color per slice from the § color of its label. Slices with the same color get another shade each. */
private fun colors(slices: List<Slice>): List<String> {
    val seen = HashMap<Int, Int>()
    return slices.map { s ->
        val code = s.label.indexOf('§').takeIf { it >= 0 && it + 1 < s.label.length }?.let { s.label[it + 1].lowercaseChar() }
        val base = MC_COLORS[code] ?: 0xAAAAAA
        val n = seen.merge(base, 1, Int::plus)!! - 1
        hex(shade(base, SHADES[n % SHADES.size]))
    }
}

private fun pct(value: Double) = String.format(Locale.ROOT, "%.2f%%", value)

/** The slice under the mouse on the ring, by the angle from the top going clockwise. Null in the hole or outside. */
private fun sliceAt(e: MouseEvent, slices: List<Slice>, sum: Double): Int? {
    if (sum <= 0.0) return null
    val box = e.currentTarget.getBoundingClientRect()
    val r = box.width / 2.0
    val dx = e.offsetX - r
    val dy = e.offsetY - box.height / 2.0
    val dist = hypot(dx, dy)
    if (dist > r || dist < r * (1 - 2 * HOLE)) return null
    val turn = (Math.toDegrees(atan2(dx, -dy)) + 360.0) % 360.0 / 360.0 * sum
    var start = 0.0
    slices.forEachIndexed { n, s ->
        start += s.coins
        if (turn < start) return n
    }
    return slices.lastIndex
}

/**
 * Where the profit of an event came from, like a portfolio: a donut with one slice per drop, coins and CoA, and a legend.
 * Hovering a slice or a legend line shows it in the middle of the donut and dims the other slices. A click keeps it shown.
 */
internal val EventsPortfolio = component<PortfolioProps>("EventsPortfolio") { (slices, total) ->
    var hovered by useState<Int?>(null)
    var pinned by useState<Int?>(null)
    val shown = hovered ?: pinned
    val sum = slices.sumOf { it.coins }.toDouble()
    val colors = useMemo(slices) { colors(slices) }
    val gradient = if (sum <= 0.0) "var(--tint)" else buildString {
        append("conic-gradient(")
        var start = 0.0
        slices.forEachIndexed { n, s ->
            val end = start + s.coins / sum * 100.0
            val c = colors[n] + if (shown != null && shown != n) "40" else ""
            if (n > 0) append(", ")
            append("$c ${pct(start)} ${pct(end)}")
            start = end
        }
        append(")")
    }
    fun pin(n: Int?) { pinned = if (n == null || pinned == n) null else n }

    div(className = "ev-table ev-portfolio") {
        div(className = "ev-table-title") { +"Where the profit came from" }
        div(className = "ev-portfolio-body") {
            div(
                className = "ev-donut",
                style = "background: $gradient",
                onMouseMove = { e -> hovered = sliceAt(e, slices, sum) },
                onMouseLeave = { hovered = null },
                onClick = { e -> pin(sliceAt(e, slices, sum)) },
            ) {
                div(className = "ev-donut-hole") {
                    val s = shown?.let { slices.getOrNull(it) }
                    if (s == null) {
                        span(className = "ev-donut-label") { +"Total Profit" }
                        span(className = "ev-donut-value") { +NumberUtil.formatNumber(total) }
                    } else {
                        span(className = "ev-donut-label") { +s.label }
                        span(className = "ev-donut-value") { +NumberUtil.formatNumber(s.coins) }
                        span(className = "ev-donut-label") { +pct(s.coins / sum * 100.0) }
                    }
                }
            }
            div(className = "ev-legend") {
                if (slices.isEmpty()) div(className = "ev-legend-row zero") { +"Nothing yet" }
                val half = (slices.size + 1) / 2
                listOf(0 until half, half until slices.size).forEach { range ->
                    div(className = "ev-legend-col") {
                        range.forEach { n -> legendRow(slices[n], colors[n], sum, n == shown, { hovered = it }, { pin(n) }, n) }
                    }
                }
            }
        }
    }
}

private fun NodeBuilder.legendRow(s: Slice, color: String, sum: Double, active: Boolean, hover: (Int?) -> Unit, click: () -> Unit, n: Int) {
    div(
        className = classNames("ev-legend-row", "active" to active),
        onMouseEnter = { hover(n) },
        onMouseLeave = { hover(null) },
        onClick = { click() },
    ) {
        span(className = "ev-legend-swatch", style = "background-color: $color")
        span(className = "ev-row-label") { +(s.label + s.amount?.let { " §7$it" }.orEmpty()) }
        span(className = "ev-row-percent") { +pct(s.coins / sum * 100.0) }
        span(className = "ev-row-coins") { +NumberUtil.formatNumber(s.coins) }
    }
}
