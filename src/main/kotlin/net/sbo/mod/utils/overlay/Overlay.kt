package net.sbo.mod.utils.overlay

import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.locale.Language
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.sbo.mod.SBO.mc
import net.sbo.mod.utils.collection.fastForEach
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.render.FontMetrics
import java.util.function.BooleanSupplier
import kotlin.math.round

fun isCraftingScreenOpen(): Boolean = CRAFTING_PLAYER_INVENTORY_FILTER(mc.gui.screen())

val CHAT_SCREEN_FILTER = fun(screen: Screen?): Boolean = screen is ChatScreen

val CRAFTING_PLAYER_INVENTORY_FILTER = fun(screen: Screen?): Boolean = screen is InventoryScreen

/** The GUI [position] moved to the nearest real pixel of the screen. */
internal fun snapToPixel(position: Float, guiScale: Int): Float {
    val pixels = guiScale.coerceAtLeast(1)
    return round(position * pixels) / pixels
}

/**
 * Represents an overlay that can display text lines on the screen.
 * Overlays can be customized with position, scale, and render conditions.
 * They can also be clicked to trigger actions on the text lines.
 * @param name The name of the overlay.
 * @param x The x-coordinate of the overlay.
 * @param y The y-coordinate of the overlay.
 * @param scale The scale of the overlay, default is 1.0f.
 * @param allowedScreens The list of screens where the overlay is allowed to render.
 * @property exampleView The list of lines that will be rendered when the overlay renders in the overlay move/edit screen.
 */
class Overlay(
    name: String,
    x: Float,
    y: Float,
    scale: Float = 1.0f,
    allowedScreens: List<(screen: Screen?) -> Boolean> = listOf(CHAT_SCREEN_FILTER),
    val exampleView: List<OverlayTextLine> = emptyList()
) : HudElement(name, x, y, scale, allowedScreens) {
    private var lines = mutableListOf<OverlayTextLine>()

    fun setCondition(condition: BooleanSupplier): Overlay {
        this.condition = condition
        return this
    }

    fun setExtraCondition(condition: BooleanSupplier): Overlay {
        this.extraCondition = condition
        return this
    }

    override fun updateConditions(unmetRequirements: Int, editing: Boolean) {
        super.updateConditions(unmetRequirements, editing)
        if (checkCondition(editing)) lines.fastForEach { it.updateCondition() }
    }

    fun addLine(line: OverlayTextLine) {
        line.updateCondition()
        lines.add(line)
        invalidateMeasurement()
    }

    fun setLines(newLines: List<OverlayTextLine>) {
        lines = newLines.toMutableList()
        invalidateMeasurement()
        lines.fastForEach { it.updateCondition() }
    }

    internal fun setLinesIfChanged(newLines: List<OverlayTextLine>) {
        if (lines != newLines) setLines(newLines)
    }

    fun removeLine(line: OverlayTextLine) {
        if (lines.remove(line)) invalidateMeasurement()
    }

    fun removeLines(linesToRemove: List<OverlayTextLine>) {
        if (lines.removeAll(linesToRemove)) invalidateMeasurement()
    }

    fun clearLines() {
        lines.clear()
        invalidateMeasurement()
    }

    /** Also inactive while it has no lines of its own, so the editor shows only its example. */
    override val inactiveNow get() = super.inactiveNow || lines.isEmpty() && exampleView.isNotEmpty()

    private fun getLines(): List<OverlayTextLine> {
        if (inEditingScreen() && lines.isEmpty() && exampleView.isNotEmpty()) {
            return exampleView
        }
        return lines
    }

    override fun overlayClicked(mouseX: Double, mouseY: Double) {
        if (!World.isInSkyblock()) return
        if (!allows(mc.gui.screen())) return
        if (!isOverOverlay(mouseX, mouseY)) return

        measureContent()
        forEachVisibleLine(measuredWidth, inset) { line, x, y ->
            line.lineClicked(mouseX, mouseY, renderX + x * scale, renderY + y * scale, scale)
        }
    }

    // Use the same local coordinates for drawing, hovering and clicking, including centered lines.
    private inline fun forEachVisibleLine(width: Int, inset: Int, action: (OverlayTextLine, Int, Int) -> Unit) {
        var x = inset
        var y = inset
        getLines().fastForEach { line ->
            if (!line.checkCondition()) return@fastForEach
            val left = if (line.centered) x + (width - line.width) / 2 else x
            action(line, left, y)
            if (line.linebreak) {
                y += line.height
                x = inset
            } else {
                x += line.width
            }
        }
    }

    private var measuredLines: List<OverlayTextLine>? = null
    private var measuredLanguage: Language? = null
    private var measuredGeneration = -1
    private var measuringFrame = false
    private var measured = false
    private var measuredWidth = 0
    private var measuredHeight = 0

    internal fun beginFrameMeasurement() {
        measuringFrame = true
        measured = false
    }

    internal fun endFrameMeasurement() {
        measuringFrame = false
    }

    internal fun invalidateMeasurement() {
        measuredLines = null
        measured = false
    }

    /** Unchanged content costs one identity check for the lines and language plus a font generation check per frame. */
    private fun measureContent() {
        if (measuringFrame && measured) return

        val content = getLines()
        val language = Language.getInstance()
        val generation = FontMetrics.generation
        if (measuredLines === content && measuredLanguage === language && measuredGeneration == generation) {
            measured = true
            return
        }
        measuredLines = content
        measuredLanguage = language
        measuredGeneration = generation
        var maxWidth = 0
        var rowWidth = 0
        var height = 0
        content.fastForEach { line ->
            line.trackMeasurement(this)
            if (!line.checkCondition()) return@fastForEach
            rowWidth += line.width
            if (line.linebreak) {
                maxWidth = maxOf(maxWidth, rowWidth)
                rowWidth = 0
                height += line.height
            }
        }
        measuredWidth = maxOf(maxWidth, rowWidth)
        measuredHeight = height
        measured = true
    }

    /** Room around the lines for the box from the HUD editor. */
    private val inset: Int get() = style?.takeIf { it.legacyBox.isNotEmpty() }?.legacyPadding ?: 0

    override fun contentHeight(): Int {
        measureContent()
        return if (measuredHeight > 0) measuredHeight + inset * 2 else 0
    }

    override fun contentWidth(): Int {
        measureContent()
        return if (measuredWidth > 0) measuredWidth + inset * 2 else 0
    }

    private var box: OverlayBox? = null

    override fun restyled() {
        if (style == null) {
            box?.release()
            box = null
        }
    }

    private class HoverLines {
        val lines = ArrayList<OverlayTextLine>()
        var positions = IntArray(16)
            private set

        fun add(line: OverlayTextLine, x: Int, y: Int) {
            val i = lines.size * 2
            if (i == positions.size) positions = positions.copyOf(i * 2)
            positions[i] = x
            positions[i + 1] = y
            lines.add(line)
        }
    }

    private var hoverLines: HoverLines? = null

    override fun render(drawContext: GuiGraphicsExtractor, mouseX: Double, mouseY: Double) {
        if (!checkCondition()) {
            return
        }

        val textRenderer = mc.font

        measureContent()
        if (measuredWidth <= 0 || measuredHeight <= 0) return
        val inset = inset
        val totalWidth = measuredWidth + inset * 2
        val totalHeight = measuredHeight + inset * 2
        updateRenderPosition(totalWidth, totalHeight)

        val screen = mc.gui.screen()
        val hover = if (allows(screen)) {
            (hoverLines ?: HoverLines()).also { hoverLines = null }
        } else {
            null
        }
        try {
            // Minecraft's font is sampled without smoothing: off the screen's pixels its strokes get uneven or vanish.
            val guiScale = mc.window.guiScale
            val left = snapToPixel(renderX, guiScale)
            val top = snapToPixel(renderY, guiScale)
            style?.legacyBox?.takeIf { it.isNotEmpty() }?.let { css ->
                (box ?: OverlayBox().also { box = it }).draw(drawContext, left, top, scale, totalWidth, totalHeight, css)
            }
            val pose = drawContext.pose()
            pose.pushMatrix()
            try {
                pose.translate(left, top)
                pose.scale(scale, scale)
                val textBatch = OverlayTextBatch(drawContext, textRenderer)
                forEachVisibleLine(measuredWidth, inset) { line, x, y ->
                    if (hover != null && line.hasMouseInteraction()) hover.add(line, x, y)
                    line.draw(drawContext, x, y, textRenderer, textBatch)
                }
                textBatch.flush()
            } finally {
                pose.popMatrix()
            }

            // Tooltip handlers use screen coordinates.
            if (hover != null) {
                for (i in hover.lines.indices) {
                    val hoverChanged = hover.lines[i].updateMouseInteraction(
                        mouseX, mouseY, renderX + hover.positions[i * 2] * scale, renderY + hover.positions[i * 2 + 1] * scale,
                        textRenderer, scale, drawContext
                    )
                    // Enter/leave handlers can change line text before the inventory eye is placed.
                    if (hoverChanged) invalidateMeasurement()
                }
            }
        } finally {
            if (hover != null) {
                hover.lines.clear()
                hoverLines = hover
            }
        }
    }
}
