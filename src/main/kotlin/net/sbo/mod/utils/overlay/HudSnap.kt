package net.sbo.mod.utils.overlay

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Computes axis snapping for the standalone SBO HUD editor when Tapestry is not installed.
 * Aligns edges or centers to screen lines and neighboring overlays before falling back to the center-origin grid.
 */
object HudSnap {
    const val GRID = 10f
    const val SNAP_PX = 4f

    data class Snapped(val start: Float, val guide: Float?)
    data class Span(val start: Float, val size: Float)

    fun snap(start: Float, size: Float, screen: Float, others: List<Span>, snap: Boolean, grid: Boolean): Snapped {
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

    fun touches(line: Float, start: Float, size: Float): Boolean =
        floatArrayOf(0f, size / 2f, size).any { abs(start + it - line) < 0.01f }

    fun gridLines(screen: Int): List<Int> {
        val middle = screen / 2
        val step = GRID.toInt()
        return (middle % step until screen step step).toList()
    }
}
