package net.sbo.mod.utils.overlay

import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.sbo.weaveui.core.FrameStats
import net.sbo.weaveui.core.dom.Element
import net.sbo.weaveui.fabric.font.FontManager
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.fabric.WeaveUIHud
import net.sbo.mod.SBO.mc
import net.sbo.mod.settings.categories.Trackers.TrackerLook
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.render.RenderUtils2D
import java.util.function.BooleanSupplier
import kotlin.math.ceil

/**
 * An overlay built with WeaveUI (tags + CSS) instead of text lines, moved and scaled in /sboguis like the others.
 * Call [setContent] whenever the shown data changes; drawing reuses the last content every frame, so it stays cheap.
 * It gets no mouse input of its own. In the [allowedScreens], [onClick] runs for a click on it (or on one element of it),
 * [onElementClick] and [tooltip] for the element with an id under the mouse.
 * With a [tracker] its box takes the look settings and the style from the HUD editor, see [boxStyle].
 */
class WeaveUIOverlay(
    name: String,
    x: Float,
    y: Float,
    scale: Float = 1.0f,
    allowedScreens: List<(screen: Screen?) -> Boolean> = listOf(CHAT_SCREEN_FILTER),
    private val stylesheets: List<String> = emptyList(),
    internal val tracker: TrackerLook? = null
) : HudElement(name, x, y, scale, allowedScreens) {
    // Made on first draw, WeaveUI documents can't be made while the game is still starting
    private var hud: WeaveUIHud? = null
    internal val editorBox: Element?
        get() {
            val wrapper = hud?.root?.document?.body?.children?.firstOrNull() as? Element ?: return null
            return wrapper.children.singleOrNull() as? Element
        }

    private var content: (NodeBuilder.() -> Unit)? = null
    private var contentChanged = false

    private var clickAction: (() -> Unit)? = null
    private var clickTarget: String? = null
    private var elementClick: ((id: String) -> Unit)? = null
    private var tooltip: ((id: String) -> String?)? = null

    /** Runs [action] for a click on the element matching [selector] (CSS), or anywhere on the overlay without one. */
    fun onClick(selector: String? = null, action: () -> Unit) {
        clickTarget = selector
        clickAction = action
    }

    /** Runs [action] with the id of the clicked element (the innermost one with an id), not for clicks outside one. */
    fun onElementClick(action: (id: String) -> Unit) {
        elementClick = action
    }

    /** Shows the text [text] gives for the hovered element (the innermost one with an id) as a tooltip, none for null. */
    fun tooltip(text: (id: String) -> String?) {
        tooltip = text
    }

    fun setCondition(condition: BooleanSupplier): WeaveUIOverlay {
        this.condition = condition
        return this
    }

    fun setExtraCondition(condition: BooleanSupplier): WeaveUIOverlay {
        this.extraCondition = condition
        return this
    }

    fun setContent(content: NodeBuilder.() -> Unit) {
        this.content = content
        contentChanged = true
    }

    override fun restyled() {
        contentChanged = content != null
    }

    /** The inline style of the outer box: the [base] of the settings, then the HUD editor, which wins. Key the box on [style] too. */
    internal fun boxStyle(base: String?): String? {
        val edited = style?.box ?: return base
        return if (base == null) edited else "$base; $edited"
    }

    private var measuredWidth = 0
    private var measuredHeight = 0

    override fun contentWidth(): Int = measuredWidth
    override fun contentHeight(): Int = measuredHeight

    // Mirror WeaveUIHud.draw's viewport and font scale only when layout changed. The HUD's
    // public width and height aren't updated until draw, too late for collision detection.
    internal fun prepareLayout() {
        val content = content ?: return
        val hud = hud ?: WeaveUIHud(stylesheets).also { hud = it }
        val window = mc.window
        val resolution = (window.guiScale.coerceAtLeast(1) * scale).coerceIn(0.25f, 16f)
        val width = window.width / resolution
        val height = window.height / resolution
        val document = hud.root.document
        if (!contentChanged && !document.layoutDirty && document.resolution == resolution &&
            document.viewportWidth == width && document.viewportHeight == height
        ) return

        if (contentChanged) {
            hud.render(content)
            contentChanged = false
        }
        val previousScale = FontManager.activeScale
        try {
            FontManager.activeScale = resolution
            document.resolution = resolution
            FrameStats.uncounted { hud.root.frame(width, height) }
            // WeaveUIHud wraps the provided nodes in a single div.
            val box = (document.body.children.firstOrNull() as? Element)?.getBoundingClientRect()
            measuredWidth = ceil(box?.width ?: 0f).toInt()
            measuredHeight = ceil(box?.height ?: 0f).toInt()
        } finally {
            FontManager.activeScale = previousScale
        }
    }

    override fun overlayClicked(mouseX: Double, mouseY: Double) {
        if (!World.isInSkyblock()) return
        if (!allowedScreens.any { it(mc.gui.screen()) }) return
        if (!isOverOverlay(mouseX, mouseY)) return
        elementClick?.let { click -> idAt(mouseX, mouseY)?.let(click) }
        val action = clickAction ?: return
        val target = clickTarget ?: return action()
        val rect = hud?.bounds(target) ?: return
        val x = renderX + rect.x * scale
        val y = renderY + rect.y * scale
        if (mouseX >= x && mouseX <= x + rect.width * scale && mouseY >= y && mouseY <= y + rect.height * scale) action()
    }

    override fun render(drawContext: GuiGraphicsExtractor, mouseX: Double, mouseY: Double) {
        if (!checkCondition()) return
        prepareLayout()
        val hud = hud ?: return
        updateRenderPosition(contentWidth(), contentHeight())
        val guiScale = mc.window.guiScale
        hud.draw(drawContext, snapToPixel(renderX, guiScale), snapToPixel(renderY, guiScale), scale)
        measuredWidth = ceil(hud.width).toInt()
        measuredHeight = ceil(hud.height).toInt()

        if (!inEditingScreen()) drawTooltip(drawContext, mouseX, mouseY)
    }

    private fun drawTooltip(drawContext: GuiGraphicsExtractor, mouseX: Double, mouseY: Double) {
        val tooltip = tooltip ?: return
        if (!allowedScreens.any { it(mc.gui.screen()) } || !isOverOverlay(mouseX, mouseY)) return
        val text = idAt(mouseX, mouseY)?.let(tooltip) ?: return
        RenderUtils2D.drawHoveringString(drawContext, text, mouseX, mouseY, mc.font)
    }

    // The id of the innermost element with one at that GUI position, from the last drawn frame
    private fun idAt(mouseX: Double, mouseY: Double): String? {
        val hud = hud ?: return null
        // The content is drawn from the top left of the document, at the overlay's scale
        var element: Element? = hud.root.painter.hitTest(((mouseX - renderX) / scale).toFloat(), ((mouseY - renderY) / scale).toFloat())
        while (element != null) {
            element.id?.let { return it }
            element = element.parent
        }
        return null
    }
}
