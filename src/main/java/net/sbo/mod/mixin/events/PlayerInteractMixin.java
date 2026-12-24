package net.sbo.mod.mixin.events;

import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.BlockHitResult;
import net.sbo.mod.utils.events.SBOEvent;
import net.sbo.mod.utils.events.impl.game.PlayerInteractAction;
import net.sbo.mod.utils.events.impl.game.PlayerInteractEvent;
import org.jspecify.annotations.NonNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MultiPlayerGameMode.class)
final class PlayerInteractMixin {
    @Inject(method = "useItem", at = @At("HEAD"), cancellable = true)
    private final void sbo$onInteractItem(@NonNull final Player player, @NonNull final InteractionHand hand, @NonNull final CallbackInfoReturnable<InteractionResult> cir) {
        if (hand == InteractionHand.MAIN_HAND && player instanceof LocalPlayer localPlayer) {
            final var event = new PlayerInteractEvent(PlayerInteractAction.USE_ITEM, null, localPlayer, localPlayer.level(), false);
            SBOEvent.INSTANCE.emit(event);

            if (event.isCanceled()) {
                cir.setReturnValue(InteractionResult.FAIL);
                cir.cancel();
            }
        }
    }

    @Inject(method = "useItemOn", at = @At("HEAD"), cancellable = true)
    private final void sbo$onInteractBlock(@NonNull final LocalPlayer player, @NonNull final InteractionHand hand, @NonNull final BlockHitResult hitResult, @NonNull final CallbackInfoReturnable<InteractionResult> cir) {
        if (hand == InteractionHand.MAIN_HAND) {
            final var event = new PlayerInteractEvent(PlayerInteractAction.USE_BLOCK, hitResult.getBlockPos(), player, player.level(), false);
            SBOEvent.INSTANCE.emit(event);

            if (event.isCanceled()) {
                cir.setReturnValue(InteractionResult.FAIL);
                cir.cancel();
            }
        }
    }
}

