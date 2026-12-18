package net.sbo.mod.qol

import net.minecraft.client.player.LocalPlayer
import net.minecraft.util.Mth
import net.sbo.mod.diana.DianaState
import net.sbo.mod.settings.categories.Tools
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.game.ItemLookup
import net.sbo.mod.utils.game.World
import java.awt.geom.Rectangle2D
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

@SboModule
object RiftAccessBlocker {

    private const val AOTV = "ASPECT_OF_THE_VOID"
    private const val LOOK_AHEAD = 2.0
    private const val PLAYER_RADIUS = 0.3

    private const val MIN_X = 43.0
    private const val MAX_X = 46.0
    private const val MIN_Z = 95.0
    private const val MAX_Z = 98.0

    private val portal = Rectangle2D.Double(
        MIN_X - PLAYER_RADIUS,
        MIN_Z - PLAYER_RADIUS,
        MAX_X - MIN_X + PLAYER_RADIUS * 2,
        MAX_Z - MIN_Z + PLAYER_RADIUS * 2
    )

    data class Movement(
        val forward: Float,
        val sideways: Float
    )

    fun init() {}

    private fun isInProtectedArea(x: Double, z: Double): Boolean {
        return World.isInHub() &&
            DianaState.hasSpade &&
            Tools.preventRiftEntry &&
            x in 40.0..51.0 &&
            z in 90.0..101.0
    }

    fun shouldProtect(x: Double, y: Double, z: Double): Boolean {
        return isInProtectedArea(x, z) &&
            y >= 118.0 && y < 121.0
    }

    fun shouldProtectMovement(x: Double, y: Double, z: Double): Boolean {
        return isInProtectedArea(x, z) &&
            y >= 118.0 && y < 128.0 &&
            !(x >= 49.0 && y >= 121.0)
    }

    @JvmStatic
    fun shouldBlockAotv(player: LocalPlayer?): Boolean {
        if (player == null) return false
        if (!shouldProtect(player.x, player.y, player.z)) return false
        if (ItemLookup(player.mainHandItem).sbId != AOTV) return false

        return Mth.wrapDegrees(player.yRot) in -45f..45f
    }

    fun shouldBlockJump(player: LocalPlayer): Boolean {
        val velocity = player.deltaMovement

        return isDangerousMovement(
            player.x,
            player.z,
            player.yRot,
            1f,
            0f
        ) || isDangerousMovement(
            player.x,
            player.z,
            0f,
            velocity.z.toFloat(),
            velocity.x.toFloat()
        )
    }

    private fun isDangerousMovement(
        x: Double,
        z: Double,
        yaw: Float,
        forward: Float,
        sideways: Float
    ): Boolean {
        val angle = Math.toRadians(yaw.toDouble())

        val dx = sideways * cos(angle) - forward * sin(angle)
        val dz = forward * cos(angle) + sideways * sin(angle)

        val length = hypot(dx, dz)

        if (length == 0.0) return false

        if (portal.contains(x, z)) {
            val offsetX = x - x.coerceIn(MIN_X, MAX_X)
            val offsetZ = z - z.coerceIn(MIN_Z, MAX_Z)

            return dx * offsetX + dz * offsetZ < 0.0
        }

        return portal.intersectsLine(
            x,
            z,
            x + dx / length * LOOK_AHEAD,
            z + dz / length * LOOK_AHEAD
        )
    }

    fun filterMovement(
        x: Double,
        z: Double,
        yaw: Float,
        forward: Float,
        sideways: Float
    ): Movement {
        if (!isDangerousMovement(x, z, yaw, forward, sideways))
            return Movement(forward, sideways)

        if (sideways != 0f &&
            !isDangerousMovement(x, z, yaw, 0f, sideways)
        ) return Movement(0f, sideways)

        if (forward != 0f &&
            !isDangerousMovement(x, z, yaw, forward, 0f)
        ) return Movement(forward, 0f)

        return Movement(0f, 0f)
    }
}
