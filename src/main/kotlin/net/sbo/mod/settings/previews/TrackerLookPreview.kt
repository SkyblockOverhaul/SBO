package net.sbo.mod.settings.previews

import net.sbo.mod.diana.CommonMob
import net.sbo.mod.diana.RareMob
import net.minecraft.ChatFormatting
import net.minecraft.ChatFormatting.AQUA
import net.minecraft.ChatFormatting.DARK_PURPLE
import net.minecraft.ChatFormatting.GOLD
import net.minecraft.ChatFormatting.GREEN
import net.minecraft.ChatFormatting.LIGHT_PURPLE
import net.minecraft.ChatFormatting.RED
import net.sbo.mod.overlays.DianaOverlay
import net.sbo.mod.overlays.DianaOverlay.CompactLine
import net.sbo.mod.overlays.DianaOverlay.Entry
import net.sbo.mod.overlays.DianaOverlay.Row
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.settings.categories.Trackers.CompactTracker
import net.sbo.mod.settings.categories.Trackers.TrackerLook
import net.sbo.weaveui.core.dom.ComponentType
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.span

/**
 * One tracker with example numbers: the [rows] and [totals] of the new look and the lines of the compact look.
 * Rows and entries with the value 0 have nothing tracked yet, Hide Unobtained Items takes them out. [ls] is the
 * lootshare count of a row by its id and [compactLs] of an entry by its name. Hide LS Stats takes them out. The
 * compact look adds them after [lsJoin]. [lsLoot] are the lootshare drops of a loot row by its id, as their amount and
 * price. They get a line of their own, or Combine LS Loot puts them into the row.
 */
private class Sample(
    val tab: String,
    val title: String,
    val accent: String,
    val look: TrackerLook,
    val compact: CompactTracker,
    val rows: List<Row>,
    val totals: List<Row>,
    val compactHead: CompactLine?,
    val compactEntries: List<Entry>,
    val compactTail: List<CompactLine>,
    val compactTitle: String? = null,
    val ls: Map<String, String> = emptyMap(),
    val compactLs: Map<String, String> = emptyMap(),
    val lsJoin: String = "+",
    val lsLoot: Map<String, Pair<String, String>> = emptyMap(),
)

private fun row(id: String, name: String, color: ChatFormatting?, value: String, extra: String? = null, price: String? = null) =
    Row(id, name, color, value, extra, price)

private val MOBS = Sample(
    tab = "Mobs", title = "Diana Mobs", accent = "mobs", look = TrackerLook.MOBS, compact = CompactTracker.MOBS,
    rows = listOf(
        row("KING", RareMob.KING.trackerLabel, RED, "12", "2.1%"),
        row("MANTI", RareMob.MANTICORE.trackerLabel, RED, "9", "1.6%"),
        row("INQ", RareMob.INQ.trackerLabel, LIGHT_PURPLE, "41", "7.2%"),
        row("SPHINX", RareMob.SPHINX.trackerLabel, LIGHT_PURPLE, "18", "3.2%"),
        row("CHAMP", CommonMob.MINOS_CHAMPION.trackerLabel, DARK_PURPLE, "37", "6.5%"),
        row("MINO", CommonMob.MINOTAUR.trackerLabel, GOLD, "0", "0.0%"),
    ),
    totals = listOf(row("TOTAL", "Total Mobs", null, "568", "142.0/h")),
    compactHead = CompactLine("Mobs", listOf(Entry(null, null, "568"), Entry(null, null, "142.0/h"))),
    compactEntries = listOf(
        Entry(RareMob.KING.shortLabel, RED, "12"), Entry(RareMob.MANTICORE.shortLabel, RED, "9"), Entry(RareMob.INQ.shortLabel, LIGHT_PURPLE, "41"),
        Entry(RareMob.SPHINX.shortLabel, LIGHT_PURPLE, "18"), Entry(CommonMob.MINOS_CHAMPION.shortLabel, DARK_PURPLE, "37"), Entry(CommonMob.MINOTAUR.shortLabel, GOLD, "0"),
        Entry("Other", GREEN, "451"),
    ),
    compactTail = emptyList(),
    ls = mapOf("KING" to "3", "MANTI" to "2", "INQ" to "12", "SPHINX" to "5"),
    compactLs = mapOf(RareMob.KING.shortLabel to "3", RareMob.MANTICORE.shortLabel to "2", RareMob.INQ.shortLabel to "12", RareMob.SPHINX.shortLabel to "5"),
)

private val LOOT = Sample(
    tab = "Loot", title = "Diana Loot", accent = "loot", look = TrackerLook.LOOT, compact = CompactTracker.LOOT,
    rows = listOf(
        row("CHIM", "Chimera", LIGHT_PURPLE, "2", price = "98.4M"),
        row("CORE", "Manti-core", GOLD, "1", price = "12.1M"),
        row("STICK", "Daedalus Stick", GOLD, "3", price = "27.0M"),
        row("WOOL", "Shimmering Wool", GOLD, "0", price = "0"),
        row("FEATHER", "Griffin Feather", GOLD, "58", price = "1.2M"),
    ),
    totals = listOf(
        row("BURROWS", "Burrows", null, "1,204", "301/h"),
        Row(null, "Profit", null, "164.2M", "41.0M/h", valueClass = "profit"),
    ),
    compactHead = CompactLine("Loot", listOf(Entry(null, null, "Event"), Entry(null, null, "4h 0m"))),
    compactEntries = listOf(
        Entry("Chim", LIGHT_PURPLE, "2"), Entry("Core", GOLD, "1"), Entry("Stick", GOLD, "3"),
        Entry("Wool", GOLD, "0"), Entry("Feather", GOLD, "58"),
    ),
    compactTail = listOf(
        CompactLine(null, listOf(Entry("Profit", GOLD, "164.2M"), Entry(null, null, "41.0M/h"))),
        CompactLine(null, listOf(Entry("Burrows", null, "1,204"), Entry(null, null, "301/h"))),
    ),
    lsLoot = mapOf("CHIM" to ("1" to "49.2M"), "CORE" to ("2" to "24.2M")),
)

private val STATS = Sample(
    tab = "Stats", title = "Diana Stats", accent = "stats", look = TrackerLook.STATS, compact = CompactTracker.STATS,
    rows = listOf(
        row("KING", "Mobs since King", RED, "44"),
        row("WOOL", "Kings since Wool", RED, "22"),
        row("INQ", "Mobs since Inq", LIGHT_PURPLE, "37"),
        row("CHIM", "Inqs since Chimera", LIGHT_PURPLE, "14"),
        row("STICK", "Minotaurs since Stick", GOLD, "65"),
    ),
    totals = emptyList(),
    compactHead = null,
    compactEntries = listOf(
        Entry("King", RED, "44"), Entry("Wool", RED, "22"), Entry("Inq", LIGHT_PURPLE, "37"),
        Entry("Chim", LIGHT_PURPLE, "14"), Entry("Stick", GOLD, "65"),
    ),
    compactTail = emptyList(),
    compactTitle = "Since",
    ls = mapOf("WOOL" to "9", "CHIM" to "6"),
    compactLs = mapOf("Wool" to "9", "Chim" to "6"),
    lsJoin = "/",
)

private val SAMPLES = listOf(LOOT, MOBS, STATS)

/** The look settings of one tracker, compared every refresh. */
private data class TrackerStyle(
    val legacy: Boolean,
    val compact: Boolean,
    val classes: String,
    val boxStyle: String?,
    val hideLs: Boolean,
    val hideZero: Boolean,
    val combineLs: Boolean,
)

private fun lookOf(sample: Sample): TrackerStyle = TrackerStyle(
    legacy = Trackers.isLegacy(sample.look),
    compact = Trackers.isCompact(sample.compact),
    classes = Trackers.lookClasses(sample.look),
    boxStyle = Trackers.boxStyle(sample.look),
    hideLs = Trackers.hideLsStats,
    hideZero = Trackers.hideUnobtainedItems,
    combineLs = Trackers.combineLootLines,
)

/**
 * The loot, mobs or stats tracker with example numbers in the look picked in Tracker Look: new or legacy look,
 * compact, font, background, opacity and outline. The tabs pick the tracker, every tracker has its own look. It opens
 * on the tracker of the setting.
 */
internal val TrackerLookPreview: ComponentType<TrackerLook> = component<TrackerLook>("TrackerLookPreview") { start ->
    var clicked by useState<Pair<TrackerLook, Sample>?>(null)
    val picked = clicked?.takeIf { it.first == start }?.second ?: SAMPLES.firstOrNull { it.look == start } ?: LOOT
    val look = useLive { lookOf(picked) }
    div(className = "sp-tabs") {
        SAMPLES.forEach { sample ->
            button(className = if (sample === picked) "sp-tab on" else "sp-tab", onClick = { clicked = start to sample }) { +sample.tab }
        }
    }
    stage("sp-trackers") {
        div(className = "sp-tracker-spot") {
            when {
                look.legacy -> legacy(picked, look)
                look.compact -> compactBox(picked, look)
                else -> modernBox(picked, look)
            }
        }
    }
}

private fun Sample.shownRows(look: TrackerStyle): List<Row> = rows.filter { !look.hideZero || it.value != "0" }.flatMap { row ->
    val loot = lsLoot[row.id]
    when {
        loot != null && look.combineLs -> listOf(row.copy(extra = "LS ${loot.first}"))
        loot != null -> listOf(row, row.copy(id = "${row.id}_LS", name = "${row.name} LS", value = loot.first, price = loot.second))
        else -> {
            val ls = ls[row.id]?.takeUnless { look.hideLs }
            listOf(if (ls == null) row else row.copy(extra = listOfNotNull(row.extra, "LS $ls").joinToString("  ")))
        }
    }
}

private fun Sample.shownEntries(look: TrackerStyle): List<Entry> = compactEntries.filter { entry ->
    !look.hideZero || entry.value != "0"
}.map { entry ->
    val ls = compactLs[entry.name]?.takeUnless { look.hideLs } ?: return@map entry
    entry.copy(value = entry.value + lsJoin + ls)
}

private fun Sample.compactLines(look: TrackerStyle): List<CompactLine> {
    val packed = shownEntries(look).chunked(3).map { CompactLine(null, it) }
    val titled = if (compactTitle != null && packed.isNotEmpty()) listOf(packed.first().copy(title = compactTitle)) + packed.drop(1) else packed
    return listOfNotNull(compactHead) + titled + compactTail
}

private fun NodeBuilder.box(sample: Sample, look: TrackerStyle, compact: Boolean, children: NodeBuilder.() -> Unit) {
    val classes = "tracker ${sample.accent}" + (if (compact) " compact" else "") + look.classes
    div(className = classes, style = look.boxStyle) { children() }
}

private fun NodeBuilder.modernBox(sample: Sample, look: TrackerStyle) {
    box(sample, look, compact = false) {
        div(className = "tracker-head") {
            span(className = "tracker-title") { +sample.title }
            if (sample !== STATS) span(className = "tracker-badge") { +"Event" }
        }
        sample.shownRows(look).forEach { trackerRow(it) }
        if (sample.totals.isNotEmpty()) {
            div(className = "tracker-sep")
            sample.totals.forEach { trackerRow(it) }
        }
    }
}

private fun NodeBuilder.trackerRow(row: Row) {
    div(className = "tracker-row") {
        span(className = row.color?.let { "tracker-name ${DianaOverlay.colorClass(it)}" } ?: "tracker-name") { +row.name }
        span(className = row.valueClass?.let { "tracker-value $it" } ?: "tracker-value") { +row.value }
        if (row.extra != null) span(className = "tracker-extra") { +row.extra }
        if (row.price != null) span(className = "tracker-price") { +row.price }
    }
}

private fun NodeBuilder.compactBox(sample: Sample, look: TrackerStyle) {
    box(sample, look, compact = true) {
        sample.compactLines(look).forEach { line ->
            div(className = "tracker-cline") {
                if (line.title != null) span(className = "tracker-ctitle") { +line.title }
                line.entries.forEachIndexed { i, entry ->
                    if (i > 0) span(className = "tracker-dot") { +"·" }
                    if (entry.name != null) span(className = entry.color?.let { "tracker-cname ${DianaOverlay.colorClass(it)}" } ?: "tracker-cname") { +entry.name }
                    span(className = "tracker-value") { +entry.value }
                }
            }
        }
    }
}

/** Minecraft text lines like the other overlays, built like DianaOverlay.generateLines. */
private fun NodeBuilder.legacy(sample: Sample, look: TrackerStyle) {
    div(className = "sp-legacy") {
        if (look.compact) {
            sample.compactLines(look).forEach { gameLine(it.text()) }
            return@div
        }
        val mode = if (sample === STATS) "" else " §7(§eEvent§7)"
        gameLine("§e§l${sample.title}$mode")
        (sample.shownRows(look) + sample.totals).forEach { row ->
            val color = row.color ?: ChatFormatting.GRAY
            val extra = listOfNotNull(row.extra, row.price).joinToString(" ")
            gameLine("§7 - $color${row.name}: $AQUA${row.value}" + if (extra.isEmpty()) "" else " §7($AQUA$extra§7)")
        }
    }
}
