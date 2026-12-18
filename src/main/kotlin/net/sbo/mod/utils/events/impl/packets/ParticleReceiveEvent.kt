package net.sbo.mod.utils.events.impl.packets

import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import net.sbo.mod.diana.burrows.ParticleTypes

/** Emitted after the client has handled a particle packet on the game thread. */
class ParticleReceiveEvent(val packet: ClientboundLevelParticlesPacket) {
    private var classified = false
    private var burrowType: String? = null

    internal fun burrowParticleType(): String? {
        if (!classified) {
            burrowType = ParticleTypes.getParticleType(packet)
            classified = true
        }
        return burrowType
    }
}
