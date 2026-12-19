package net.sbo.mod.test

import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3
import net.sbo.mod.qol.PortalBlocker
import net.sbo.mod.qol.PortalBlocker.Movement
import net.sbo.mod.qol.PortalBlocker.clipSpiderMovement
import net.sbo.mod.qol.PortalBlockerDebug
import net.sbo.mod.qol.RiftAccessBlocker
import net.sbo.mod.settings.categories.Tools.HubPortal
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import java.awt.geom.Rectangle2D
import kotlin.math.cos
import kotlin.math.sin

class PortalBlockerTest {
    private fun filterSpiderInput(block: BlockPos, yaw: Float, forward: Float, sideways: Float) =
        PortalBlocker.filterSpiderInput(Vec3.atBottomCenterOf(block), yaw, forward, sideways)

    @Test
    fun `one debug block has eight orange neighbors and a red center`() {
        val cells = PortalBlockerDebug.highlights(listOf(BlockPos.ZERO), 1)
        assertEquals(9, cells.size)
        for (x in -1..1) for (z in -1..1) {
            val expected = if (x == 0 && z == 0) PortalBlockerDebug.red else PortalBlockerDebug.orange
            assertEquals(expected, cells[BlockPos(x, 0, z)])
        }
    }

    @Test
    fun `the real portal maps keep adjacent cores red and limit the orange band`() {
        val spider = PortalBlockerDebug.highlights(PortalBlocker.spiderBlocks(), PortalBlocker.CLEARANCE)
        assertEquals(19, spider.values.count { it == PortalBlockerDebug.red })
        assertEquals(PortalBlockerDebug.red, spider[BlockPos(-147, 74, -188)])
        val extra = BlockPos(-141, 75, 183)
        assertEquals(PortalBlockerDebug.red, spider[extra])
        assertEquals(PortalBlockerDebug.orange, spider[extra.south()])
        assertNull(spider[extra.south(2)])
        assertNull(spider[BlockPos(-143, 74, -184)])
        assertEquals(PortalBlockerDebug.orange, spider[BlockPos(-145, 74, -191)])
        assertNull(spider[BlockPos(-145, 74, -192)])
        val rift = PortalBlockerDebug.highlights(RiftAccessBlocker.portalBlocks(), RiftAccessBlocker.LOOK_AHEAD.toInt())
        assertEquals(9, rift.values.count { it == PortalBlockerDebug.red })
        assertEquals(PortalBlockerDebug.orange, rift[BlockPos(44, 118, 93)])
        assertNull(rift[BlockPos(44, 118, 92)])
    }

    @Test
    fun `the relocated block stops an incoming sprint at positive Z`() {
        val pos = Vec3(-140.5, 75.0, 185.5)
        assertEquals(Movement(0f, 0f), PortalBlocker.filterSpiderInput(pos, 180f, 1f, 0f))
        assertNull(PortalBlocker.filterSpiderInput(pos, 180f, -1f, 0f))
        val sprint = Vec3(0.0, -0.1, -0.8)
        assertEquals(Vec3(0.0, -0.1, 0.0), clipSpiderMovement(pos.x, pos.y, pos.z, sprint))
    }

    @Test
    fun `direct rear approaches brake before the perimeter even after releasing the keys`() {
        val rear = Vec3(-144.5, 74.0, -192.5)
        assertEquals(Movement(0f, 0f), PortalBlocker.filterSpiderInput(rear, 0f, 1f, 0f))
        assertNull(PortalBlocker.filterSpiderInput(rear, 0f, -1f, 0f))
        assertNull(PortalBlocker.filterSpiderInput(rear, 0f, 0f, 1f))
        val sprint = Vec3(0.0, 0.42, 0.9)
        val clipped = clipSpiderMovement(rear.x, rear.y, rear.z, sprint)
        assertEquals(0.6, clipped.z, 1e-8)
        assertEquals(sprint.y, clipped.y)
        val walk = Vec3(0.0, 0.0, 0.2)
        assertSame(walk, clipSpiderMovement(rear.x, rear.y, rear.z, walk))
    }

    @Test
    fun `every step from outside the orange band into it is filtered on both ground levels`() {
        val cells = PortalBlockerDebug.highlights(PortalBlocker.spiderBlocks(), PortalBlocker.CLEARANCE)
        for ((target, color) in cells) {
            if (color != PortalBlockerDebug.orange) continue
            for (dx in -1..1) for (dz in -1..1) {
                val start = target.offset(-dx, 0, -dz)
                if (start in cells) continue
                for (ground in listOf(start, start.above())) {
                    // At yaw zero, forward increases Z and left increases X.
                    val filtered = filterSpiderInput(ground, 0f, dz.toFloat(), dx.toFloat())
                    assertNotNull(filtered, "Unblocked step from $ground toward $target")
                    val safe = ground.offset(filtered!!.sideways.toInt(), 0, filtered.forward.toInt())
                    assertNull(cells[BlockPos(safe.x, target.y, safe.z)], "Still entered the band from $ground")
                    assertNull(filterSpiderInput(ground, 0f, -dz.toFloat(), -dx.toFloat()), "Blocked retreat from $ground")
                }
            }
        }
    }

    @Test
    fun `the rear grass and both sides of the arch stop inward input`() {
        // F3 Block positions from the walk around the arch, with yaw toward the pad.
        val approaches = listOf(
            BlockPos(-144, 74, -192) to 0f,
            BlockPos(-145, 74, -191) to 0f,
            BlockPos(-147, 74, -191) to -45f,
            BlockPos(-148, 74, -190) to -45f,
            BlockPos(-149, 74, -189) to -45f,
            BlockPos(-150, 74, -187) to -90f,
            BlockPos(-150, 74, -185) to -135f,
            BlockPos(-142, 75, -188) to 90f,
            BlockPos(-143, 74, -192) to 45f,
        )
        for ((block, yaw) in approaches) {
            assertEquals(Movement(0f, 0f), filterSpiderInput(block, yaw, 1f, 0f), block.toString())
            assertNull(filterSpiderInput(block, yaw, -1f, 0f), block.toString())
        }
    }

    @Test
    fun `the dirt approach stops forward backward and strafe entries before the front notch`() {
        val dirt = BlockPos(-143, 75, -185)
        val stop = Movement(0f, 0f)
        assertEquals(stop, filterSpiderInput(dirt, 135f, 1f, 0f))
        assertEquals(stop, filterSpiderInput(dirt, 167f, 1f, 0f))
        assertEquals(stop, filterSpiderInput(dirt, -45f, -1f, 0f))
        assertEquals(stop, filterSpiderInput(dirt, 45f, 0f, -1f))
        assertEquals(stop, filterSpiderInput(BlockPos(-144, 75, -184), 135f, 1f, 0f))
        assertNull(filterSpiderInput(dirt, 135f, -1f, 0f))
        assertNull(filterSpiderInput(BlockPos(-144, 75, -183), 135f, 1f, 0f))
        assertNull(filterSpiderInput(BlockPos(-143, 81, -185), 135f, 1f, 0f))
    }

    @Test
    fun `the former isolated block on the dirt path is walkable again`() {
        val pos = Vec3(-142.5, 75.0, -182.5)
        val step = Vec3(0.0, 0.0, -1.5)
        assertNull(PortalBlocker.filterSpiderInput(pos, 180f, 1f, 0f))
        assertSame(step, clipSpiderMovement(pos.x, pos.y, pos.z, step))
    }

    @Test
    fun `the player can move along the grass and strafe away from a blocked approach`() {
        val grass = BlockPos(-147, 74, -191)
        assertNull(filterSpiderInput(grass, -45f, 0f, 1f))
        assertNull(filterSpiderInput(grass, -45f, 0f, -1f))
        assertEquals(Movement(0f, 0.7f), filterSpiderInput(BlockPos(-144, 74, -192), 0f, 0.7f, 0.7f))
    }

    @Test
    fun `only the Rift and Spider's Den can be selected`() {
        assertEquals(listOf(HubPortal.RIFT, HubPortal.SPIDERS_DEN), HubPortal.entries)
    }

    @Test
    fun `the rear barrier at minus 147 75 minus 188 stops movement from the lower grass`() {
        val jump = Vec3(0.0, 0.42, 0.95)
        assertEquals(Vec3(0.0, 0.42, 0.5), clipSpiderMovement(-147.5, 74.0, -189.5, jump))
        assertEquals(Vec3.ZERO, clipSpiderMovement(-147.5, 74.0, -189.0, Vec3(0.0, 0.0, 0.2)))
    }

    @Test
    fun `the rear limit steps by a block on each row`() {
        val move = Vec3(0.0, 0.0, 7.0)
        for (step in 0..3) {
            val clipped = clipSpiderMovement(-148.5 + step, 74.0, -193.0, move)
            assertEquals(5.0 - step, clipped.z)
        }
    }

    @Test
    fun `grass beside the staircase stays reachable in both directions`() {
        val corner = Vec3(-148.0, 74.0, -189.0)
        assertNull(PortalBlocker.filterSpiderInput(corner, -90f, 1f, 0f))
        assertNull(PortalBlocker.filterSpiderInput(corner, 180f, 1f, 0f))
        val along = Vec3(1.0, 0.0, 0.0)
        assertSame(along, clipSpiderMovement(-148.0, 74.0, -189.0, along))
        val back = Vec3(-1.0, 0.0, 0.0)
        assertSame(back, clipSpiderMovement(-147.0, 74.0, -189.0, back))
        assertEquals(along, clipSpiderMovement(-148.0, 74.0, -189.0, Vec3(1.0, 0.0, 0.5)))
    }

    @Test
    fun `diagonal movement cannot cut through a step`() {
        val move = clipSpiderMovement(-147.5, 74.0, -189.5, Vec3(0.9, 0.0, 0.9))
        assertEquals(Vec3(0.5, 0.0, 0.0), move)
    }

    @Test
    fun `a sprint across the rear corner stops at the first face even when the endpoint is clear`() {
        val move = clipSpiderMovement(-149.2, 74.0, -187.6, Vec3(0.4, 0.0, -0.45))
        assertEquals(-149.0, -149.2 + move.x, 1e-8)
        assertEquals(-0.45, move.z)
    }

    @Test
    fun `shallow approaches cannot slip along the inside of the orange step`() {
        // Rear approach in SpiderPortal3, from Block -150 74 -187 to -148 74 -189.
        val approaches = listOf(
            Vec3(-149.012, 74.0, -186.768) to -153.4f,
            Vec3(-148.398, 74.0, -187.951) to -100f,
            Vec3(-147.958, 74.0, -188.766) to -123.3f,
        )
        for ((pos, yaw) in approaches) {
            assertEquals(Movement(0f, 0f), PortalBlocker.filterSpiderInput(pos, yaw, 1f, 0f), pos.toString())
            assertNull(PortalBlocker.filterSpiderInput(pos, -90f, -1f, 0f), pos.toString())
        }
    }

    @Test
    fun `sprinting at the perimeter from any side never crosses the one block limit`() {
        // Check the whole returned path against each marked block, allowing contact at its edge.
        val gap = PortalBlocker.CLEARANCE - 1e-8
        val limits = PortalBlocker.spiderBlocks().map {
            Rectangle2D.Double(it.x - gap, it.z - gap, 1 + 2 * gap, 1 + 2 * gap)
        }
        val sprints = (0 until 360 step 5).flatMap {
            val angle = Math.toRadians(it.toDouble())
            listOf(0.35, 0.8, 1.25, 2.0, 4.0, 8.0).map { speed ->
                Vec3(speed * sin(angle), 0.0, speed * cos(angle))
            }
        }
        // Quarter-block starts across the launch pad and the adjoining grass.
        for (ix in -151 * 4..-140 * 4) for (iz in -193 * 4..-181 * 4) {
            val x = ix / 4.0
            val z = iz / 4.0
            if (limits.any { it.contains(x, z) }) continue
            for (sprint in sprints) {
                val move = clipSpiderMovement(x, 74.0, z, sprint)
                if (limits.any { it.intersectsLine(x, z, x + move.x, z + move.z) }) {
                    throw AssertionError("Crossed the limit from ($x, $z) with $sprint clipped to $move")
                }
            }
        }
    }

    @Test
    fun `braking against the front slime is capped at one extra block`() {
        val move = Vec3(0.0, -0.1, -6.0)
        assertEquals(Vec3(0.0, -0.1, -1.0), clipSpiderMovement(-145.5, 75.0, -182.0, move))
    }

    @Test
    fun `approaches from both sides preserve vertical movement`() {
        assertEquals(Vec3(0.0, 0.25, 0.1), clipSpiderMovement(-141.5, 75.0, -187.5, Vec3(-0.9, 0.25, 0.1)))
        assertEquals(Vec3(0.5, 0.25, 0.1), clipSpiderMovement(-149.5, 75.0, -187.5, Vec3(0.9, 0.25, 0.1)))
    }

    @Test
    fun `landing inside the margin permits retreat without a snap back`() {
        val retreat = Vec3(0.0, 0.0, -0.3)
        assertSame(retreat, clipSpiderMovement(-147.5, 74.0, -188.35, retreat))
        assertEquals(Vec3.ZERO, clipSpiderMovement(-147.5, 74.0, -188.35, Vec3(0.0, 0.0, 0.2)))
    }

    @Test
    fun `rear jumps stay protected through block Y 80`() {
        for (y in listOf(79.9, 80.0, 80.5, 80.99)) {
            val pos = Vec3(-147.5, y, -189.0)
            assertEquals(Movement(0f, 0f), PortalBlocker.filterSpiderInput(pos, 0f, 1f, 0f))
            assertNull(PortalBlocker.filterSpiderInput(pos, 0f, -1f, 0f))
            val jump = Vec3(0.0, 0.42, 0.4)
            assertEquals(Vec3(0.0, jump.y, 0.0), clipSpiderMovement(pos.x, y, pos.z, jump))
        }
        val descent = Vec3(0.0, -0.5, 0.4)
        assertEquals(Vec3(0.0, descent.y, 0.0), clipSpiderMovement(-147.5, 81.25, -189.0, descent))
    }

    @Test
    fun `other locations and movement above or below the arch are unaffected`() {
        val move = Vec3(0.0, 0.0, 1.0)
        assertSame(move, clipSpiderMovement(-147.5, 81.0, -189.0, move))
        assertSame(move, clipSpiderMovement(-147.5, 73.0, -189.0, move))
        assertSame(move, clipSpiderMovement(-225.0, 75.0, -16.0, move))
        assertSame(move, clipSpiderMovement(44.5, 119.0, 96.5, move))
    }
}
