package net.sbo.mod.utils.overlay

import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.renderer.RenderPipelines
import net.sbo.weaveui.fabric.image.Images
import net.sbo.mod.SBO.mc
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.DataManager.overlayData
import net.sbo.mod.utils.data.configs.overlay.OverlayValues
import net.sbo.mod.utils.game.World
import java.awt.Color
import java.util.Locale
import java.util.function.BooleanSupplier
import kotlin.math.ceil
import kotlin.math.floor

internal const val HUD_IN_HUB = 1
internal const val HUD_HAS_SPADE = 2

/** Requires the Hub outside the HUD editor. */
internal fun <T : HudElement> T.onlyInHub(): T = apply {
    requiredConditions = requiredConditions or HUD_IN_HUB
}

/** Requires a Diana spade outside the HUD editor. */
internal fun <T : HudElement> T.mustHaveSpade(): T = apply {
    requiredConditions = requiredConditions or HUD_HAS_SPADE
}

/**
 * Something on the HUD that /sboguis can move and scale: an [Overlay] of text lines or a [WeaveUIOverlay].
 * Keeps the saved position, keeps it on the screen and runs the render conditions.
 * @property name The name of this HUD element.
 * @property x The horizontal position of this HUD element.
 * @property y The vertical position of this HUD element.
 * @property scale The scale of this HUD element.
 * @property allowedScreens The screens it is also drawn in (and clickable in), besides no screen.
 */
abstract class HudElement(
    var name: String,
    var x: Float,
    var y: Float,
    var scale: Float,
    val allowedScreens: List<(screen: Screen?) -> Boolean>
) {
    // Gameplay and editor previews bypass screen filtering. Only custom filters can match either.
    internal val hasCustomScreenFilters = allowedScreens.any { it !== CHAT_SCREEN_FILTER && it !== CRAFTING_PLAYER_INVENTORY_FILTER }

    internal fun allowsUnfilteredHover(screen: Screen?): Boolean = hasCustomScreenFilters && allowedScreens.any { it(screen) }

    var selected: Boolean = false
        set(value) {
            field = value
            if (!value) positionLabelSource = null
        }

    // The position it was made with, for /sboresethudpositions
    private val defaultX = x
    private val defaultY = y

    internal val atDefaultPosition: Boolean get() = x == defaultX && y == defaultY

    protected var condition: BooleanSupplier? = null
    protected var extraCondition: BooleanSupplier? = null
    internal var requiredConditions = 0
    private var enabled = false
    private var meetsRequirements = false

    // Where it is drawn: its position, moved back onto the screen if it would be partly off it (like a modpack
    // config made for another resolution). The saved position is left as it is.
    internal var renderX = x
        private set
    internal var renderY = y
        private set

    // Moved by this while a screen is open, where overlays grow (hidden lines, buttons) and could cover each
    // other, see OverlayManager.pushApart. The saved position is left as it is.
    internal var pushX = 0f
    internal var pushY = 0f

    /** The full name (hover of the eye) and the 1-3 letters on the collapsed bar. */
    var label: String = defaultLabel(name)
        private set
    private val shortLabel = CachedOverlayText(defaultShortLabel(label))
    private data class PositionLabelSource(val x: Int, val y: Int, val scale: Float)
    private var positionLabelSource: PositionLabelSource? = null
    private val positionLabel = CachedOverlayText("")

    // Where the eye was drawn this frame (GUI px), valid only while the eye is drawn
    private val eyeBounds = FloatArray(4)
    private var eyeDrawn = false

    /** Width and height on screen, at its scale (collapsed: the bar). */
    val drawnWidth: Float get() = if (isCollapsed() && !isEmpty()) collapsedWidth() else contentWidth() * scale
    val drawnHeight: Float get() = if (isCollapsed() && !isEmpty()) COLLAPSED_HEIGHT else contentHeight() * scale

    // Shown but with nothing in it (like the pickup log without pickups): no eye or collapsed bar either
    private fun isEmpty(): Boolean = contentWidth() <= 0 || contentHeight() <= 0

    fun setLabel(label: String, shortLabel: String = defaultShortLabel(label)) {
        this.label = label
        this.shortLabel.text = shortLabel
    }

    /** Collapsed with its eye: in the inventory only a tiny bar with [shortLabel] is drawn, so it doesn't cover the items. */
    fun isCollapsed(): Boolean = isCraftingScreenOpen() && collapsedInInventory

    private val collapsedInInventory: Boolean get() = name in DataManager.sboData.collapsedOverlays

    internal var eyeOnLeft = false

    private fun collapsedWidth(): Float = EYE_SIZE + 5f + shortLabel.width(mc.font)

    /** Draws an overlay that passed [checkCondition] as a collapsed bar or with the eye beside it. */
    fun renderInInventory(drawContext: GuiGraphicsExtractor, mouseX: Double, mouseY: Double) {
        if (!collapsedInInventory) {
            render(drawContext, mouseX, mouseY, editing = false, allowHover = true)
            if (isEmpty()) return
            // Right of its top right corner, left of the top left one when that is off the screen
            val right = renderX + contentWidth() * scale + 1f
            val left = if (eyeOnLeft) renderX - EYE_SPACE else right
            drawEye(drawContext, left, renderY, EYE_SIZE + 2f, false)
            return
        }
        if (isEmpty()) return
        val width = collapsedWidth()
        placeAt(width, COLLAPSED_HEIGHT)
        drawEye(drawContext, renderX, renderY, width, true)
        drawContext.text(mc.font, shortLabel.orderedText, (renderX + EYE_SIZE + 3f).toInt(), (renderY + 1f).toInt(), Color(181, 183, 189).rgb, true)
    }

    // A dark box from [left] [width] wide with the eye icon at its start, open or [closed] (crossed out)
    private fun drawEye(drawContext: GuiGraphicsExtractor, left: Float, top: Float, width: Float, closed: Boolean) {
        val height = if (closed) COLLAPSED_HEIGHT else EYE_SIZE + 2f
        drawContext.fill(left.toInt(), top.toInt(), (left + width).toInt(), (top + height).toInt(), Color(14, 14, 16, 200).rgb)
        val color = if (closed) Color(107, 109, 116).rgb else Color(232, 233, 236).rgb
        drawIcon(drawContext, if (closed) EYE_CLOSED else EYE_OPEN, left + 1f, top + (height - EYE_SIZE) / 2f, EYE_SIZE, color)
        eyeBounds[0] = left
        eyeBounds[1] = top
        eyeBounds[2] = left + width
        eyeBounds[3] = top + height
        eyeDrawn = true
    }

    // The SVG at [src] [size] GUI px big, rasterized by WeaveUI at the screen's real pixel size; [color] is its currentColor
    private fun drawIcon(drawContext: GuiGraphicsExtractor, src: String, x: Float, y: Float, size: Float, color: Int) {
        val entry = Images.entry(src) ?: return
        val pixels = Images.physical(size)
        val texture = Images.texture(entry, pixels, pixels, color) ?: return
        val pose = drawContext.pose()
        pose.pushMatrix()
        pose.translate(x, y)
        pose.scale(size / texture.width, size / texture.height)
        drawContext.blit(RenderPipelines.GUI_TEXTURED, texture.id, 0, 0, 0f, 0f, texture.width, texture.height, texture.width, texture.height, texture.width, texture.height, -1)
        pose.popMatrix()
    }

    /** Whether the eye (or the collapsed bar) drawn this frame is under the mouse. */
    fun isOverEye(mouseX: Double, mouseY: Double): Boolean {
        if (!eyeDrawn) return false
        val bounds = eyeBounds
        return mouseX >= bounds[0] && mouseX < bounds[2] && mouseY >= bounds[1] && mouseY < bounds[3]
    }

    internal fun hideEye() {
        eyeDrawn = false
    }

    fun toggleCollapsed() {
        val collapsed = DataManager.sboData.collapsedOverlays
        if (!collapsed.remove(name)) collapsed.add(name)
    }

    /** Width in GUI px at scale 1. */
    protected abstract fun contentWidth(): Int

    /** Height in GUI px at scale 1. */
    protected abstract fun contentHeight(): Int

    /** The caller must check [checkCondition] before rendering. */
    abstract fun render(drawContext: GuiGraphicsExtractor, mouseX: Double, mouseY: Double, editing: Boolean, allowHover: Boolean)

    open fun overlayClicked(mouseX: Double, mouseY: Double) {}

    private var scrollAction: ((amount: Double) -> Boolean)? = null

    /**
     * Runs [action] when the mouse wheel is turned over it in one of the [allowedScreens], up is positive.
     * It returns whether there was something to scroll, otherwise the screen below gets the wheel.
     */
    fun onScroll(action: (amount: Double) -> Boolean) {
        scrollAction = action
    }

    /** True when it used the wheel, the screen below gets nothing then. */
    internal fun overlayScrolled(mouseX: Double, mouseY: Double, amount: Double): Boolean {
        val action = scrollAction ?: return false
        if (amount == 0.0 || !World.isInSkyblock() || isCollapsed()) return false
        if (!allowedScreens.any { it(mc.gui.screen()) } || !isOverOverlay(mouseX, mouseY)) return false
        return action(amount)
    }

    fun init() {
        loadPosition()
        OverlayManager.overlays.add(this)
    }

    // Reads the stored position, or stores the current one if missing
    fun loadPosition() {
        val data = overlayData.overlays[name]
        if (data != null) {
            x = data.x
            y = data.y
            scale = data.scale
        } else {
            overlayData.overlays[name] = OverlayValues(x, y, scale)
        }
    }

    fun resetPosition() {
        x = defaultX
        y = defaultY
        val values = overlayData.overlays[name]
        if (values != null) {
            values.x = defaultX
            values.y = defaultY
        } else {
            overlayData.overlays[name] = OverlayValues(defaultX, defaultY, scale)
        }
    }

    internal open fun updateConditions(unmetRequirements: Int, editing: Boolean) {
        val condition = condition
        enabled = condition == null || condition.asBoolean
        val extraCondition = extraCondition
        meetsRequirements = requiredConditions and unmetRequirements == 0 &&
            (extraCondition == null || extraCondition.asBoolean)
    }

    /**
     * The outline of the selected element in /sboguis, a pixel outside it so it doesn't cover the text, and its position
     * above it (below it at the top of the screen). Drawn without the element's scale, so the line stays thin.
     */
    fun drawSelection(context: GuiGraphicsExtractor) {
        val (left, top, bottom) = drawOutline(context, SELECTED_COLOR).let { Triple(it[0], it[1], it[3]) }
        val font = mc.font
        val labelY = if (top - font.lineHeight - 1 >= 0) top - font.lineHeight - 1 else bottom + 2
        drawPositionLabel(context, font, left + 1, labelY)
    }

    /** An outline a pixel outside the visible preview, returns its left, top, right and bottom. */
    fun drawOutline(context: GuiGraphicsExtractor, color: Int): IntArray {
        val left = floor(renderX).toInt() - 1
        val top = floor(renderY).toInt() - 1
        val right = ceil(renderX + drawnWidth).toInt() + 1
        val bottom = ceil(renderY + drawnHeight).toInt() + 1
        context.outline(left, top, right - left, bottom - top, color)
        return intArrayOf(left, top, right, bottom)
    }

    protected fun drawPositionLabel(context: GuiGraphicsExtractor, font: Font, x: Int, y: Int) {
        val labelX = renderX.toInt()
        val labelY = renderY.toInt()
        val last = positionLabelSource
        if (last == null || last.x != labelX || last.y != labelY || last.scale != scale) {
            positionLabelSource = PositionLabelSource(labelX, labelY, scale)
            positionLabel.text = "X: $labelX Y: $labelY Scale: ${String.format(Locale.ROOT, "%.1f", scale)}"
        }
        // Moved left for an element at the right edge, so the whole label is on the screen
        val text = positionLabel.orderedText
        val shownX = x.coerceAtMost(mc.window.guiScaledWidth - font.width(text) - 1).coerceAtLeast(0)
        val shownY = y.coerceIn(0, (mc.window.guiScaledHeight - font.lineHeight).coerceAtLeast(0))
        context.text(font, text, shownX, shownY, POSITION_LABEL_COLOR, true)
    }

    // Never cache an editor preview as visible in gameplay or chat.
    fun checkCondition(editing: Boolean = inEditingScreen()): Boolean = enabled && (meetsRequirements || editing)

    protected fun inEditingScreen(): Boolean = mc.gui.screen() is OverlayEditScreen

    fun isOverOverlay(mouseX: Double, mouseY: Double): Boolean = containsPoint(mouseX, mouseY) && checkCondition()

    /** Bounds only. Use after filtering overlays by visibility. */
    internal fun containsPoint(mouseX: Double, mouseY: Double, width: Int = contentWidth(), height: Int = contentHeight()): Boolean {
        if (width <= 0 || height <= 0) return false
        val totalWidth = width * scale
        val totalHeight = height * scale

        return mouseX >= renderX && mouseX <= renderX + totalWidth && mouseY >= renderY && mouseY <= renderY + totalHeight
    }

    protected fun updateRenderPosition(width: Int, height: Int) = placeAt(width * scale, height * scale)

    // [width] and [height] on screen
    internal fun placeAt(width: Float, height: Float, screenWidth: Int = mc.window.guiScaledWidth, screenHeight: Int = mc.window.guiScaledHeight) {
        val maxX = (screenWidth - width).coerceAtLeast(0f)
        val maxY = (screenHeight - height).coerceAtLeast(0f)
        renderX = (x.coerceIn(0f, maxX) + pushX).coerceIn(0f, maxX)
        renderY = (y.coerceIn(0f, maxY) + pushY).coerceIn(0f, maxY)
    }

    // Start an actual edit at the preview position. Selecting alone must never save a temporary offset.
    internal fun beginEdit() {
        x = renderX
        y = renderY
        pushX = 0f
        pushY = 0f
    }

    internal fun resize(newScale: Float, saved: OverlayValues? = overlayData.overlays[name]) {
        scale = newScale.coerceIn(0.5f, 5f)
        saved?.scale = scale
    }

    /** Moves the saved position onto the screen, so it can't be moved off it while editing. */
    fun clampPosition() {
        updateRenderPosition(contentWidth(), contentHeight())
        x = renderX
        y = renderY
        overlayData.overlays[name]?.let {
            it.x = x
            it.y = y
            it.scale = scale
        }
    }

    companion object {
        private val POSITION_LABEL_COLOR = Color(255, 255, 255, 200).rgb
        private val SELECTED_COLOR = Color(255, 0, 0, 170).rgb
        private const val EYE_SIZE = 8f
        internal const val EYE_SPACE = EYE_SIZE + 3f
        internal const val COLLAPSED_HEIGHT = 10f
        private const val EYE_OPEN = "sbo:ui/overlay/eye.svg"
        private const val EYE_CLOSED = "sbo:ui/overlay/eye-off.svg"
        private val camelCaseBoundary = Regex("([a-z])([A-Z])")

        // "bobberOverlay" -> "Bobber"
        private fun defaultLabel(name: String): String =
            name.removeSuffix("Overlay").replace(camelCaseBoundary, "$1 $2").split(' ')
                .joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) }

        // "Diana Loot" -> "DL", a single word -> its first letters
        private fun defaultShortLabel(label: String): String {
            val words = label.split(' ').filter { it.isNotEmpty() }
            return if (words.size == 1) words[0].take(3) else words.asSequence().take(3).joinToString("") { it.take(1).uppercase() }
        }
    }
}
