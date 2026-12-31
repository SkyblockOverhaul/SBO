package net.sbo.mod.mixin.opacity;

import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.Avatar;
import net.sbo.mod.diana.PlayerOpacity;
import org.jspecify.annotations.NonNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AvatarRenderer.class)
final class PlayerOpacityStateMixin {
    @Inject(
            method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V",
            at = @At("TAIL"),
            require = 0
    )
    private final void sbo$extractOpacity(@NonNull final Avatar entity, @NonNull final AvatarRenderState state, final float partialTick, @NonNull final CallbackInfo ci) {
        final float opacity = PlayerOpacity.of(entity);
        if (opacity < 1.0F) {
            state.setData(PlayerOpacity.OPACITY, opacity);
        } else if (state.getData(PlayerOpacity.OPACITY) != null) {
            // Avoid allocating a data map just to clear a missing value.
            state.setData(PlayerOpacity.OPACITY, null);
        }
    }
}
