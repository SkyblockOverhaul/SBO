package net.sbo.mod.utils.overlay

import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.utils.collection.fastForEach
import net.sbo.mod.utils.game.World
import java.awt.Color
import java.util.function.BooleanSupplier

fun isCraftingScreenOpen(): Boolean = CRAFTING_PLAYER_INVENTORY_FILTER(mc.gui.screen())

val CHAT_SCREEN_FILTER = fun(screen: Screen?): Boolean = screen is ChatScreen

val CRAFTING_PLAYER_INVENTORY_FILTER = fun(screen: Screen?): Boolean = screen is InventoryScreen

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
        if (checkCondition()) lines.fastForEach { it.updateCondition() }
    }

    fun addLine(line: OverlayTextLine) {
        line.updateCondition()
        lines.add(line)
    }

    fun setLines(newLines: List<OverlayTextLine>) {
        lines = newLines.toMutableList()
        lines.fastForEach { it.updateCondition() }
    }

    fun removeLine(line: OverlayTextLine) {
        lines.remove(line)
    }

    fun removeLines(linesToRemove: List<OverlayTextLine>) {
        lines.removeAll(linesToRemove)
    }

    fun clearLines() {
        lines.clear()
    }

    private fun getLines(): List<OverlayTextLine> {
        if (inEditingScreen() && lines.isEmpty() && exampleView.isNotEmpty()) {
            return exampleView
        }
        return lines
    }

    override fun overlayClicked(mouseX: Double, mouseY: Double) {
        if (!World.isInSkyblock()) return
        if (!allowedScreens.any { it(mc.gui.screen()) }) return
        if (!isOverOverlay(mouseX, mouseY)) return

        var currentY = renderY / scale
        var currentX = renderX / scale

        getLines().fastForEach { line ->
            if (!line.checkCondition()) return@fastForEach
            line.lineClicked(mouseX, mouseY, currentX * scale, currentY * scale, scale)

            if (line.linebreak) {
                currentY += line.height
                currentX = renderX / scale
            } else {
                currentX += line.width
            }
        }
    }

    override fun contentHeight(): Int {
        var totalHeight = 0
        getLines().fastForEach { line ->
            if (line.linebreak && line.checkCondition()) {
                totalHeight += line.height
            }
        }
        return totalHeight
    }

    override fun contentWidth(): Int {
        var maxWidth = 0
        var currentWidth = 0
        getLines().fastForEach { line ->
            currentWidth += line.width
            if (line.linebreak) {
                if (currentWidth > maxWidth) {
                    maxWidth = currentWidth
                }
                currentWidth = 0
            }
        }

        if (currentWidth > maxWidth) {
            maxWidth = currentWidth
        }
        return maxWidth
    }

    private class LineRenderState(
        val line: OverlayTextLine,
        val x: Int,
        val y: Int
    )

    override fun render(drawContext: GuiGraphicsExtractor, mouseX: Double, mouseY: Double) {
        if (!checkCondition()) {
            return
        }

        val textRenderer = mc.font

        val scaled = scale != 1.0f
        if (scaled) {
            drawContext.pose().pushMatrix()
            drawContext.pose().scale(scale, scale)
        }

        val totalWidth = contentWidth()
        val totalHeight = contentHeight()
        updateRenderPosition(totalWidth, totalHeight)

        var currentY = renderY / scale
        var currentX = renderX / scale

        if (selected) {
            drawDebugBox(drawContext, currentX.toInt(), currentY.toInt(), totalWidth, totalHeight)
            drawPositionLabel(drawContext, textRenderer, currentX.toInt(), (currentY - textRenderer.lineHeight - 1).toInt())
        }

        if (inEditingScreen() && isOverOverlay(mouseX, mouseY, totalWidth, totalHeight)) {
            drawContext.fill(currentX.toInt(), currentY.toInt(), (currentX + totalWidth).toInt(), (currentY + totalHeight).toInt(), Color(0, 0, 0, 100).rgb)
        }

        val lineStates = mutableListOf<LineRenderState>()
        val textBatch = OverlayTextBatch(drawContext, textRenderer)

        getLines().fastForEach { line ->
            if (!line.checkCondition()) return@fastForEach

            val lineX = if (line.centered) {
                currentX.toInt() + (totalWidth - line.width) / 2
            } else {
                currentX.toInt()
            }
            val lineY = currentY.toInt()

            lineStates += LineRenderState(line, lineX, lineY)
            line.draw(drawContext, lineX, lineY, textRenderer, textBatch)

            if (line.linebreak) {
                currentY += line.height
                currentX = renderX / scale
            } else {
                currentX += line.width
            }
        }

        textBatch.flush()

        if (lineStates.isNotEmpty()) {
            val shouldRender = allowedScreens.any { it(mc.gui.screen()) }

            if (shouldRender) {
                lineStates.fastForEach { state ->
                    // Renders hover text after all main text, so it appears on top.
                    state.line.updateMouseInteraction(mouseX, mouseY, state.x * scale, state.y * scale, textRenderer, scale, drawContext)
                }
            }
        }

        if (scaled) drawContext.pose().popMatrix()
    }

    private fun drawDebugBox(drawContext: GuiGraphicsExtractor, x: Int, y: Int, width: Int, height: Int) {
        drawContext.outline(x, y, width, height, Color(255, 0, 0, 170).rgb)
    }
}
