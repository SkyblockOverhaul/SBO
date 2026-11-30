package net.sbo.mod.test

import net.minecraft.core.Direction
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.sbo.mod.diana.burrows.OpenBurrowFaces
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.random.Random

class OpenBurrowFacesTest {
    private val block = AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)

    private fun hits(box: AABB, eye: Vec3, p: Vec3) = box.contains(eye) || box.clip(eye, p).isPresent

    /** Whether p is in the flat convex part, and the distance to its nearest edge. */
    private fun inside(part: List<Vec3>, p: Vec3, normal: Vec3): Double {
        var least = Double.MAX_VALUE
        for (i in part.indices) {
            val a = part[i]
            val b = part[(i + 1) % part.size]
            val edge = b.subtract(a)
            if (edge.length() < 1e-9) continue
            least = minOf(least, edge.cross(p.subtract(a)).dot(normal) / edge.length())
        }
        return least
    }

    @Test
    fun matchesRaycasts() {
        val random = Random(7)
        var points = 0
        var wrong = 0
        var overlaps = 0
        var withMob = 0
        var open = 0
        repeat(3000) {
            val eye = Vec3(random.nextDouble(-3.5, 4.5), random.nextDouble(1.2, 3.2), random.nextDouble(-3.5, 4.5))
            val mobs = List(random.nextInt(1, 3)) {
                val x = random.nextDouble(-1.0, 2.0)
                val y = if (random.nextBoolean()) 1.0 else random.nextDouble(0.6, 1.6)
                val z = random.nextDouble(-1.0, 2.0)
                val w = random.nextDouble(0.2, 0.4)
                AABB(x - w, y, z - w, x + w, y + random.nextDouble(0.5, 2.0), z + w)
            }
            val blockers = mutableListOf<AABB>()
            for (x in -3..3) for (y in -1..2) for (z in -3..3) {
                if (x == 0 && y == 0 && z == 0) continue
                if (random.nextDouble() > if (y <= 0) 0.8 else 0.05) continue
                val box = AABB(x.toDouble(), y.toDouble(), z.toDouble(), x + 1.0, y + if (random.nextInt(6) == 0) 0.5 else 1.0, z + 1.0)
                if (box.contains(eye)) continue
                if (random.nextInt(4) == 0) blockers.add(box)
            }
            val parts = OpenBurrowFaces.openParts(block, eye, mobs) { blockers } ?: return@repeat
            withMob++

            for (direction in Direction.entries) {
                val normal = direction.unitVec3
                val center = Vec3(0.5, 0.5, 0.5).add(normal.scale(0.5))
                if (eye.subtract(center).dot(normal) <= 0.002) continue
                val faceParts = parts.filter { part -> part.all { abs(it.subtract(center).dot(normal)) < 1e-9 } }
                repeat(40) {
                    var p = Vec3(random.nextDouble(), random.nextDouble(), random.nextDouble())
                    p = p.with(direction.axis, center.get(direction.axis))
                    val just = p.add(normal.scale(1e-6))
                    val mobHit = mobs.any { hits(it, eye, just) }
                    val truth = !mobHit && blockers.none { hits(it, eye, just) }
                    val distances = faceParts.map { inside(it, p, normal) }
                    val found = distances.any { it > 0 }
                    points++
                    if (found) open++
                    if (distances.count { it > 1e-6 } > 1) overlaps++
                    if (truth != found && distances.none { abs(it) < 0.01 }) wrong++
                }
            }
        }
        assertTrue(withMob > 500 && points > 50000 && open > 5000)
        assertEquals(0, overlaps)
        assertTrue(wrong <= points / 1000, "wrong $wrong of $points")
    }

    @Test
    fun noMobInTheWayKeepsTheNormalBox() {
        assertNull(OpenBurrowFaces.openParts(block, Vec3(0.5, 3.0, 2.5), listOf(AABB(3.0, 1.0, -3.0, 3.6, 2.0, -2.4))) { error("looked up") })
    }

    @Test
    fun mobAroundTheEyeLeavesNothing() {
        assertEquals(emptyList<List<Vec3>>(), OpenBurrowFaces.openParts(block, Vec3(0.5, 2.6, 0.5), listOf(AABB(0.2, 1.0, 0.2, 0.8, 3.0, 0.8))) { error("looked up") })
    }
}
