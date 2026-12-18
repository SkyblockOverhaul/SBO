package net.sbo.mod.mixin.events;

import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import net.minecraft.client.multiplayer.chat.ChatListener;
import net.minecraft.network.chat.Component;
import net.sbo.mod.utils.data.SkyBlockProfile;
import org.jspecify.annotations.NonNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChatListener.class)
final class ProfileReplyMixin {
    // Capture ownership before Fabric's HEAD hook can replace the component in MODIFY_GAME.
    // Keep the decision local to this call even if a listener sends another message.
    @Inject(method = "handleSystemMessage", at = @At("HEAD"), order = 900)
    private void sbo$rememberProfileReply(@NonNull final Component message, final boolean bypass,
                                         @NonNull final CallbackInfo ci, @Share("hideReply") @NonNull final LocalBooleanRef hide) {
        hide.set(SkyBlockProfile.INSTANCE.consumeHiddenReply(message));
    }

    // Let ALLOW_GAME (Skyblocker) and GAME listeners see the reply before vanilla displays or narrates it.
    @Inject(method = "handleSystemMessage", cancellable = true, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/chat/ChatListener;guessChatUUID(Lnet/minecraft/network/chat/Component;)Ljava/util/UUID;"))
    private void sbo$hideProfileReply(@NonNull final CallbackInfo ci, @Share("hideReply") @NonNull final LocalBooleanRef hide) {
        if (hide.get()) ci.cancel();
    }
}
