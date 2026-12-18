@file:CommonCode

package net.sbo.mod.utils.math

import net.sbo.mod.utils.events.annotations.CommonCode
import kotlin.math.abs
import kotlin.math.pow

/** Coordinate-only ray calculations, adapted from SkyHanni's RaycastUtils. */
object RayGeometry {
    const val PARALLEL_EPSILON = 1e-12

    fun parameterAtCoordinate(origin: Double, direction: Double, target: Double): Double? {
        if (abs(direction) < PARALLEL_EPSILON) {
            return if (abs(origin - target) < PARALLEL_EPSILON) 0.0 else null
        }
        return (target - origin) / direction
    }

    /** Returns [Double.MAX_VALUE] when the point projects behind the ray origin. */
    fun distanceToRay(
        originX: Double, originY: Double, originZ: Double,
        directionX: Double, directionY: Double, directionZ: Double,
        pointX: Double, pointY: Double, pointZ: Double,
    ): Double {
        fun dotWithDirection(x: Double, y: Double, z: Double): Double =
            directionX * x + directionY * y + directionZ * z

        val parameter = (dotWithDirection(pointX, pointY, pointZ) - dotWithDirection(originX, originY, originZ)) /
            dotWithDirection(directionX, directionY, directionZ)
        val projectedX = originX + parameter * directionX
        val projectedY = originY + parameter * directionY
        val projectedZ = originZ + parameter * directionZ

        if (dotWithDirection(projectedX - originX, projectedY - originY, projectedZ - originZ) < 0) {
            return Double.MAX_VALUE
        }
        val dx = pointX - projectedX
        val dy = pointY - projectedY
        val dz = pointZ - projectedZ
        return (dx * dx + dy * dy + dz * dz).pow(0.5)
    }
}
