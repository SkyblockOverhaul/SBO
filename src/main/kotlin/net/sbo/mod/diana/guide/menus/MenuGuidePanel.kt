package net.sbo.mod.diana.guide.menus

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.Slot
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.span
import net.sbo.weaveui.fabric.WeaveUIHud
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.guis.GuiContentRenderEvent
import net.sbo.mod.utils.time.TimeUtil

/**
 * What an open page means for a [MenuPath].
 *
 * @property step the index of the step whose item is on this page. The step count on the target page. Null on a page
 * that is off the way
 * @property highlights the slots to outline
 * @property settled no button on the target page is set wrong
 * @property toFix the names of the buttons on the target page that are set wrong
 * @property page the page number from the title like 3 in "(3/12)"
 * @property pageCount the page count from the title like 12 in "(3/12)"
 */
internal class PageView(
    val step: Int?,
    val highlights: List<Slot>,
    val onTarget: Boolean = false,
    val settled: Boolean = false,
    val toFix: List<String> = emptyList(),
    val page: Int? = null,
    val pageCount: Int? = null
)

/**
 * Where the player is on the way that is followed. [reached] is the step of the last page that was on the way, so a
 * click back or a wrong click moves it back too. A page off the way keeps the last one. It is fed every frame by [MenuGuide] and read by [MenuGuidePanel].
 * The way is complete once the target page was open with every button set and every page turned for a short moment.
 * That moment gives the readers time to read the page. Complete stays until the way ends.
 */
internal class RouteProgress {
    var reached = -1
        private set
    var settled = false
        private set
    var toFix: List<String> = emptyList()
        private set
    var offWay = false
        private set
    var pageCount: Int? = null
        private set
    var complete = false
        private set
    val pagesSeen = HashSet<Int>()
    private var doneSince = 0L

    fun reset() {
        reached = -1
        settled = false
        toFix = emptyList()
        offWay = false
        pageCount = null
        complete = false
        pagesSeen.clear()
        doneSince = 0L
    }

    fun pagesDone(path: MenuPath): Boolean = path.nextPage == null || pageCount?.let { pagesSeen.size >= it } ?: settled

    fun update(path: MenuPath, view: PageView) {
        offWay = view.step == null
        view.step?.let { reached = it }
        if (view.onTarget) {
            settled = view.settled
            toFix = view.toFix
            view.pageCount?.let { pageCount = it }
            if (view.settled) view.page?.let { pagesSeen += it }
        }
        if (complete) return
        val done = view.onTarget && reached >= path.steps.size && settled && pagesDone(path)
        val now = TimeUtil.currentTimeMillis()
        if (!done) doneSince = 0L
        else if (doneSince == 0L) doneSince = now
        else if (now - doneSince >= DONE_DELAY_MS) complete = true
    }

    private companion object {
        const val DONE_DELAY_MS = 700L
    }
}

/**
 * A panel right of a menu that was opened by a guide way. It names the way and shows a progress bar and the list of
 * steps with the next one marked. A finished step shows a short note in the hint line. Once the way is complete it says
 * so and that Escape goes back to the guide.
 *
 * It is drawn with WeaveUI like the shard panel of [net.sbo.mod.diana.guide.attributes.AttributeShopping]. It gets no
 * input. It is drawn before the item tooltip so tooltips stay on top.
 */
internal object MenuGuidePanel {
    private const val CHEST_WIDTH = 176
    private const val CHEST_BASE_HEIGHT = 114
    private const val SLOT_SIZE = 18
    private const val GAP = 4
    private const val PANEL_WIDTH = 150
    private const val NOTE_MS = 1500L

    private var hud: WeaveUIHud? = null
    private var shown: String? = null
    private var doneBefore = -1
    private var note: String? = null
    private var noteUntil = 0L

    /** One line of the step list. */
    private class Line(val text: String, val done: Boolean)

    @SboEvent
    fun onRender(event: GuiContentRenderEvent) {
        val path = MenuGuide.current
        if (path == null) {
            doneBefore = -1
            return
        }
        val screen = event.screen as? AbstractContainerScreen<*> ?: return
        val rows = (screen.menu as? ChestMenu)?.rowCount ?: return
        val progress = MenuGuide.progress
        val lines = lines(path, progress)
        val done = lines.count { it.done }
        val now = TimeUtil.currentTimeMillis()
        if (doneBefore in 0 until done) {
            note = lines.lastOrNull { it.done }?.text
            noteUntil = now + NOTE_MS
        }
        doneBefore = done
        val noting = note != null && now < noteUntil
        val hint = when {
            progress.complete -> "Press ESC to go back to the guide."
            noting -> "✓ ${note}"
            progress.offWay -> "This page is off the way. Click Go Back."
            progress.reached >= path.steps.size && !progress.settled -> "Click the outlined buttons."
            else -> lines.firstOrNull { !it.done }?.let { "Next: ${it.text}" }.orEmpty()
        }
        val key = "${path.name}|${lines.joinToString { "${it.text}:${it.done}" }}|$hint|${progress.complete}"
        val hud = hud ?: WeaveUIHud(listOf("sbo:ui/dianaguide/menuguide.css")).also { hud = it }
        if (key != shown) {
            shown = key
            hud.render { panel(path, lines, hint, progress.complete, noting) }
        }
        val left = (screen.width - CHEST_WIDTH) / 2
        val top = (screen.height - CHEST_BASE_HEIGHT - rows * SLOT_SIZE) / 2
        val right = left + CHEST_WIDTH + GAP
        val x = if (right + PANEL_WIDTH <= screen.width) right else (left - PANEL_WIDTH - GAP).coerceAtLeast(0)
        hud.draw(event.context, x.toFloat(), top.toFloat())
    }

    /** The command, one line per step, the buttons to set and the pages to turn. */
    private fun lines(path: MenuPath, progress: RouteProgress): List<Line> {
        val onTarget = progress.reached >= path.steps.size
        val lines = mutableListOf(Line("Open /${path.command}", true))
        path.steps.forEachIndexed { i, (_, item) -> lines += Line("Click $item", progress.reached > i) }
        if (path.offToggles.isNotEmpty()) {
            lines += Line("Turn off ${path.offToggles.joinToString(" and ")}", onTarget && progress.settled)
        }
        path.fixes.forEach { lines += Line("Turn on ${it.item}", onTarget && progress.settled) }
        if (path.nextPage != null) {
            val count = progress.pageCount
            val text = if (count != null) "Turn every page (${progress.pagesSeen.size}/$count)" else "Turn every page"
            lines += Line(text, onTarget && progress.settled && progress.pagesDone(path))
        }
        if (path.steps.isEmpty() && path.offToggles.isEmpty() && path.fixes.isEmpty() && path.nextPage == null) {
            lines += Line("Open the page", onTarget)
        }
        return lines
    }

    private fun NodeBuilder.panel(path: MenuPath, lines: List<Line>, hint: String, complete: Boolean, noting: Boolean) {
        val done = lines.count { it.done }
        val percent = if (complete) 100 else done * 100 / lines.size.coerceAtLeast(1)
        div(className = if (complete) "mg complete" else "mg") {
            div(className = "mg-head") {
                span(className = "mg-title") { +path.name }
                span(className = "mg-state") { +if (complete) "✓ Complete" else "$done/${lines.size}" }
            }
            div(className = "mg-bar") { div(className = "mg-bar-fill", style = "width: $percent%") }
            lines.forEachIndexed { i, line ->
                val current = !complete && !line.done && lines.take(i).all { it.done }
                val state = when {
                    line.done -> "done"
                    current -> "current"
                    else -> "todo"
                }
                div(className = "mg-line $state", key = "line$i") {
                    span(className = "mg-mark") { +when (state) { "done" -> "✓"; "current" -> "▶"; else -> "○" } }
                    span(className = "mg-text") { +line.text }
                }
            }
            if (hint.isNotEmpty()) div(className = if (noting) "mg-hint note" else "mg-hint") { +hint }
        }
    }
}
