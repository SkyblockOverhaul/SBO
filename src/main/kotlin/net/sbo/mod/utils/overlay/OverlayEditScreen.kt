package net.sbo.mod.utils.overlay

import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import net.minecraft.util.FormattedCharSequence
import net.sbo.mod.utils.data.DataManager
import org.lwjgl.glfw.GLFW
import java.awt.Color

class OverlayEditScreen : Screen(Component.literal("SBO_Overlay_Editor")) {
    private var selectedOverlay: HudElement? = null
    internal var isDragging = false
        private set
    internal val edited = mutableSetOf<HudElement>()
    private val previews = ArrayList<HudElement>()

    // Where on the overlay it was picked up, so the position follows the mouse and snapping doesn't add up
    private var grabX = 0.0
    private var grabY = 0.0
    // The lines the dragged overlay is held to, null for none
    private var guideX: Float? = null
    private var guideY: Float? = null
    // The full list of controls, else one short line
    private var showHelp = false
    private var controls = controlLines(showHelp)
    // Measured again with every change of [controls], ON and OFF differ in width
    private var controlWidths: List<Int>? = null
    // The G, S, B or H key that is down, switched when it comes up
    private var heldToggle: Int? = null

    // Blurred like other menus, B turns it off to line the overlays up against the world
    override fun extractBlurredBackground(context: GuiGraphicsExtractor) {
        if (DataManager.sboData.hudEditorBlur) super.extractBlurredBackground(context)
    }

    private inline fun HudElement.edit(change: HudElement.() -> Unit) {
        edited.add(this)
        beginEdit()
        change()
        clampPosition()
    }

    override fun extractRenderState(context: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        super.extractRenderState(context, mouseX, mouseY, delta)
        this.extractMenuBackground(context)
        drawGrid(context)
        previews.clear()
        OverlayManager.renderEditor(context, this)
        // A line on the right or bottom edge of the screen is drawn just inside it
        guideX?.let { val x = it.toInt().coerceAtMost(width - 1); context.fill(x, 0, x + 1, height, GUIDE_COLOR) }
        guideY?.let { val y = it.toInt().coerceAtMost(height - 1); context.fill(0, y, width, y + 1, GUIDE_COLOR) }
        // Out of the way while moving one
        if (!isDragging) drawControls(context)
    }

    private fun drawControls(context: GuiGraphicsExtractor) {
        val widths = controlWidths ?: controls.map { font.width(it) }.also { controlWidths = it }
        val lineHeight = font.lineHeight + 1
        val top = height - 3 - controls.size * lineHeight
        controls.forEachIndexed { index, line ->
            context.text(font, line, width - 3 - widths[index], top + index * lineHeight, -1, true)
        }
    }

    // With the grid on, a faint line every [HudSnap.GRID] px; the center cross always, to line overlays up with it
    private fun drawGrid(context: GuiGraphicsExtractor) {
        if (DataManager.sboData.hudEditorGrid) {
            HudSnap.gridLines(width).forEach { context.fill(it, 0, it + 1, height, GRID_COLOR) }
            HudSnap.gridLines(height).forEach { context.fill(0, it, width, it + 1, GRID_COLOR) }
        }
        context.fill(width / 2, 0, width / 2 + 1, height, CENTER_COLOR)
        context.fill(0, height / 2, width, height / 2 + 1, CENTER_COLOR)
    }

    // Every shown overlay gets a faint outline, so empty space in one shows where it ends. The selected one a red one
    internal fun drawOutlines(context: GuiGraphicsExtractor, shown: List<HudElement>) {
        for (overlay in shown) {
            if (overlay.drawnWidth <= 0f || overlay.drawnHeight <= 0f) continue
            previews.add(overlay)
            if (overlay.selected) overlay.drawSelection(context) else overlay.drawOutline(context, OUTLINE_COLOR)
        }
    }

    override fun mouseClicked(click: MouseButtonEvent, doubled: Boolean): Boolean {
        val mouseX = click.x
        val mouseY = click.y
        val button = click.buttonInfo().button
        if (button == 0) {
            // The one drawn last is on top
            selectedOverlay = previews.lastOrNull { it.isOverOverlay(mouseX, mouseY) }
            val selected = selectedOverlay

            if (selected != null) {
                isDragging = true
                grabX = mouseX - selected.renderX
                grabY = mouseY - selected.renderY

                OverlayManager.overlays.forEach {
                    it.selected = it == selected
                }
            } else {
                OverlayManager.overlays.forEach { it.selected = false }
            }
            return true
        }
        return super.mouseClicked(click, doubled)
    }

    override fun mouseDragged(click: MouseButtonEvent, deltaX: Double, deltaY: Double): Boolean {
        val overlay = selectedOverlay
        if (isDragging && overlay != null) {
            moveTo(overlay, (click.x - grabX).toFloat(), (click.y - grabY).toFloat())
            return true
        }
        return super.mouseDragged(click, deltaX, deltaY)
    }

    override fun mouseReleased(click: MouseButtonEvent): Boolean {
        val button = click.buttonInfo().button
        if (button == 0) {
            isDragging = false
            guideX = null
            guideY = null
            return true
        }
        return super.mouseReleased(click)
    }

    // Snapped onto the lines near it or the grid, unless Alt is held
    private fun moveTo(overlay: HudElement, x: Float, y: Float) {
        val free = minecraft.hasAltDown()
        val snap = DataManager.sboData.hudEditorSnap && !free
        val grid = DataManager.sboData.hudEditorGrid && !free
        val others = previews.filter { it !== overlay }
        val snappedX = HudSnap.snap(x, overlay.drawnWidth, width.toFloat(), others.map { HudSnap.Span(it.renderX, it.drawnWidth) }, snap, grid)
        val snappedY = HudSnap.snap(y, overlay.drawnHeight, height.toFloat(), others.map { HudSnap.Span(it.renderY, it.drawnHeight) }, snap, grid)
        overlay.edit {
            this.x = snappedX.start
            this.y = snappedY.start
        }
        // Keeping it on the screen can move it off the line, then the line isn't shown
        guideX = snappedX.guide?.takeIf { HudSnap.touches(it, overlay.renderX, overlay.drawnWidth) }
        guideY = snappedY.guide?.takeIf { HudSnap.touches(it, overlay.renderY, overlay.drawnHeight) }
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, horizontalAmount: Double, verticalAmount: Double): Boolean {
        selectedOverlay?.let {
            val step = scaleStep(minecraft.hasControlDown(), minecraft.hasShiftDown())
            it.resize(it.scale + verticalAmount.toFloat() * step)
            return@mouseScrolled true
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount)
    }

    override fun keyPressed(keyInput: KeyEvent): Boolean {
        val keyCode = keyInput.key
        // Not with Ctrl, which other mods use with these keys. Switched when the key comes up: a held key repeats
        if (!keyInput.hasControlDown() && keyCode in TOGGLE_KEYS) {
            heldToggle = keyCode
            return true
        }
        selectedOverlay?.let {
            val step = scaleStep(keyInput.hasControlDown(), keyInput.hasShiftDown())

            when (keyCode) {
                GLFW.GLFW_KEY_UP -> it.edit { y -= 1f }
                GLFW.GLFW_KEY_DOWN -> it.edit { y += 1f }
                GLFW.GLFW_KEY_LEFT -> it.edit { x -= 1f }
                GLFW.GLFW_KEY_RIGHT -> it.edit { x += 1f }
                GLFW.GLFW_KEY_EQUAL, GLFW.GLFW_KEY_KP_ADD -> it.resize(it.scale + step)
                GLFW.GLFW_KEY_MINUS, GLFW.GLFW_KEY_KP_SUBTRACT -> it.resize(it.scale - step)
                else -> return super.keyPressed(keyInput)
            }
            return@keyPressed true
        }
        return super.keyPressed(keyInput)
    }

    // Only a key that went down in this screen, not one still held from the screen before
    override fun keyReleased(keyInput: KeyEvent): Boolean {
        if (keyInput.key != heldToggle) return super.keyReleased(keyInput)
        heldToggle = null
        toggle(keyInput.key)
        return true
    }

    /** G, S and B switch the grid, snapping and blur (saved right away), H the list of controls. */
    private fun toggle(keyCode: Int) {
        val data = DataManager.sboData
        when (keyCode) {
            InputConstants.KEY_G -> data.hudEditorGrid = !data.hudEditorGrid
            InputConstants.KEY_S -> data.hudEditorSnap = !data.hudEditorSnap
            InputConstants.KEY_B -> data.hudEditorBlur = !data.hudEditorBlur
            InputConstants.KEY_H -> showHelp = !showHelp
            else -> return
        }
        if (keyCode != InputConstants.KEY_H) data.save()
        controls = controlLines(showHelp)
        controlWidths = null
    }

    override fun removed() {
        super.removed()
        OverlayManager.overlays.forEach { it.selected = false }
        DataManager.save(DataManager::overlayData)
    }

    private companion object {
        const val DEFAULT_STEP = 0.1f
        const val CTRL_STEP = 0.5f
        const val SHIFT_STEP = 0.01f
        const val CTRL_SHIFT_STEP = 0.05f

        private val TOGGLE_KEYS = setOf(InputConstants.KEY_G, InputConstants.KEY_S, InputConstants.KEY_B, InputConstants.KEY_H)

        private val GUIDE_COLOR = Color(85, 255, 255, 220).rgb
        private val GRID_COLOR = Color(255, 255, 255, 20).rgb
        private val CENTER_COLOR = Color(255, 255, 255, 64).rgb
        private val OUTLINE_COLOR = Color(255, 255, 255, 80).rgb

        fun onOff(on: Boolean) = if (on) "§aON§7" else "§cOFF§7"

        // Read again after a toggle, they are shown in it. Gray, so they don't draw the eye away from the overlays
        fun controlLines(full: Boolean): List<FormattedCharSequence> {
            val data = DataManager.sboData
            val toggles = "G grid ${onOff(data.hudEditorGrid)}  S snap ${onOff(data.hudEditorSnap)}  B blur ${onOff(data.hudEditorBlur)}"
            val lines = if (!full) listOf("$toggles  H help") else listOf(
                "Left click to select, drag to move",
                "Hold Alt to drag without snapping, or S for snap OFF",
                "Arrow keys move 1 pixel",
                "=/- or numpad +/- to resize",
                "Scroll up to grow, down to shrink",
                "Resize step $DEFAULT_STEP  |  Ctrl $CTRL_STEP",
                "Shift $SHIFT_STEP  |  Ctrl + Shift $CTRL_SHIFT_STEP",
                "Esc to save and close",
                "$toggles  H hide help",
            )
            return lines.map { Component.literal("§7$it").visualOrderText }
        }

        fun scaleStep(ctrl: Boolean, shift: Boolean): Float = when {
            ctrl && shift -> CTRL_SHIFT_STEP
            ctrl -> CTRL_STEP
            shift -> SHIFT_STEP
            else -> DEFAULT_STEP
        }
    }
}
