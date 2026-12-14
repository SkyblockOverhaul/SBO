package net.sbo.mod.guis.look

import net.sbo.weaveui.core.dom.Element
import net.sbo.weaveui.core.dom.Ref
import net.sbo.weaveui.core.dsl.ComponentScope
import kotlin.math.abs

class Fit(val ref: Ref<Element?>, val style: String?)

/** The last fit scale of a window and the screen size it was measured on. */
private class LastFit(val width: Float, val height: Float, val scale: Float)

/** Last fit scale per window key. A window that opens again starts at it, so its first frame is not too large. */
private val lastFits = HashMap<String, LastFit>()

/**
 * Never scrolls: a screen too small for the window scales it down as a whole. Polled, there is no resize event.
 *
 * [key] names the window. It starts at the scale it had the last time on the same screen size. Without that it would
 * show at full size until the first poll and then shrink, for example when going back to it with Escape.
 */
fun ComponentScope.useFitScale(key: String): Fit {
    val ref = useElementRef()
    val doc = useDocument()
    var scale by useStateLazy {
        val last = lastFits[key]
        val unknownScreen = doc.viewportWidth == 0f
        if (last != null && (unknownScreen || (doc.viewportWidth == last.width && doc.viewportHeight == last.height))) last.scale else 1f
    }
    useInterval(100) {
        val box = ref.current?.box ?: return@useInterval
        if (box.width <= 0f || box.height <= 0f) return@useInterval
        val next = minOf(1f, doc.viewportWidth * 0.96f / box.width, doc.viewportHeight * 0.96f / box.height)
        if (abs(next - scale) > 0.005f) scale = next
        val last = lastFits[key]
        if (last == null || last.scale != scale || last.width != doc.viewportWidth || last.height != doc.viewportHeight) {
            lastFits[key] = LastFit(doc.viewportWidth, doc.viewportHeight, scale)
        }
    }
    return Fit(ref, if (scale < 1f) "transform: scale($scale)" else null)
}
