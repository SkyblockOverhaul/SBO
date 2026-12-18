package net.sbo.mod.utils.data.configs.sbo

import net.sbo.mod.utils.math.SboVec

/** A block where a chain can go on, see [net.sbo.mod.diana.burrows.ExpiredChains]. */
data class ChainTarget(
    val x: Int,
    val y: Int,
    val z: Int,
    val step: Int,
    val max: Int,
    val time: Long
) {
    fun pos() = SboVec(x.toDouble(), y.toDouble(), z.toDouble())
}
