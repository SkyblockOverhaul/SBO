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

    private val pointOrder = Comparator<Point> { a, b ->
        val u = a.u.compareTo(b.u)
        if (u != 0) u else a.v.compareTo(b.v)
    }

    fun hull(points: List<Point>): List<Point> {
        if (points.size < 2) return emptyList()
        val sorted = points.sortedWith(pointOrder)
        val hull = ArrayList<Point>(sorted.size + 1)
        fun appendChain(indices: IntProgression) {
            val start = hull.size
            for (i in indices) {
                val p = sorted[i]
                while (hull.size >= start + 2 && side(hull[hull.size - 2], hull.last(), p) <= 0) hull.removeAt(hull.lastIndex)
                hull.add(p)
            }
            hull.removeAt(hull.lastIndex)
        }
        appendChain(sorted.indices)
        appendChain(sorted.indices.reversed())
        return hull
    }

    private fun area(polygon: List<Point>): Double {
        var sum = 0.0
        for (i in 1 until polygon.size - 1) sum += side(polygon[0], polygon[i], polygon[i + 1])
        return abs(sum) / 2
    }

    /** Clip to the left half-plane, optionally collecting the other half in the same traversal. */
    private fun clip(polygon: List<Point>, a: Point, b: Point, outside: MutableList<Point>? = null): List<Point> {
        val result = mutableListOf<Point>()
        for (i in polygon.indices) {
            val p = polygon[i]
            val q = polygon[(i + 1) % polygon.size]
            val sideP = side(a, b, p)
            val sideQ = side(a, b, q)
            if (sideP >= 0) result.add(p)
            if (sideP <= 0) outside?.add(p)
            if (sideP > 0 && sideQ < 0 || sideP < 0 && sideQ > 0) {
                val t = sideP / (sideP - sideQ)
                val crossing = Point(p.u + (q.u - p.u) * t, p.v + (q.v - p.v) * t)
                result.add(crossing)
                outside?.add(crossing)
            }
        }
        return result
    }

    private fun intersect(polygon: List<Point>, other: List<Point>): List<Point> {
        var rest = polygon
        for (i in other.indices) {
            rest = clip(rest, other[i], other[(i + 1) % other.size])
            if (rest.isEmpty()) break
        }
        return rest
    }

    fun subtract(polygon: List<Point>, hole: List<Point>): List<List<Point>> {
        val result = mutableListOf<List<Point>>()
        var rest = polygon
        for (i in hole.indices) {
            val a = hole[i]
            val b = hole[(i + 1) % hole.size]
            val outside = mutableListOf<Point>()
            rest = clip(rest, a, b, outside)
            if (rest.isEmpty()) return listOf(polygon)
            if (area(outside) > MIN_AREA) result.add(outside)
        }
        return if (area(rest) <= MIN_AREA) listOf(polygon) else result
    }
}
