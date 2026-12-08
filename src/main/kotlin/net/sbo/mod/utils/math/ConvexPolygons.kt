@file:CommonCode

package net.sbo.mod.utils.math

import net.sbo.mod.utils.events.annotations.CommonCode
import kotlin.math.abs

/** Clipping and subtraction of convex polygons with counterclockwise vertices. */
internal object ConvexPolygons {
    private const val MIN_AREA = 1.0e-4

    class Point(val u: Double, val v: Double)

    fun overlaps(polygon: List<Point>, other: List<Point>): Boolean = area(intersect(polygon, other)) > MIN_AREA

    private fun side(a: Point, b: Point, p: Point): Double = (b.u - a.u) * (p.v - a.v) - (b.v - a.v) * (p.u - a.u)

    fun hull(points: List<Point>): List<Point> {
        val sorted = points.sortedWith(compareBy({ it.u }, { it.v }))
        fun chain(ordered: List<Point>): List<Point> {
            val chain = mutableListOf<Point>()
            for (p in ordered) {
                while (chain.size >= 2 && side(chain[chain.size - 2], chain.last(), p) <= 0) chain.removeLast()
                chain.add(p)
            }
            return chain.dropLast(1)
        }
        return chain(sorted) + chain(sorted.reversed())
    }

    private fun area(polygon: List<Point>): Double {
        var sum = 0.0
        for (i in 1 until polygon.size - 1) sum += side(polygon[0], polygon[i], polygon[i + 1])
        return abs(sum) / 2
    }

    /** The part of the polygon left of the line from a to b, or right of it. */
    private fun clip(polygon: List<Point>, a: Point, b: Point, left: Boolean): List<Point> {
        val result = mutableListOf<Point>()
        for (i in polygon.indices) {
            val p = polygon[i]
            val q = polygon[(i + 1) % polygon.size]
            val sideP = if (left) side(a, b, p) else -side(a, b, p)
            val sideQ = if (left) side(a, b, q) else -side(a, b, q)
            if (sideP >= 0) result.add(p)
            if (sideP > 0 && sideQ < 0 || sideP < 0 && sideQ > 0) {
                val t = sideP / (sideP - sideQ)
                result.add(Point(p.u + (q.u - p.u) * t, p.v + (q.v - p.v) * t))
            }
        }
        return result
    }

    private fun intersect(polygon: List<Point>, other: List<Point>): List<Point> {
        var rest = polygon
        for (i in other.indices) rest = clip(rest, other[i], other[(i + 1) % other.size], true)
        return rest
    }

    fun subtract(polygon: List<Point>, hole: List<Point>): List<List<Point>> {
        if (area(intersect(polygon, hole)) <= MIN_AREA) return listOf(polygon)

        val result = mutableListOf<List<Point>>()
        var rest = polygon
        for (i in hole.indices) {
            val a = hole[i]
            val b = hole[(i + 1) % hole.size]
            val outside = clip(rest, a, b, false)
            if (area(outside) > MIN_AREA) result.add(outside)
            rest = clip(rest, a, b, true)
        }
        return result
    }
}
