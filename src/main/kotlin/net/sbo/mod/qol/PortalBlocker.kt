package net.sbo.mod.qol

import net.minecraft.client.player.LocalPlayer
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
    private const val CLEARANCE = 1
    private const val SPIDER_MIN_Y = 74.0
    private const val SPIDER_MAX_Y_EXCLUSIVE = 81.0 // Include the entire block at Y 80.
    private const val INPUT_REACH = 3
    private const val EPSILON = 1e-10

    private class Row(val z: Int, val x: IntRange) {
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
    )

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
        if (pos.y !in SPIDER_MIN_Y ..< SPIDER_MAX_Y_EXCLUSIVE || forward == 0f && sideways == 0f) return null
        if (spiderPad.none { it.withinReach(pos, INPUT_REACH) }) return null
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

    private fun blocked(x: Double, z: Double, dx: Double, dz: Double): Boolean =
        entersPad(x, z, dx, dz, alongX = true) || entersPad(z, x, dz, dx, alongX = false)

    /**
     * Whether a step of [delta] on one axis comes too close to a row of the pad.
     * A direct approach is stopped earlier than one that only grazes the edge or runs along the stepped grass.
     */
    private fun entersPad(start: Double, cross: Double, delta: Double, crossDelta: Double, alongX: Boolean): Boolean {
        if (abs(delta) < EPSILON) return false
        return spiderPad.any { row ->
            val min = if (alongX) row.x.first else row.z
            val max = if (alongX) row.x.last + 1 else row.z + 1
            val toFace = when {
                delta > 0 && start <= min -> min - start
                delta < 0 && start >= max -> max - start
                else -> return@any false
            }
            val near = if (alongX) row.z else row.x.first
            val far = (if (alongX) row.z else row.x.last) + 1
            val direct = abs(delta) + EPSILON >= abs(crossDelta) &&
                crossesFace(cross + crossDelta * (toFace / delta), crossDelta, near, far)
            val gap = CLEARANCE + if (direct) abs(delta) else 0.0
            val limit = if (delta > 0) (toFace - gap).coerceAtLeast(0.0) else (toFace + gap).coerceAtMost(0.0)
            abs(limit) < abs(delta) &&
                (direct || crossesFace(cross + crossDelta * (limit / delta), crossDelta, near - CLEARANCE, far + CLEARANCE))
        }
    }

    private fun crossesFace(at: Double, delta: Double, near: Int, far: Int): Boolean =
        at > near && at < far ||
            at == near.toDouble() && delta > EPSILON ||
            at == far.toDouble() && delta < -EPSILON
}
