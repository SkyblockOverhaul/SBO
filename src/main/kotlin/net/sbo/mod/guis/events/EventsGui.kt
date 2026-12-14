package net.sbo.mod.guis.events

import net.sbo.mod.guis.look.SboLook
import net.sbo.mod.guis.look.UiScale
import net.sbo.mod.guis.look.useSboScale
import net.sbo.mod.guis.look.useSboTheme
import net.sbo.weaveui.core.controls.ToastAction
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.classNames
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.header
import net.sbo.weaveui.core.dsl.modal
import net.sbo.weaveui.core.dsl.scroll
import net.sbo.weaveui.core.dsl.segmented
import net.sbo.weaveui.core.dsl.select
import net.sbo.weaveui.core.dsl.span
import net.sbo.weaveui.core.dsl.useClipboard
import net.sbo.weaveui.core.dsl.useEscapeBack
import net.sbo.weaveui.core.dsl.useToast
import net.sbo.weaveui.fabric.WeaveUI
import net.sbo.mod.SBO.mc
import net.sbo.mod.overlays.DianaLoot
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.configs.diana.DianaTracker
import net.sbo.mod.utils.data.configs.diana.DianaTrackerMayorData
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.math.NumberUtil
import net.sbo.mod.utils.time.TimeUtil
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.guis.look.closeButton
import net.sbo.mod.guis.ScreenBack

/** All Diana events: the running one, the past ones and the total, each with details. */
@SboModule
object EventsGui {
    private val STYLES = listOf("sbo:ui/events/events.css", SboLook.STYLE)
    private val SORTS = linkedMapOf("year" to "Year", "profit" to "Profit", "profitPerHour" to "Profit/h", "chimeras" to "Chimeras")
    private const val TOTAL = "total"
    private const val CURRENT = "current"

    /** Opens the window. Must run on the client thread. */
    fun open() {
        ScreenBack.open { WeaveUI.open(App, STYLES, title = "SBO Events") }
    }

    fun init() {
        Register.command("sboevents", "sboapastdianaevents", "sbopevents", "sbopastevents", "sbopde") { mc.schedule { open() } }
    }

    /** An event in the list, with the numbers the list sorts and marks by. */
    private class Entry(val key: String, val year: Int, val data: DianaTracker, val current: Boolean) {
        /** Profit split like [PARTS]: chimeras, sticks & relics, other drops, coins, CoA. */
        val parts: List<Long> = DianaLoot.profitByItem(data).let { byItem ->
            val chimeras = byItem["CHIMERA"] ?: 0L
            val sticksRelics = (byItem["DAEDALUS_STICK"] ?: 0L) + (byItem["MINOS_RELIC"] ?: 0L)
            // Shurikens come off the other drops, a bar part can't be negative
            val otherDrops = (byItem.values.sum() - chimeras - sticksRelics).coerceAtLeast(0L)
            listOf(chimeras, sticksRelics, otherDrops, data.items.COINS, DianaLoot.coaProfit(data))
        }
        val profit = parts.sum()
        val profitPerHour = perHour(profit.toDouble(), data.items.TIME)
        val chimeras = data.items.CHIMERA + data.items.CHIMERA_LS
        val chimeraRate = (data.mobs.MINOS_INQUISITOR + data.mobs.MINOS_INQUISITOR_LS).takeIf { it > 0 }?.let { chimeras * 100.0 / it }
    }

    private val App = component("Events") {
        val data = DataManager.pastDianaEventsData
        var past by useState(data.events)
        var shown by useState<String?>(null)
        useEscapeBack(shown != null) { shown = null }
        var deleting by useState<DianaTrackerMayorData?>(null)
        var sort by useState(DataManager.sboData.eventsSort.takeIf { it in SORTS } ?: "year")
        var tab by useState("overview")
        var uiScale by useState(UiScale.own(DataManager.sboData.eventsUiScale))
        useSboScale(uiScale)
        useSboTheme("events")
        // The running event keeps counting while the window is open
        var tick by useState(0)
        useInterval(1000) { tick++ }
        val toast = useToast()
        val clipboard = useClipboard()

        val pastEntries = useMemo(past) { past.map { Entry(it.year.toString(), it.year, it, current = false) } }
        val mayor = DataManager.dianaTrackerMayorData
        val current = if (hasData(mayor) && past.none { it.year == mayor.year }) Entry(CURRENT, mayor.year, mayor, current = true) else null
        val sorted = when (sort) {
            "profit" -> pastEntries.sortedByDescending { it.profit }
            "profitPerHour" -> pastEntries.sortedByDescending { it.profitPerHour ?: -1.0 }
            "chimeras" -> pastEntries.sortedByDescending { it.chimeras }
            else -> pastEntries.sortedByDescending { it.year }
        }
        val order = listOfNotNull(current) + sorted
        val averages = useMemo(past) { eventAverages(past) }

        // Best values among the past events, only worth a badge with more than one event
        fun best(of: (Entry) -> Double?): Entry? =
            pastEntries.takeIf { it.size > 1 }?.maxByOrNull { of(it) ?: -1.0 }?.takeIf { of(it) ?: 0.0 > 0.0 }
        val bestProfit = best { it.profit.toDouble() }
        val bestPerHour = best { it.profitPerHour }
        val bestChimeras = best { it.chimeras.toDouble() }
        fun badges(e: Entry) = listOfNotNull(
            "Most profit".takeIf { e === bestProfit },
            "Best profit/h".takeIf { e === bestPerHour },
            "Most chimeras".takeIf { e === bestChimeras },
        )

        fun delete(event: DianaTrackerMayorData) {
            val before = data.events
            data.events = before.filterNot { it === event }
            DataManager.save(DataManager::pastDianaEventsData)
            past = data.events
            toast.info("The event of year ${event.year} was deleted.", title = "Events", durationMs = 8000, action = ToastAction("Undo") {
                if (data.events.none { it === event }) {
                    // Back at its old place, events after it may have been deleted meanwhile
                    data.events = before.filter { it === event || it in data.events }
                    DataManager.save(DataManager::pastDianaEventsData)
                    past = data.events
                }
            })
        }

        val detail: Entry? = when (shown) {
            null -> null
            TOTAL -> Entry(TOTAL, 0, DataManager.dianaTrackerTotalData, current = false)
            else -> order.firstOrNull { it.key == shown }
        }
        val index = detail?.let { d -> order.indexOfFirst { it.key == d.key } } ?: -1

        div(className = "ev-window") {
            header(className = "ev-header") {
                if (detail != null) button(className = "ev-back", title = "Back to the events", onClick = { shown = null }) { +"‹ Back" }
                span(className = "ev-title") {
                    +when {
                        detail == null -> "Events"
                        detail.key == TOTAL -> "Total Overview"
                        detail.current -> "Current Event · Year ${detail.year}"
                        else -> "Year ${detail.year}"
                    }
                }
                if (detail == null) span(className = "ev-count") { +"${past.size} past ${if (past.size == 1) "event" else "events"}" }
                if (index >= 0) {
                    button(className = "ev-nav", title = "Previous in the list", disabled = index == 0, onClick = { shown = order[index - 1].key }) { +"‹" }
                    button(className = "ev-nav", title = "Next in the list", disabled = index == order.lastIndex, onClick = { shown = order[index + 1].key }) { +"›" }
                }
                div(className = "ev-spacer")
                if (detail != null) button(className = "ev-copy", title = "Copies a short summary, e.g. to post it on Discord", onClick = {
                    clipboard.set(summaryText(detail))
                    toast.success("Summary copied.", title = "Events")
                }) { +"Copy" }
                select(value = UiScale.id(uiScale), onChange = { e ->
                    uiScale = UiScale.parse(e.value)
                    DataManager.sboData.eventsUiScale = uiScale
                    DataManager.save(DataManager::sboData)
                }, className = "ev-scale-select") {
                    UiScale.OWN_CHOICES.forEach { scale -> option(UiScale.id(scale), "Size: ${UiScale.label(scale)}") }
                }
                closeButton("ev-close") { WeaveUI.close() }
            }

            if (detail != null) {
                div(className = "ev-toolbar") {
                    segmented(value = tab, onChange = { tab = it }) {
                        TABS.forEach { (id, label) -> option(id, label) }
                    }
                }
            }
            if (detail == null) {
                div(className = "ev-toolbar") {
                    span(className = "ev-toolbar-label") { +"Sort" }
                    segmented(value = sort, onChange = {
                        sort = it
                        DataManager.sboData.eventsSort = it
                        DataManager.save(DataManager::sboData)
                    }) {
                        SORTS.forEach { (id, label) -> option(id, label) }
                    }
                }
            }

            scroll(className = "ev-body weaveui-autohide", key = "page:$shown:$tab") {
                if (detail != null) {
                    eventDetails(detail.data, detail.key == TOTAL, detail.profit, tab, averages.takeIf { detail.key != TOTAL && past.size > 1 }) { summary(detail) }
                    return@scroll
                }
                EventsChart(ChartProps(
                    points = (pastEntries + listOfNotNull(current)).sortedBy { it.year }.map {
                        ChartPoint(it.year, it.profit, it.profitPerHour?.toLong(), it.chimeras, it.current, it.parts, it.chimeraRate)
                    },
                    metric = sort,
                    onSelect = { year -> shown = order.firstOrNull { it.year == year }?.key },
                ))
                div(className = "ev-card ev-total", key = TOTAL) {
                    div(className = "ev-card-head") {
                        span(className = "ev-year") { +"All events" }
                        div(className = "ev-spacer")
                        button(className = "primary", onClick = { shown = TOTAL }) { +"Total Overview" }
                    }
                    summary(Entry(TOTAL, 0, DataManager.dianaTrackerTotalData, current = false))
                }
                if (order.isEmpty()) div(className = "ev-empty") { +"No events recorded yet." }
                order.forEach { e ->
                    div(className = classNames("ev-card", "ev-current" to e.current), key = e.key) {
                        div(className = "ev-card-head") {
                            span(className = "ev-year") { +"Year ${e.year}" }
                            if (e.current) span(className = "ev-badge live", title = "Still running, the numbers update live") { +"Current" }
                            badges(e).forEach { span(className = "ev-badge") { +it } }
                            div(className = "ev-spacer")
                            div(className = "ev-buttons") {
                                button(onClick = { shown = e.key }) { +"Details" }
                                if (!e.current) button(className = "ev-danger", onClick = { deleting = e.data as DianaTrackerMayorData }) { +"Delete" }
                            }
                        }
                        summary(e)
                    }
                }
            }
        }

        modal(open = deleting != null, onClose = { deleting = null }, className = "ev-modal") {
            div(className = "ev-modal-title") { +"Delete the event of year ${deleting?.year}?" }
            div(className = "ev-modal-text") { +"You can undo it for a few seconds, the total stays." }
            div(className = "ev-buttons ev-modal-buttons") {
                button(onClick = { deleting = null }) { +"Cancel" }
                button(className = "ev-danger-filled", onClick = {
                    deleting?.let(::delete)
                    deleting = null
                }) { +"Delete" }
            }
        }
    }

    private fun hasData(data: DianaTracker) = data.items.TIME > 0 || data.items.TOTAL_BURROWS > 0 || data.mobs.TOTAL_MOBS > 0

    private fun NodeBuilder.summary(e: Entry) {
        val i = e.data.items
        div(className = "ev-summary") {
            stat("§ePlaytime", TimeUtil.formatTime(i.TIME))
            stat("§6Total Profit", NumberUtil.formatNumber(e.profit))
            stat("§6Profit/h", formatPerHour(e.profitPerHour))
            stat("§dChimeras", NumberUtil.formatNumber(e.chimeras, true))
            stat("§cWools", NumberUtil.formatNumber(i.SHIMMERING_WOOL + i.SHIMMERING_WOOL_LS, true))
            stat("§7Burrows/h", formatPerHour(perHour(i.TOTAL_BURROWS.toDouble(), i.TIME)))
            stat("§7Mobs/h", formatPerHour(perHour(e.data.mobs.TOTAL_MOBS.toDouble(), i.TIME)))
        }
    }

    private fun NodeBuilder.stat(label: String, value: String) {
        div(className = "ev-stat") {
            div(className = "ev-stat-label") { +label }
            div(className = "ev-stat-value") { +value }
        }
    }

    /** A few lines to paste somewhere, without § codes. */
    private fun summaryText(e: Entry): String {
        val i = e.data.items
        val m = e.data.mobs
        val title = when {
            e.key == TOTAL -> "All Diana events (${DataManager.pastDianaEventsData.events.size})"
            e.current -> "Diana event, year ${e.year} (running)"
            else -> "Diana event, year ${e.year}"
        }
        return listOf(
            title,
            "Playtime: ${TimeUtil.formatTime(i.TIME)} | Profit: ${NumberUtil.formatNumber(e.profit)} (${formatPerHour(e.profitPerHour)})",
            "Chimeras: ${i.CHIMERA} + ${i.CHIMERA_LS} LS | Inquisitors: ${m.MINOS_INQUISITOR} + ${m.MINOS_INQUISITOR_LS} LS",
            "Sticks: ${i.DAEDALUS_STICK} | Relics: ${i.MINOS_RELIC} | Wools: ${i.SHIMMERING_WOOL + i.SHIMMERING_WOOL_LS} | Cores: ${i.MANTI_CORE + i.MANTI_CORE_LS}",
            "Burrows: ${NumberUtil.formatNumber(i.TOTAL_BURROWS)} | Mobs: ${NumberUtil.formatNumber(m.TOTAL_MOBS)}",
            "Per hour: ${formatRate(perHour(i.TOTAL_BURROWS.toDouble(), i.TIME))} burrows | ${formatRate(perHour(m.TOTAL_MOBS.toDouble(), i.TIME))} mobs | " +
                "${formatRate(perHour((m.MINOS_INQUISITOR + m.MINOS_INQUISITOR_LS).toDouble(), i.TIME))} inquisitors | ${formatRate(perHour(e.chimeras.toDouble(), i.TIME))} chimeras",
        ).joinToString("\n")
    }

}
