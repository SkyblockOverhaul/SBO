package net.sbo.mod.guis.look

import net.sbo.mod.SBO.mc
import net.sbo.weaveui.core.dsl.ComponentScope

/**
 * The scale of a window that covers the whole screen, instead of [useSboScale]. It is the picked size, or a smaller one
 * where [minWidth] x [minHeight] would not fit, so popups shrink with the window. Polled, there is no resize event.
 *
 * @return the height of the screen in px of the window
 */
fun ComponentScope.useFullscreen(minWidth: Float, minHeight: Float): Float {
    fun screen() = mc.window.width.toFloat() to mc.window.height.toFloat()
    var size by useStateLazy { screen() }
    useInterval(100) { size = screen() }
    val (width, height) = size
    val picked = UiScale.resolve(null) ?: mc.window.guiScale.toFloat()
    val scale = minOf(picked, width / minWidth, height / minHeight).coerceAtLeast(MIN_SCALE)
    useScreenScale(scale)
    return height / scale
}

private const val MIN_SCALE = 0.5f
