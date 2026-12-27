package net.sbo.mod.test

import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3
import net.sbo.mod.qol.PortalBlocker
import net.sbo.mod.qol.PortalBlocker.Movement
import net.sbo.mod.qol.RiftAccessBlocker
import net.sbo.mod.settings.categories.Tools.HubPortal
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PortalBlockerTest {
    private val spiderPad = buildSet {
        for (x in -145..-144) add(BlockPos(x, 74, -190))
        for (x in -146..-144) add(BlockPos(x, 74, -189))
        for (x in -147..-144) add(BlockPos(x, 74, -188))
        for (x in -148..-144) add(BlockPos(x, 74, -187))
        for (x in -148..-145) add(BlockPos(x, 74, -186))
    }

    private fun filterSpiderInput(block: BlockPos, yaw: Float, forward: Float, sideways: Float) =
        PortalBlocker.filterSpiderInput(Vec3.atBottomCenterOf(block), yaw, forward, sideways)

    @Test
    fun `the Rift blocks an approach within two blocks of the player radius`() {
        assertTrue(RiftAccessBlocker.isDangerousMovement(44.5, 92.8, 0f, 1f, 0f))
        assertFalse(RiftAccessBlocker.isDangerousMovement(44.5, 92.6, 0f, 1f, 0f))
        assertFalse(RiftAccessBlocker.isDangerousMovement(44.5, 92.8, 0f, -1f, 0f))
    }

    @Test
    fun `the Rift allows moving away or sideways when already touching its edge`() {
        assertTrue(RiftAccessBlocker.isDangerousMovement(42.8, 96.5, 0f, 0f, 1f))
        assertFalse(RiftAccessBlocker.isDangerousMovement(42.8, 96.5, 0f, 0f, -1f))
        assertFalse(RiftAccessBlocker.isDangerousMovement(42.8, 96.5, 0f, 1f, 0f))
    }

    @Test
    fun `direct rear approaches stop the keys before the perimeter`() {
        val rear = Vec3(-144.5, 74.0, -192.5)
        assertEquals(Movement(0f, 0f), PortalBlocker.filterSpiderInput(rear, 0f, 1f, 0f))
        assertNull(PortalBlocker.filterSpiderInput(rear, 0f, -1f, 0f))
        assertNull(PortalBlocker.filterSpiderInput(rear, 0f, 0f, 1f))
    }

    @Test
    fun `every step into the one block perimeter is filtered on both ground levels`() {
        val cells = buildSet {
            for (block in spiderPad) {
                for (dx in -1..1) for (dz in -1..1) add(block.offset(dx, 0, dz))
            }
        }
        for (target in cells - spiderPad) {
            for (dx in -1..1) for (dz in -1..1) {
                val start = target.offset(-dx, 0, -dz)
                if (start in cells) continue
                for (ground in listOf(start, start.above())) {
                    // At yaw zero, forward increases Z and left increases X.
                    val filtered = filterSpiderInput(ground, 0f, dz.toFloat(), dx.toFloat())
                    assertNotNull(filtered, "Unblocked step from $ground toward $target")
                    val safe = ground.offset(filtered!!.sideways.toInt(), 0, filtered.forward.toInt())
                    assertFalse(BlockPos(safe.x, target.y, safe.z) in cells, "Still entered the perimeter from $ground")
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
        assertNull(PortalBlocker.filterSpiderInput(pos, 180f, 1f, 0f))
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
    fun `grass beside the staircase stays reachable in both directions`() {
        val corner = Vec3(-148.0, 74.0, -189.0)
        assertNull(PortalBlocker.filterSpiderInput(corner, -90f, 1f, 0f))
        assertNull(PortalBlocker.filterSpiderInput(corner, 180f, 1f, 0f))
    }

    @Test
    fun `shallow approaches cannot slip along the inside of the step`() {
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
    fun `rear jumps stay protected through block Y 80`() {
        for (y in listOf(79.9, 80.0, 80.5, 80.99)) {
            val pos = Vec3(-147.5, y, -189.0)
            assertEquals(Movement(0f, 0f), PortalBlocker.filterSpiderInput(pos, 0f, 1f, 0f))
            assertNull(PortalBlocker.filterSpiderInput(pos, 0f, -1f, 0f))
        }
    }

    @Test
    fun `other locations and input above or below the arch are unaffected`() {
        assertNull(PortalBlocker.filterSpiderInput(Vec3(-147.5, 81.0, -189.0), 0f, 1f, 0f))
        assertNull(PortalBlocker.filterSpiderInput(Vec3(-147.5, 73.0, -189.0), 0f, 1f, 0f))
        assertNull(PortalBlocker.filterSpiderInput(Vec3(-225.0, 75.0, -16.0), 0f, 1f, 0f))
        assertNull(PortalBlocker.filterSpiderInput(Vec3(44.5, 119.0, 96.5), 0f, 1f, 0f))
    }
}
