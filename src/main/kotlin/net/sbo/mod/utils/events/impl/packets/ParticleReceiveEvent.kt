package net.sbo.mod.utils.events.impl.packets

import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import net.sbo.mod.diana.burrows.ParticleTypes
import net.sbo.mod.diana.burrows.BurrowParticleType

/** Emitted after the client has handled a particle packet on the game thread. */
class ParticleReceiveEvent(val packet: ClientboundLevelParticlesPacket) {
    private var classified = false
    private var particleType: BurrowParticleType? = null

    internal fun burrowParticleType(): BurrowParticleType? {
        if (!classified) {
            particleType = ParticleTypes.getParticleType(packet)
            classified = true
        }
        return particleType
    }
}
