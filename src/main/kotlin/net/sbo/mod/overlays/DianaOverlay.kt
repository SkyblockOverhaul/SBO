package net.sbo.mod.overlays

import net.minecraft.ChatFormatting
import net.minecraft.client.gui.screens.Screen
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.span
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.overlay.CHAT_SCREEN_FILTER
import net.sbo.mod.utils.overlay.CRAFTING_PLAYER_INVENTORY_FILTER
import net.sbo.mod.utils.overlay.DirtyFlushableOverlay
import net.sbo.mod.utils.overlay.WeaveUIOverlay
import net.sbo.mod.utils.overlay.Overlay
import net.sbo.mod.utils.overlay.OverlayTextLine
import net.sbo.mod.utils.overlay.isCraftingScreenOpen
import net.sbo.mod.utils.overlay.mustHaveSpade
import net.sbo.mod.utils.overlay.onlyInHub
import java.util.function.BooleanSupplier

/**
 * A Diana overlay with two looks: the new one built with WeaveUI (sbo:ui/tracker/tracker.css) and, when picked in
 * "Tracker Legacy Look", Minecraft text lines from [generateLines]. Both share one name, so they share the saved
 * position; only the chosen one is shown.
 * The new look is only laid out again when its [view] changed. With "Tracker Compact Look" both show [compactLines]
 * instead, outside the inventory.
 * By default, both looks require a spade in the Hub. [extraCondition] can replace those requirements.
 * /sboguis bypasses the runtime requirements.
 */
abstract class DianaOverlay<V : Any>(
    name: String,
    private val look: Trackers.TrackerLook,
    shown: BooleanSupplier,
    x: Float = 10f,
    y: Float = 10f,
    allowedScreens: List<(screen: Screen?) -> Boolean> = SCREENS,
    extraCondition: BooleanSupplier? = null,
    exampleLines: List<OverlayTextLine> = emptyList()
) : DirtyFlushableOverlay() {
    final override val overlay = Overlay(name, x, y, allowedScreens = allowedScreens, exampleView = exampleLines)
        .setCondition { shown.asBoolean && Trackers.isLegacy(look) }

    private val modern = WeaveUIOverlay(name, x, y, allowedScreens = allowedScreens, stylesheets = listOf("sbo:ui/tracker/tracker.css"), tracker = look)
        .setCondition { shown.asBoolean && !Trackers.isLegacy(look) }

    init {
        if (extraCondition == null) {
            overlay.onlyInHub().mustHaveSpade()
            modern.onlyInHub().mustHaveSpade()
        } else {
            overlay.setExtraCondition(extraCondition)
            modern.setExtraCondition(extraCondition)
        }
    }

    private var shownView: V? = null
    private var shownCompact: List<CompactLine>? = null
    // Handled on the next flush, the look settings can also change while the config loads
    private var lookChanged = false

    protected fun initOverlays() {
        overlay.init()
        modern.init()
        modern.onElementClick(::elementClicked)
        modern.tooltip(::tooltip)
    }

    /** Runs [action] when the mouse wheel is turned over the tracker in the inventory or chat, see [Overlay.onScroll]. */
    protected fun onScroll(action: (amount: Double) -> Boolean) {
        overlay.onScroll(action)
        modern.onScroll(action)
    }

    /** Called when a look setting changes: the other look takes over at the same saved position. */
    fun onLookChanged() {
        lookChanged = true
        updateLines()
    }

    override fun isShown(): Boolean = overlay.checkCondition() || modern.checkCondition()

    override fun flush() {
        if (lookChanged) {
            lookChanged = false
            overlay.loadPosition()
            modern.loadPosition()
            shownView = null
            shownCompact = null
        }
        // The inventory keeps the full tracker, to hide lines and change the view or sort there
        val compact = if (isCraftingScreenOpen()) null else compactLines()
        if (Trackers.isLegacy(look)) {
            overlay.setLines(compact?.map { OverlayTextLine(it.text()) } ?: generateLines())
            return
        }
        // Re-rendering means a full WeaveUI layout pass, so only when something shown changed
        if (compact != null) {
            if (compact == shownCompact) return
            shownCompact = compact
            shownView = null
            modern.setContent { compactContent(compact) }
            return
        }
        val view = view()
        if (view == shownView) return
        shownView = view
        shownCompact = null
        modern.setContent { content(view) }
    }

    /** The lines of the compact look ("Tracker Compact Look"), null while it is off for this tracker. */
    protected open fun compactLines(): List<CompactLine>? = null

    private fun NodeBuilder.compactContent(lines: List<CompactLine>) {
        tracker(look.name.lowercase(), compact = true) {
            lines.forEach { line ->
                div(className = "tracker-cline") {
                    if (line.title != null) span(className = "tracker-ctitle") { +line.title }
                    line.entries.forEachIndexed { i, entry ->
                        if (i > 0) span(className = "tracker-dot") { +"·" }
                        if (entry.name != null) span(className = entry.color?.let { "tracker-cname ${colorClass(it)}" } ?: "tracker-cname") { +entry.name }
                        span(className = "tracker-value") { +entry.value }
                    }
                }
            }
        }
    }

    /** [entries] packed [perLine] to a line. */
    protected fun packed(entries: List<Entry>, perLine: Int = 3): List<CompactLine> = entries.chunked(perLine).map { CompactLine(null, it) }

    /** Everything the new-look shows, as data: equal views look the same. */
    protected abstract fun view(): V

    protected abstract fun NodeBuilder.content(view: V)

    /** A click in the inventory or chat on the element with [id] in the new look. */
    protected open fun elementClicked(id: String) {}

    /** The tooltip of the element with [id] in the new look, none for null. */
    protected open fun tooltip(id: String): String? = null

    /** Hides or shows the tracker line [key] again, only from the inventory where hidden lines are listed. */
    protected fun toggleHidden(key: String) {
        if (!isCraftingScreenOpen()) return
        val hidden = DataManager.sboData.hideTrackerLines
        if (key in hidden) hidden.remove(key) else hidden.add(key)
        updateLines()
    }

    /** The line [keys] in the "Custom" sort of tracker [orderName]: the saved ones first, the ones it doesn't have yet in their default order after. */
    protected fun customOrder(orderName: String, keys: List<String>): List<String> {
        val saved = DataManager.sboData.trackerOrder[orderName].orEmpty().asSequence().filter { it in keys }.distinct().toList()
        return saved + keys.filter { it !in saved }
    }

    /** [lines] in [sort], ties keep the default order. */
    protected fun <T> sortLines(lines: List<T>, sort: Trackers.LineSort, orderName: String, key: (T) -> String, amount: (T) -> Int): List<T> =
        when (sort) {
            Trackers.LineSort.DEFAULT -> lines
            Trackers.LineSort.HIGHEST -> lines.sortedByDescending(amount)
            Trackers.LineSort.LOWEST -> lines.sortedBy(amount)
            Trackers.LineSort.CUSTOM -> {
                val order = customOrder(orderName, lines.map(key))
                lines.sortedBy { order.indexOf(key(it)) }
            }
        }

    /**
     * A click on a move arrow of [rows] moves that line of tracker [orderName] past the next [shown] line above or
     * below it (only the shown ones, so every click visibly moves it). False for other elements.
     */
    protected fun moveClicked(id: String, orderName: String, keys: List<String>, shown: () -> List<String>): Boolean {
        val up = id.startsWith("up:")
        if (!up && !id.startsWith("down:")) return false
        val key = id.substringAfter(':')
        val lines = shown()
        val index = lines.indexOf(key)
        val neighbour = lines.getOrNull(if (up) index - 1 else index + 1)
        if (index < 0 || neighbour == null) return true
        val order = customOrder(orderName, keys).toMutableList()
        order.remove(key)
        order.add(order.indexOf(neighbour) + if (up) 0 else 1, key)
        DataManager.sboData.trackerOrder[orderName] = order
        updateLines()
        return true
    }

    /** The rows, with ▲ ▼ to move them in the custom order when [reorder]; rows with the same [key] move together. */
    protected fun NodeBuilder.rows(rows: List<Row>, reorder: Boolean, key: (Row) -> String? = { it.id }) {
        val keys = rows.asSequence().mapNotNull(key).distinct().toList()
        rows.forEach { row ->
            val line = key(row)
            if (!reorder || line == null) row(row)
            else row(row) {
                moveArrow("▲", "up:$line", line != keys.first())
                moveArrow("▼", "down:$line", line != keys.last())
            }
        }
    }

    // Without [enabled] it keeps its place but can't be clicked
    private fun NodeBuilder.moveArrow(arrow: String, id: String, enabled: Boolean) {
        span(className = if (enabled) "tracker-move" else "tracker-move off", id = if (enabled) id else null) { +arrow }
    }

    /** One line of the new look; [id] makes it clickable and hoverable as "line:<id>". */
    data class Row(
        val id: String?,
        val name: String,
        val color: ChatFormatting?,
        val value: String,
        val extra: String? = null,
        val price: String? = null,
        val hidden: Boolean = false,
        val valueClass: String? = null
    )

    /** One entry of a compact line, e.g. "Inq 41+12"; without [name] only the value. */
    data class Entry(val name: String?, val color: ChatFormatting?, val value: String)

    /** One line of the compact look: the [title] in front, then the entries separated by dots. */
    data class CompactLine(val title: String?, val entries: List<Entry>) {
        fun text(): String = buildString {
            if (title != null) append(ChatFormatting.YELLOW).append(ChatFormatting.BOLD).append(title).append(ChatFormatting.RESET).append(' ')
            append(entries.joinToString("${ChatFormatting.DARK_GRAY} · ") { entry ->
                val value = "${ChatFormatting.AQUA}${entry.value}"
                if (entry.name == null) value else "${entry.color ?: ChatFormatting.GRAY}${entry.name} $value"
            })
        }
    }

    /** The outer box, with the look settings and the style from the HUD editor. */
    protected fun NodeBuilder.tracker(accent: String, compact: Boolean = false, children: NodeBuilder.() -> Unit) {
        val classes = buildString {
            append("tracker ").append(accent)
            if (compact) append(" compact")
            append(Trackers.lookClasses(look, modern.style?.font ?: Trackers.fontKey))
        }
        div(className = classes, style = modern.boxStyle(Trackers.boxStyle(look)), key = modern.style) {
            children()
            if (showLookNotice()) lookNotice("tracker")
        }
    }

    protected fun NodeBuilder.head(title: String, badges: NodeBuilder.() -> Unit = {}) {
        div(className = "tracker-head") {
            span(className = "tracker-title") { +title }
            badges()
        }
    }

    /** A small label in the head, clickable (with [id]) in the inventory. */
    protected fun NodeBuilder.badge(text: String, id: String? = null, clickable: Boolean = false, extraClass: String? = null) {
        val classes = buildString {
            append("tracker-badge")
            if (clickable) append(" clickable")
            if (extraClass != null) append(' ').append(extraClass)
        }
        span(className = classes, id = if (clickable) id else null) { +text }
    }

    /** One line, [controls] are added at its end. */
    protected fun NodeBuilder.row(row: Row, controls: NodeBuilder.() -> Unit = {}) {
        div(className = if (row.hidden) "tracker-row hidden" else "tracker-row", id = row.id?.let { "line:$it" }) {
            span(className = row.color?.let { "tracker-name ${colorClass(it)}" } ?: "tracker-name") { +row.name }
            span(className = row.valueClass?.let { "tracker-value $it" } ?: "tracker-value") { +row.value }
            if (row.extra != null) span(className = "tracker-extra") { +row.extra }
            if (row.price != null) span(className = "tracker-price") { +row.price }
            controls()
        }
    }

    protected fun NodeBuilder.separator() {
        div(className = "tracker-sep")
    }

    protected fun NodeBuilder.hint(text: String) {
        div(className = "tracker-hint") { +text }
    }

    companion object {
        val SCREENS = listOf(CHAT_SCREEN_FILTER, CRAFTING_PLAYER_INVENTORY_FILTER)

        // Minecraft's color codes as classes, e.g. "mc-light_purple"
        fun colorClass(color: ChatFormatting) = "mc-${color.name.lowercase()}"

        /** True until the player answered the new-look notice, see [lookNotice]. */
        fun showLookNotice(): Boolean = !DataManager.sboData.trackerLookAnswered

        /** The id of a row element, null for other elements. */
        fun rowId(id: String): String? = id.removePrefix("line:").takeIf { it.length != id.length }
    }
}

fun NodeBuilder.lookNotice(prefix: String) {
    div(className = "$prefix-notice") {
        div(className = "$prefix-notice-title") { +"New tracker look!" }
        div(className = "$prefix-notice-line") {
            span(className = "$prefix-notice-cmd") { +"/sbolegacylook yes" }
            span { +"old look back" }
        }
        div(className = "$prefix-notice-line") {
            span(className = "$prefix-notice-cmd") { +"/sbolegacylook no" }
            span { +"keep this one" }
        }
    }
}
