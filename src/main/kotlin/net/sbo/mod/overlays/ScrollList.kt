package net.sbo.mod.overlays

import net.minecraft.ChatFormatting
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.span

/** Which part of a list that is too long for its overlay is shown. The mouse wheel moves it. */
internal class ScrollList {
    private var first = 0
    private var total = 0
    private var order: Any? = null
    /** Touchpads scroll by parts of a step, this is what did not make a whole row yet. */
    private var rest = 0.0

    /** The part of [items] to show, at most [limit]. With another [order] than last time it starts at the top again. */
    fun <T> window(items: List<T>, limit: Int, order: Any?): Window<T> {
        if (order != this.order) {
            this.order = order
            first = 0
            rest = 0.0
        }
        total = items.size
        first = first.coerceIn(0, (items.size - limit).coerceAtLeast(0))
        return Window(items.drop(first).take(limit), first, items.size)
    }

    /**
     * Moves the part by wheel steps of [amount], up is positive. The next [window] keeps it inside the list.
     * False when the whole list fits into [limit], there is nothing to scroll then.
     */
    fun scroll(amount: Double, limit: Int): Boolean {
        if (total <= limit) return false
        rest -= amount * minOf(ROWS_PER_STEP, limit)
        first += rest.toInt()
        rest -= rest.toInt()
        return true
    }

    data class Window<T>(val shown: List<T>, val first: Int, val total: Int) {
        /** "11-20 of 31", null when everything is shown. */
        val position: String? get() = if (shown.size == total) null else "${first + 1}-${first + shown.size} of $total"
    }

    private companion object {
        const val ROWS_PER_STEP = 3
    }
}

/** A cell of a [trackerGrid]. */
internal data class GridCell(val text: String, val className: String)

/** A row of a [trackerGrid], [id] makes it clickable as "line:<id>". */
internal data class GridRow(val id: String?, val cells: List<GridCell>, val hidden: Boolean = false)

/**
 * Rows whose columns line up, the first one takes the space that is left and the others are right aligned. Every column
 * is as wide as its widest text, also the ones of [widest], which are not shown: it keeps a list from changing its
 * size while it scrolls.
 */
internal fun NodeBuilder.trackerGrid(rows: List<GridRow>, widest: List<String> = emptyList()) {
    val columns = rows.firstOrNull()?.cells?.size ?: return
    div(className = "tracker-grid", style = "grid-template-columns: auto" + " max-content".repeat(columns - 1)) {
        rows.forEach { row ->
            row.cells.forEachIndexed { i, cell ->
                val classes = buildString {
                    append(if (i == 0) "tracker-cell first " else "tracker-cell ").append(cell.className)
                    if (row.hidden) append(" hidden")
                }
                span(className = classes, id = row.id?.let { "line:$it" }) { +cell.text }
            }
        }
        widest.forEachIndexed { i, text -> span(className = if (i == 0) "tracker-cell first size" else "tracker-cell size") { +text } }
    }
}

/** The class of a name in one of Minecraft's colors. */
internal fun nameClass(color: ChatFormatting?): String = color?.let { "tracker-name ${DianaOverlay.colorClass(it)}" } ?: "tracker-name"
