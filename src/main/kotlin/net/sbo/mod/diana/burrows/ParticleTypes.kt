package net.sbo.mod.diana.burrows

import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import kotlin.math.round
import net.minecraft.core.particles.ParticleTypes as MCParticleTypes

internal enum class BurrowParticleType { ENCHANT, EMPTY, TREASURE, MOB, FOOTSTEP }

internal object ParticleTypes {
    fun getParticleType(packet: ClientboundLevelParticlesPacket): BurrowParticleType? = when (packet.particle.type) {
        MCParticleTypes.ENCHANT -> BurrowParticleType.ENCHANT.takeIf { packet.matches(5, 0.05f, 0.5f, 0.4f) }
        MCParticleTypes.ENCHANTED_HIT -> BurrowParticleType.EMPTY.takeIf { packet.matches(4, 0.01f, 0.5f, 0.1f) }
        MCParticleTypes.DRIPPING_LAVA -> BurrowParticleType.TREASURE.takeIf { packet.matches(2, 0.01f, 0.35f, 0.1f) }
        MCParticleTypes.CRIT -> when (packet.count) {
            3 -> BurrowParticleType.MOB.takeIf { packet.matches(3, 0.01f, 0.5f, 0.1f) }
            1 -> BurrowParticleType.FOOTSTEP.takeIf { packet.matches(1, 0.0f, 0.05f, 0.0f) }
            else -> null
        }
        else -> null
    }

    private fun ClientboundLevelParticlesPacket.matches(count: Int, speed: Float, horizontal: Float, vertical: Float): Boolean =
        this.count == count && this.maxSpeed == speed &&
            roundDistance(this.xDist) == horizontal && roundDistance(this.yDist) == vertical && roundDistance(this.zDist) == horizontal

    private fun roundDistance(value: Float): Float = (round(value.toDouble() * 100.0) / 100.0).toFloat()
}
