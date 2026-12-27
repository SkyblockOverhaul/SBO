package net.sbo.mod.utils.overlay

import net.minecraft.client.gui.GuiGraphicsExtractor
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.fabric.WeaveUIHud

/**
 * The box from the HUD editor behind a text line overlay. One WeaveUI element without content.
 * It is built again only when its size or CSS changes, drawing replays its commands.
 */
internal class OverlayBox {
    private var hud: WeaveUIHud? = null
    private var width = 0
    private var height = 0
    private var css = ""

    fun draw(context: GuiGraphicsExtractor, x: Float, y: Float, scale: Float, width: Int, height: Int, css: String) {
        val current = hud
        val hud = current ?: WeaveUIHud().also { hud = it }
        if (current == null || width != this.width || height != this.height || css != this.css) {
            this.width = width
            this.height = height
            this.css = css
            hud.render { div(style = "width: ${width}px; height: ${height}px; $css", key = css) }
        }
        hud.draw(context, x, y, scale)
    }

    fun release() {
        hud?.unmount()
        hud = null
    }
}
