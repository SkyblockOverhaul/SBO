package net.sbo.mod.mixin.events;

import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundResetScorePacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSetDisplayObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket;
import net.minecraft.network.protocol.game.ClientboundSetScorePacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.sbo.mod.utils.data.SkyBlockProfile;
import net.sbo.mod.utils.events.SBOEvent;
import net.sbo.mod.utils.events.impl.game.SentCommandEvent;
import net.sbo.mod.utils.events.impl.game.SentMessageEvent;
import net.sbo.mod.utils.events.impl.game.InventorySlotUpdateEvent;
import net.sbo.mod.utils.events.impl.packets.LoginReceiveEvent;
import net.sbo.mod.utils.events.impl.packets.ParticleReceiveEvent;
import net.sbo.mod.utils.events.impl.packets.SetTimeReceiveEvent;
import net.sbo.mod.utils.game.TabList;
import net.sbo.mod.utils.game.ScoreBoard;
import net.sbo.mod.utils.hubcache.HubIslandRendering;
import org.jspecify.annotations.NonNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
final class ClientPacketListenerMixin {
    // After the client-thread check, before other mods can suppress a /profileid reply at handleSystemMessage.
    @Inject(method = "handleSystemChat", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/network/protocol/game/ClientboundSystemChatPacket;overlay()Z", ordinal = 0))
    private final void sbo$onProfilePacket(@NonNull final ClientboundSystemChatPacket packet, @NonNull final CallbackInfo ci) {
        if (!packet.overlay()) SkyBlockProfile.INSTANCE.onMessage(packet.content());
    }

    @Inject(method = "sendChat", at = @At("HEAD"))
    private final void sbo$onSendMessage(@NonNull final String content, @NonNull final CallbackInfo ci) {
        SBOEvent.INSTANCE.emit(new SentMessageEvent());
    }

    @Inject(method = "sendCommand", at = @At("HEAD"))
    private final void sbo$onSendCommand(@NonNull final String command, @NonNull final CallbackInfo ci) {
        SBOEvent.INSTANCE.emit(new SentCommandEvent(command));
    }

    @Inject(method = "handleContainerSetSlot", at = @At("TAIL"))
    private final void sbo$onSlotUpdate(@NonNull final ClientboundContainerSetSlotPacket packet, @NonNull final CallbackInfo ci) {
        SBOEvent.INSTANCE.emit(new InventorySlotUpdateEvent(packet));
    }

    // TAIL runs on the main thread after the tab list was actually modified
    @Inject(method = "handlePlayerInfoUpdate", at = @At("TAIL"))
    private final void sbo$onPlayerInfoUpdate(@NonNull final ClientboundPlayerInfoUpdatePacket packet, @NonNull final CallbackInfo ci) {
        // only entries being added or display names changing affect the cached lines (ignores latency, gamemode, ...)
        final var actions = packet.actions();
        if (actions.contains(ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER) || actions.contains(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME)) {
            TabList.INSTANCE.markDirty();
            final var level = ((ClientPacketListener) (Object) this).getLevel();
            HubIslandRendering.INSTANCE.confirmArea(level, packet);
        }
    }

    @Inject(method = "handleRespawn", at = @At("TAIL"))
    private final void sbo$onRespawn(@NonNull final ClientboundRespawnPacket packet, @NonNull final CallbackInfo ci) {
        // A same-dimension respawn can keep the old client level and tab list.
        HubIslandRendering.INSTANCE.resetArea();
    }

    @Inject(method = "handlePlayerInfoRemove", at = @At("TAIL"))
    private final void sbo$onPlayerInfoRemove(@NonNull final ClientboundPlayerInfoRemovePacket packet, @NonNull final CallbackInfo ci) {
        TabList.INSTANCE.markDirty();
    }

    // Scoreboard caches are invalidated after the packet has been applied.
    @Inject(method = "handleSetPlayerTeamPacket", at = @At("TAIL"))
    private final void sbo$onSetPlayerTeam(@NonNull final ClientboundSetPlayerTeamPacket packet, @NonNull final CallbackInfo ci) {
        ScoreBoard.INSTANCE.markLinesDirty();
    }

    @Inject(method = "handleSetScore", at = @At("TAIL"))
    private final void sbo$onSetScore(@NonNull final ClientboundSetScorePacket packet, @NonNull final CallbackInfo ci) {
        ScoreBoard.INSTANCE.markLinesDirty();
    }

    @Inject(method = "handleResetScore", at = @At("TAIL"))
    private final void sbo$onResetScore(@NonNull final ClientboundResetScorePacket packet, @NonNull final CallbackInfo ci) {
        ScoreBoard.INSTANCE.markLinesDirty();
    }

    @Inject(method = "handleAddObjective", at = @At("TAIL"))
    private final void sbo$onAddObjective(@NonNull final ClientboundSetObjectivePacket packet, @NonNull final CallbackInfo ci) {
        ScoreBoard.INSTANCE.markDirty();
    }

    @Inject(method = "handleSetDisplayObjective", at = @At("TAIL"))
    private final void sbo$onSetDisplayObjective(@NonNull final ClientboundSetDisplayObjectivePacket packet, @NonNull final CallbackInfo ci) {
        ScoreBoard.INSTANCE.markDirty();
    }

    @Inject(method = "handleParticleEvent", at = @At("RETURN"))
    private final void sbo$onParticleEvent(@NonNull final ClientboundLevelParticlesPacket packet, @NonNull final CallbackInfo ci) {
        SBOEvent.INSTANCE.emit(new ParticleReceiveEvent(packet));
    }

    @Inject(method = "handleSetTime", at = @At("RETURN"))
    private final void sbo$onSetTime(@NonNull final ClientboundSetTimePacket packet, @NonNull final CallbackInfo ci) {
        SBOEvent.INSTANCE.emit(new SetTimeReceiveEvent(packet));
    }

    @Inject(method = "handleLogin", at = @At("RETURN"))
    private final void sbo$onLogin(@NonNull final ClientboundLoginPacket packet, @NonNull final CallbackInfo ci) {
        SBOEvent.INSTANCE.emit(new LoginReceiveEvent(packet));
    }
}
