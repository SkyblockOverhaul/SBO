package net.sbo.mod.utils.overlay

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Where a HUD element dragged in /sboguis comes to rest on one axis. Its start, center or end is pulled onto a line
 * that is near: an edge or the center of the screen or of another element. Without one near it goes onto the grid,
 * which is counted out from the center of the screen so that is always on it.
 */
object HudSnap {
    /** Spacing of the grid in GUI px. */
    const val GRID = 10f
    /** How near the element has to come to a line before it is pulled onto it, in GUI px. */
    const val SNAP_PX = 4f

    /** @property guide The line it is held to, null when it is on the grid or free. */
    data class Snapped(val start: Float, val guide: Float?)

    /** An element on one axis: where it starts and how long it is. */
    data class Span(val start: Float, val size: Float)

    /**
     * @param start Where the dragged element would start without snapping.
     * @param size Its size on this axis.
     * @param screen The size of the screen on this axis.
     * @param others The other shown elements on this axis.
     */
    fun snap(start: Float, size: Float, screen: Float, others: List<Span>, snap: Boolean, grid: Boolean): Snapped {
        // A whole px like the center cross drawn in the editor, else half a px off it on odd sizes
        val middle = floor(screen / 2f)
        if (snap) {
            val lines = buildList {
                add(0f)
                add(middle)
                add(screen)
                for (other in others) {
                    add(other.start)
                    add(other.start + other.size / 2f)
                    add(other.start + other.size)
                }
            }
            var best = SNAP_PX
            var snapped: Snapped? = null
            for (line in lines) {
                for (offset in floatArrayOf(0f, size / 2f, size)) {
                    val distance = abs(line - (start + offset))
                    // The first of two equally near lines wins, the screen before the elements
                    if (distance < best) {
                        best = distance
                        snapped = Snapped(line - offset, line)
                    }
                }
            }
            if (snapped != null) return snapped
        }
        if (grid) return Snapped(middle + ((start - middle) / GRID).roundToInt() * GRID, null)
        return Snapped(start, null)
    }

    /** If the start, center or end of an element from [start] with [size] is on [line]. */
    fun touches(line: Float, start: Float, size: Float): Boolean =
        floatArrayOf(0f, size / 2f, size).any { abs(start + it - line) < 0.01f }

    /** The positions of the grid lines on an axis of the screen with [screen] size. */
    fun gridLines(screen: Int): List<Int> {
        val middle = screen / 2
        val step = GRID.toInt()
        return (middle % step until screen step step).toList()
    }
}
