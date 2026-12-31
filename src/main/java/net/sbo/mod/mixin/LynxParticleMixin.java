package net.sbo.mod.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.sbo.mod.diana.LynxHighlight;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ClientPacketListener.class)
abstract class LynxParticleMixin {
    // Only the particle is skipped, the packet is still handled: the highlight and other detections need its event
    //#if MC > 26.2
    //$$ @WrapWithCondition(method = "tryAddParticle", at = @At(value = "INVOKE",
    //$$     target = "Lnet/minecraft/client/multiplayer/ClientLevel;addParticle(Lnet/minecraft/core/particles/ParticleOptions;ZZDDDDDD)V"))
    //#else
    @WrapWithCondition(method = "handleParticleEvent", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/multiplayer/ClientLevel;addParticle(Lnet/minecraft/core/particles/ParticleOptions;ZZDDDDDD)V"))
    //#endif
    private boolean sbo$hideLynxParticle(ClientLevel level, ParticleOptions particle, boolean overrideLimiter,
                                         boolean alwaysShow, double x, double y, double z,
                                         double xSpeed, double ySpeed, double zSpeed,
                                         @Local(argsOnly = true) ClientboundLevelParticlesPacket packet) {
        return !LynxHighlight.isParticleHidden(packet);
    }
}
