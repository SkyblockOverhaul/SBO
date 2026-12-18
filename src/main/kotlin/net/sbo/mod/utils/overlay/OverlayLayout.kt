package net.sbo.mod.utils.overlay

import kotlin.math.ceil
import kotlin.math.floor

internal data class HudBounds(val x: Float, val y: Float, val width: Float, val height: Float) {
    val right get() = x + width
    val bottom get() = y + height

    fun intersects(other: HudBounds) =
        x < other.right && other.x < right && y < other.bottom && other.y < bottom
}

// ChatComponent scales its pose, then translates it four pixels and pads the line background.
internal fun chatBounds(screenHeight: Int, width: Int, scale: Float, rows: Int, lineHeight: Int): HudBounds? {
    if (rows <= 0 || scale <= 0f) return null
    val bottom = floor((screenHeight - 40) / scale)
    val height = rows * lineHeight
    return HudBounds(0f, (bottom - height) * scale, (ceil(width / scale) + 12) * scale, height * scale)
}

private const val GAP = 2f

/** A nearest free position touches a screen or obstacle edge on each axis that changes. */
internal fun HudBounds.nearestFree(maxRight: Float, maxBottom: Float, placed: List<HudBounds>): HudBounds? {
    if (placed.none { intersects(it) }) return this
    val xs = listOf(x, 0f, maxRight - width) + placed.flatMap { listOf(it.x - width - GAP, it.right + GAP) }
    val ys = listOf(y, 0f, maxBottom - height) + placed.flatMap { listOf(it.y - height - GAP, it.bottom + GAP) }
    var best: HudBounds? = null
    var bestDistance = Float.MAX_VALUE
    for (left in xs) {
        if (left < 0f || left + width > maxRight) continue
        for (top in ys) {
            if (top < 0f || top + height > maxBottom) continue
            val distance = (left - x) * (left - x) + (top - y) * (top - y)
            if (distance >= bestDistance) continue
            val candidate = copy(x = left, y = top)
            if (placed.none { candidate.intersects(it) }) {
                bestDistance = distance
                best = candidate
            }
        }
    }
    return best
}

/** Keep all overlays outside the visible rows fixed. Give chat priority if no fully clear spot exists. */
internal fun positionForChat(bases: List<HudBounds>, chat: HudBounds, width: Float, height: Float): List<HudBounds> {
    val placed = bases.filterNotTo(mutableListOf(chat)) { chat.intersects(it) }
    // Don't relocate a short overlay below the last line onto the input field.
    val input = HudBounds(0f, height - 16f, width, 16f)
    placed.add(input)
    return bases.map { base ->
        if (!chat.intersects(base)) return@map base
        val target = base.nearestFree(width, height, placed)
            ?: base.nearestFree(width, height, listOf(chat, input))
            ?: base.nearestFree(width, height, listOf(chat))
            ?: base
        placed.add(target)
        target
    }
}

internal fun HudBounds.withEye(left: Boolean): HudBounds = copy(
    x = if (left) x - HudElement.EYE_SPACE else x,
    width = width + HudElement.EYE_SPACE,
    height = maxOf(height, HudElement.COLLAPSED_HEIGHT)
)
