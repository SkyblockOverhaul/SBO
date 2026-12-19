package net.sbo.mod.utils.overlay

import net.minecraft.ChatFormatting
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.locale.Language
import net.minecraft.network.chat.Component
import net.minecraft.util.FormattedCharSequence
import net.minecraft.world.item.ItemStack
import net.sbo.mod.SBO.mc
import net.sbo.mod.utils.render.FontMetrics
import java.util.function.BooleanSupplier

/**
 * A line of an [Overlay]. In front of the text it can draw an item [icon]: [ICON_SMALL] fits the text line, a bigger
 * one like [ICON_LARGE] makes the line taller.
 * Item icons cost more to draw than text, so only use them on a few lines.
 */
class OverlayTextLine(
    text: String,
    private var shadow: Boolean = true,
    linebreak: Boolean = true,
    var centered: Boolean = false,
    icon: ItemStack? = null,
    private var iconSize: Int = ICON_SMALL,
    /** At least this wide, so lines without a [linebreak] can be the cells of a table. */
    private val minWidth: Int = 0,
    /** Puts the text at the right end of [minWidth]. */
    private val alignRight: Boolean = false
) {
    private var measuredBy: Overlay? = null

    /** A shared line invalidates the previous reader before switching to the next overlay. */
    internal fun trackMeasurement(overlay: Overlay) {
        if (measuredBy === overlay) return
        measuredBy?.invalidateMeasurement()
        measuredBy = overlay
    }

    var text = text
        set(value) {
            if (field != value) measuredBy?.invalidateMeasurement()
            field = value
        }

    var linebreak = linebreak
        set(value) {
            if (field != value) measuredBy?.invalidateMeasurement()
            field = value
        }

    var icon = icon
        set(value) {
            val hadIcon = field != null
            if (hadIcon != (value != null)) measuredBy?.invalidateMeasurement()
            field = value
        }

    private var orderedText: FormattedCharSequence? = null
    private var orderedTextSource: String? = null
    private var orderedTextLanguage: Language? = null
    private var obfuscated = false
    private var preparedText: PreparedOverlayText? = null

    private var mouseEnterAction: (() -> Unit)? = null
    private var mouseLeaveAction: (() -> Unit)? = null
    private var hoverAction: ((drawContext: GuiGraphicsExtractor, textRenderer: Font) -> Unit)? = null
    private var clickAction: (() -> Unit)? = null
    private var isHovered: Boolean = false
    var x: Int = 0
    var y: Int = 0

    private var cachedTextWidth: Int = -1
    private var measuredFontGeneration = -1

    private val textWidth: Int
        get() {
            val currentText = text
            if (currentText.isEmpty()) return 0

            val cachedWidth = cachedTextWidth
            val generation = FontMetrics.generation
            val language = Language.getInstance()
            if (cachedWidth != -1 && generation == measuredFontGeneration &&
                currentText == orderedTextSource && language === orderedTextLanguage
            ) {
                return cachedWidth
            }

            val width = mc.font.width(getOrderedText(currentText, language))
            cachedTextWidth = width
            measuredFontGeneration = generation
            return width
        }

    private val prefixWidth: Int
        get() = if (icon != null) iconSize + GAP else 0

    /** The width of the icon and text together. */
    val width: Int
        get() = maxOf(minWidth, prefixWidth + textWidth)

    /** The height of the line including the 1px gap below it. */
    val height: Int
        get() = maxOf(mc.font.lineHeight, if (icon != null) iconSize else 0) + 1

    private var condition: BooleanSupplier? = null
    private var cachedCondition = true

    private fun getOrderedText(currentText: String, language: Language): FormattedCharSequence {
        val cachedOrderedText = orderedText

        if (cachedOrderedText != null && currentText == orderedTextSource && language === orderedTextLanguage) {
            return cachedOrderedText
        }

        val computed = Component.nullToEmpty(currentText).visualOrderText

        orderedText = computed
        orderedTextSource = currentText
        orderedTextLanguage = language
        obfuscated = currentText.contains(ChatFormatting.OBFUSCATED.toString(), ignoreCase = true)
        cachedTextWidth = -1
        preparedText = null

        return computed
    }

    fun setCondition(condition: BooleanSupplier): OverlayTextLine {
        this.condition = condition
        return this
    }

    fun checkCondition(): Boolean = cachedCondition

    fun updateCondition() {
        val condition = condition ?: return
        val visible = condition.asBoolean
        if (visible != cachedCondition) measuredBy?.invalidateMeasurement()
        cachedCondition = visible
    }

    /**
     * Executes the mouse enter action when the mouse enters the text line.
     * @param action The action to execute when the mouse enters the text line.
     */
    fun onMouseEnter(action: () -> Unit): OverlayTextLine {
        mouseEnterAction = action
        return this
    }

    /**
     * Executes the mouse leave action when the mouse leaves the text line.
     * @param action The action to execute when the mouse leaves the text line.
     */
    fun onMouseLeave(action: () -> Unit): OverlayTextLine {
        mouseLeaveAction = action
        return this
    }

    /**
     * Executes the hover action when the mouse is over the text line.
     * warning: This action is executed in the render loop,
     * so it should be lightweight to avoid performance issues.
     * @param action The action to execute when the mouse hovers over the text line.
     */
    fun onHover(action: (drawContext: GuiGraphicsExtractor, textRenderer: Font) -> Unit): OverlayTextLine {
        hoverAction = action
        return this
    }

    /**
     * Executes the click action when the text line is clicked.
     * @param action The action to execute when the text line is clicked.
     */
    fun onClick(action: () -> Unit): OverlayTextLine {
        clickAction = action
        return this
    }

    private fun hover(drawContext: GuiGraphicsExtractor, textRenderer: Font) {
        if (isHovered) hoverAction?.invoke(drawContext, textRenderer)
    }

    fun lineClicked(mouseX: Double, mouseY: Double, x: Float, y: Float, scale: Float) {
        if (text.isEmpty() || clickAction == null) return
        if (isMouseOver(mouseX, mouseY, x, y, scale)) {
            clickAction?.invoke()
        }
    }

    private fun isMouseOver(mouseX: Double, mouseY: Double, x: Float, y: Float, scale: Float): Boolean {
        val lineWidth = width * scale
        val lineHeight = height * scale - 1

        return mouseX >= x && mouseX <= x + lineWidth && mouseY >= y && mouseY <= y + lineHeight
    }

    internal fun hasMouseInteraction(): Boolean =
        mouseEnterAction != null || mouseLeaveAction != null || hoverAction != null

    internal fun updateMouseInteraction(mouseX: Double, mouseY: Double, x: Float, y: Float, textRenderer: Font, scale: Float, drawContext: GuiGraphicsExtractor): Boolean {
        if (text.isEmpty() || !hasMouseInteraction()) return false
        val wasHovered = isHovered
        val isNowHovered = isMouseOver(mouseX, mouseY, x, y, scale)
        isHovered = isNowHovered

        val action = if (isNowHovered != wasHovered) {
            if (isNowHovered) mouseEnterAction else mouseLeaveAction
        } else {
            null
        }
        action?.invoke()

        if (isNowHovered) {
            hover(drawContext, textRenderer)
        }
        return action != null
    }

    fun draw(drawContext: GuiGraphicsExtractor, x: Int, y: Int, textRenderer: Font) =
        draw(drawContext, x, y, textRenderer, null)

    internal fun draw(drawContext: GuiGraphicsExtractor, x: Int, y: Int, textRenderer: Font, textBatch: OverlayTextBatch?) {
        if (text.isEmpty() && icon == null) return

        this.x = x
        this.y = y
        val lineHeight = height

        // Everything is centered vertically in the line, which is taller than the text with a large icon
        var currentX = if (alignRight) x + width - prefixWidth - textWidth else x
        icon?.let { stack ->
            textBatch?.flush()
            drawIcon(drawContext, stack, currentX, y + (lineHeight - 1 - iconSize) / 2)
            currentX += iconSize + GAP
        }
        if (text.isNotEmpty()) {
            val ordered = getOrderedText(text, Language.getInstance())
            val textY = y + (lineHeight - 1 - textRenderer.lineHeight) / 2
            if (textBatch == null || obfuscated) {
                textBatch?.flush()
                drawContext.text(textRenderer, ordered, currentX, textY, -1, shadow)
            } else {
                val generation = FontMetrics.generation
                var prepared = preparedText
                if (prepared == null || prepared.font !== textRenderer || prepared.fontGeneration != generation ||
                    prepared.x != currentX || prepared.y != textY || prepared.shadow != shadow
                ) {
                    prepared = PreparedOverlayText(textRenderer, generation, ordered, currentX, textY, shadow)
                    preparedText = prepared
                }
                textBatch.add(prepared)
            }
        }
    }

    // Items are 16px, scaled down to the icon size
    private fun drawIcon(drawContext: GuiGraphicsExtractor, stack: ItemStack, x: Int, y: Int) {
        val scale = iconSize / 16f
        drawContext.pose().pushMatrix()
        drawContext.pose().translate(x.toFloat(), y.toFloat())
        drawContext.pose().scale(scale, scale)
        drawContext.item(stack, 0, 0)
        drawContext.pose().popMatrix()
    }

    companion object {
        const val ICON_SMALL = 8
        const val ICON_LARGE = 16
        private const val GAP = 2
    }
}
