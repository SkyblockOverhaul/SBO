package net.sbo.mod.mixin.events;

import io.netty.channel.ChannelFutureListener;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandSignedPacket;
import net.sbo.mod.utils.data.SkyBlockProfile;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Connection.class)
final class ProfileCommandMixin {
    // Other mods can send command packets directly, bypassing ClientPacketListener.sendCommand.
    @Inject(method = "sendPacket", at = @At("HEAD"))
    private void sbo$observeCommand(@NonNull final Packet<?> packet, @Nullable final ChannelFutureListener listener,
                                    final boolean flush, @NonNull final CallbackInfo ci) {
        if ((packet instanceof ServerboundChatCommandPacket plain && "profileid".equalsIgnoreCase(plain.command().strip()))
                || (packet instanceof ServerboundChatCommandSignedPacket signed && "profileid".equalsIgnoreCase(signed.command().strip()))) {
            SkyBlockProfile.INSTANCE.outgoing((Connection) (Object) this, packet);
        }
    }
}
