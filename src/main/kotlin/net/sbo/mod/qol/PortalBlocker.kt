package net.sbo.mod.qol

import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3
import net.sbo.mod.diana.DianaState
import net.sbo.mod.settings.categories.Tools
import net.sbo.mod.settings.categories.Tools.HubPortal
import net.sbo.mod.utils.game.World
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

object PortalBlocker {
    internal const val CLEARANCE = 1
    private const val SPIDER_MIN_Y = 74.0
    private const val SPIDER_MAX_Y_EXCLUSIVE = 81.0 // Include the entire block at Y 80.
    private const val MAX_BRAKING_DISTANCE = 1
    private const val EPSILON = 1e-10

    // The launch pad and rear barriers share a floor at Y 74 in the debug overlay.
    private class Row(val z: Int, val x: IntRange, val y: Int = 74) {
        fun withinReach(pos: Vec3, reach: Int): Boolean =
            pos.x >= x.first - reach && pos.x <= x.last + 1 + reach &&
                pos.z >= z - reach && pos.z <= z + 1 + reach
    }

    private val spiderPad = arrayOf(
        Row(-190, -145..-144),
        Row(-189, -146..-144),
        Row(-188, -147..-144),
        Row(-187, -148..-144),
        Row(-186, -148..-145),
        Row(183, -141..-141, y = 75),
    )

    internal fun spiderBlocks() = spiderPad.flatMap { row -> row.x.map { BlockPos(it, row.y, row.z) } }

    fun enabled(portal: HubPortal): Boolean =
        World.isInHub() && DianaState.hasSpade && Tools.preventRiftEntry && portal in Tools.blockedPortals

    data class Movement(val forward: Float, val sideways: Float)

    @JvmStatic
    fun filterInput(player: LocalPlayer, forward: Float, sideways: Float): Movement? {
        if (forward == 0f && sideways == 0f) return null
        if (RiftAccessBlocker.shouldProtectMovement(player.x, player.y, player.z)) {
            return filterKeys(forward, sideways) { f, s ->
                RiftAccessBlocker.isDangerousMovement(player.x, player.z, player.yRot, f, s)
            }
        }

        if (!enabled(HubPortal.SPIDERS_DEN)) return null
        return filterSpiderInput(player.position(), player.yRot, forward, sideways)
    }

    // Keep the exact heading and position within the F3 block. Rounding either to a block step
    // lets shallow approaches slip past the corners of the staircase.
    internal fun filterSpiderInput(pos: Vec3, yaw: Float, forward: Float, sideways: Float): Movement? {
        if (pos.y < SPIDER_MIN_Y || pos.y >= SPIDER_MAX_Y_EXCLUSIVE || forward == 0f && sideways == 0f) return null
        if (spiderPad.none { it.withinReach(pos, CLEARANCE + MAX_BRAKING_DISTANCE + 1) }) return null
        val angle = Math.toRadians(yaw.toDouble())
        val sinYaw = sin(angle)
        val cosYaw = cos(angle)
        return filterKeys(forward, sideways) { f, s ->
            val length = hypot(f.toDouble(), s.toDouble())
            val dx = (s * cosYaw - f * sinYaw) / length
            val dz = (f * cosYaw + s * sinYaw) / length
            blocked(pos.x, pos.z, dx, dz)
        }
    }

    // Preserve a safe strafe or forward key when only the combination would enter a portal.
    private inline fun filterKeys(forward: Float, sideways: Float, unsafe: (Float, Float) -> Boolean): Movement? {
        if (!unsafe(forward, sideways)) return null
        if (forward != 0f && sideways != 0f) {
            if (!unsafe(0f, sideways)) return Movement(0f, sideways)
            if (!unsafe(forward, 0f)) return Movement(forward, 0f)
        }
        return Movement(0f, 0f)
    }

    // Input filtering cannot cancel momentum from a sprint or jump. Clip that motion at the actual
    // block face, keeping sub-block precision for sliding along the edge.
    @JvmStatic
    fun clipMovement(player: LocalPlayer, movement: Vec3): Vec3 {
        if (movement.x == 0.0 && movement.z == 0.0) return movement
        if (!enabled(HubPortal.SPIDERS_DEN)) return movement
        return clipSpiderMovement(player.x, player.y, player.z, movement)
    }

    // After stopping on one axis, check the resulting path from the start of the tick.
    // A slide along one row can otherwise cut across the next corner of the pad.
    internal fun clipSpiderMovement(x: Double, y: Double, z: Double, movement: Vec3): Vec3 {
        if (maxOf(y, y + movement.y) < SPIDER_MIN_Y || minOf(y, y + movement.y) >= SPIDER_MAX_Y_EXCLUSIVE) return movement
        val dx = clipAxis(x, z, movement.x, movement.z, alongX = true)
        val dz = clipAxis(z, x, movement.z, movement.x, alongX = false)
        if (dx == movement.x && dz == movement.z) return movement

        val hitX = if (dx == movement.x) 1.0 else dx / movement.x
        val hitZ = if (dz == movement.z) 1.0 else dz / movement.z
        // At an exact corner keep the larger component, so diagonal input can slide past it.
        val xFirst = hitX < hitZ || hitX == hitZ && abs(movement.x) < abs(movement.z)
        val slideX = if (xFirst) dx else clipAxis(x, z, movement.x, dz, alongX = true)
        val slideZ = if (xFirst) clipAxis(z, x, movement.z, dx, alongX = false) else dz
        if (blocked(x, z, slideX, slideZ)) {
            // Changing the angle would cross another face. Stop at first contact instead.
            val time = minOf(hitX, hitZ)
            return Vec3(movement.x * time, movement.y, movement.z * time)
        }
        return Vec3(slideX, movement.y, slideZ)
    }

    private fun blocked(x: Double, z: Double, dx: Double, dz: Double): Boolean =
        clipAxis(x, z, dx, dz, alongX = true) != dx || clipAxis(z, x, dz, dx, alongX = false) != dz

    private fun clipAxis(start: Double, cross: Double, delta: Double, crossDelta: Double, alongX: Boolean): Double {
        if (abs(delta) < EPSILON) return delta
        // A direct approach needs up to one more tick of stopping distance. Input probes one
        // block ahead, while the collision check uses actual motion even with no keys held.
        val braking = minOf(abs(delta), MAX_BRAKING_DISTANCE.toDouble())
        var allowed = delta
        for (row in spiderPad) {
            val min = if (alongX) row.x.first else row.z
            val max = if (alongX) row.x.last + 1 else row.z + 1
            val toFace = when {
                delta > 0 && start <= min -> min - start
                delta < 0 && start >= max -> max - start
                else -> continue
            }
            if (abs(toFace) >= abs(allowed) + CLEARANCE + braking) continue

            val near = if (alongX) row.z else row.x.first
            val far = (if (alongX) row.z else row.x.last) + 1
            // Only brake early when aimed into the actual row. Grazing the orange perimeter
            // or travelling alongside the stepped grass keeps the normal one-block clearance.
            val direct = abs(delta) + EPSILON >= abs(crossDelta) &&
                crossesFace(cross + crossDelta * (toFace / delta), crossDelta, near, far)
            val gap = CLEARANCE + if (direct) braking else 0.0
            val limit = if (delta > 0) (toFace - gap).coerceAtLeast(0.0) else (toFace + gap).coerceAtMost(0.0)
            if (abs(limit) >= abs(allowed)) continue
            if (direct || crossesFace(cross + crossDelta * (limit / delta), crossDelta, near - CLEARANCE, far + CLEARANCE)) {
                allowed = limit
            }
        }
        return allowed
    }

    private fun crossesFace(at: Double, delta: Double, near: Int, far: Int): Boolean =
        at > near && at < far ||
            at == near.toDouble() && delta > EPSILON ||
            at == far.toDouble() && delta < -EPSILON
}
