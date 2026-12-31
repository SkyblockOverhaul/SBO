package net.sbo.mod.guis.events

import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.classNames
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.span
import net.sbo.mod.utils.data.configs.diana.DianaTracker
import java.util.Locale
import kotlin.math.abs

/** The tabs of the details by id. */
internal enum class EventTab(val id: String, val label: String, val columns: List<List<String>>) {
    OVERVIEW("overview", "Overview", listOf(listOf("profit"), listOf("burrows", "coa"))),
    DROPS("drops", "Drops", listOf(listOf("rareDrops", "shards"), listOf("otherDrops", "coins"))),
    MOBS("mobs", "Mobs", listOf(listOf("rareMobs", "mobs"))),
    RATES("rates", "Rates", listOf(listOf("perHour"), listOf("timePerDrop")));

    companion object {
        fun fromId(id: String) = entries.firstOrNull { it.id == id } ?: OVERVIEW
    }
}

/**
 * The details of one event or the total, the tables of [tab] in their columns. [summary] draws the tiles on top of the overview.
 * [averages] are the averages of the past events by table id, null to show no comparison.
 */
internal fun NodeBuilder.eventDetails(
    data: DianaTracker,
    total: Boolean,
    profit: Long,
    tab: EventTab,
    averages: Map<String, List<Double>>?,
    summary: NodeBuilder.() -> Unit,
) {
    val tables = eventStats(data, total)
    val compare = if (averages != null) " ▲ / ▼ against the average of your past events (hover for it)." else ""
    if (tab == EventTab.OVERVIEW) {
        div(className = "ev-details-summary") { summary() }
        EventsPortfolio(PortfolioProps(profitSlices(data, tables), profit))
    }
    div(className = "ev-hint") {
        +when (tab) {
            EventTab.DROPS -> "Coins are the worth of the drops at today's prices. Empty LS lines are hidden.$compare"
            EventTab.MOBS -> "Every is the playtime per mob. Empty LS lines are hidden.$compare"
            EventTab.RATES, EventTab.OVERVIEW -> "/h is per hour of playtime.$compare"
        }
    }
    div(className = "ev-details ev-tab-${tab.id}") {
        tab.columns.forEach { ids ->
            div(className = "ev-column") {
                ids.forEach { id -> tables[id]?.let { statTable(it, averages?.get(id)) } }
            }
        }
    }
}

private fun NodeBuilder.statTable(table: StatTable, averages: List<Double>?) {
    val cls = when (table.columns) {
        StatColumns.ITEMS -> "ev-cols-items"
        StatColumns.COUNT -> "ev-cols-count"
        StatColumns.MOBS -> "ev-cols-items ev-cols-mobs"
        StatColumns.VALUE -> "ev-cols-value"
    }
    div(className = classNames("ev-table", cls)) {
        div(className = "ev-table-title") { +table.title }
        if (table.columns != StatColumns.VALUE) div(className = "ev-row ev-row-head") {
            span(className = "ev-row-label")
            span(className = "ev-row-value") { +"Amount" }
            if (table.columns != StatColumns.COUNT) span(className = "ev-row-percent") { +"Rate" }
            span(className = "ev-row-hour") { +"Per h" }
            span(className = "ev-row-coins") { +if (table.columns == StatColumns.MOBS) "Every" else "Coins" }
            span(className = "ev-trend")
        }
        table.stats.forEachIndexed { n, s ->
            if (s.optional && s.number == 0.0) return@forEachIndexed
            statRow(table.columns, s, averages?.getOrNull(n))
        }
        if (table.stats.isEmpty()) div(className = "ev-row zero") { span(className = "ev-row-label") { +"Nothing yet" } }
    }
}

private fun NodeBuilder.statRow(columns: StatColumns, s: Stat, avg: Double?) {
    div(className = classNames("ev-row", "zero" to (s.number == 0.0 || s.number.isNaN()))) {
        span(className = "ev-row-label") { +s.label }
        span(className = "ev-row-value") { +s.value }
        if (columns != StatColumns.VALUE) {
            if (columns != StatColumns.COUNT) span(className = "ev-row-percent") { +s.rate.orEmpty() }
            span(className = "ev-row-hour") { +s.perHour.orEmpty() }
            span(className = classNames("ev-row-coins", "loss" to (s.extraNumber < 0))) { +s.extra.orEmpty() }
        }
        val diff = if (avg == null) 0.0 else s.compared - avg
        when {
            avg == null || avg.isNaN() || s.compared.isNaN() || avg == 0.0 && s.compared == 0.0 || abs(diff) <= abs(avg) * 0.01 -> span(className = "ev-trend")
            else -> span(
                className = classNames("ev-trend", if (diff > 0 != s.lowerBetter) "up" else "down"),
                title = "Average: " + averageText(s, avg),
            ) { +if (diff > 0) "▲" else "▼" }
        }
    }
}

/** The average of a line in the same form as its value. */
private fun averageText(s: Stat, avg: Double): String = when {
    s.rateNumber != null -> String.format(Locale.ROOT, "%.2f%%", avg)
    s.time -> formatDuration(avg.toLong())
    s.value.endsWith("/h") -> formatRate(avg)
    else -> formatRatio(avg)
}
