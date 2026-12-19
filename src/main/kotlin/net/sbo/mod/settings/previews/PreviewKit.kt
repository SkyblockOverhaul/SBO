package net.sbo.mod.settings.previews

import net.sbo.mod.SBO.mc
import net.sbo.mod.customizer.gui.legacyText
import net.sbo.weaveui.core.dsl.ComponentScope
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.fabric.text

/** How often a preview reads its settings again. */
internal const val PREVIEW_REFRESH_MS = 50L

/**
 * The value of [read], read again every [PREVIEW_REFRESH_MS]. The settings screen is not drawn again while a slider
 * moves or text is typed. So a preview looks for changes itself and only draws again when the value changed.
 * A draw for another reason, like a click in the preview, reads the value fresh.
 */
internal fun <T> ComponentScope.useLive(read: () -> T): T {
    val shown = useRef<T?>(null)
    val redraw = useForceUpdate()
    useInterval(PREVIEW_REFRESH_MS) { if (read() != shown.current) redraw() }
    return read().also { shown.current = it }
}

/** [rgb] as a CSS color with [alpha] from 0 to 1. */
internal fun cssColor(rgb: Int, alpha: Float = 1f): String =
    "rgba(${rgb shr 16 and 0xFF}, ${rgb shr 8 and 0xFF}, ${rgb and 0xFF}, ${alpha.coerceIn(0f, 1f)})"

/** [width] in screen pixels as CSS pixels of the settings screen. Lines in game are as thick as this. */
internal fun screenPixels(width: Number): Float = width.toFloat() / mc.window.guiScale.toFloat()

/** A line of game text with § codes, in the Minecraft font. */
internal fun NodeBuilder.gameLine(line: String, className: String? = null, style: String? = null) {
    div(className = if (className == null) "sp-game" else "sp-game $className", style = style) { text(legacyText(line), className = null) }
}

/** The sky every preview stands on, with grass at the bottom for models that stand on it ([ground]). */
internal fun NodeBuilder.stage(className: String, ground: Boolean = true, children: NodeBuilder.() -> Unit) {
    div(className = "sp-stage $className") {
        if (ground) div(className = "sp-ground")
        children()
    }
}
