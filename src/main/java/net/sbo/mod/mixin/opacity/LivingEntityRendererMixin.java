package net.sbo.mod.mixin.opacity;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.sbo.mod.diana.PlayerOpacity;
import net.sbo.mod.utils.render.FadedSubmits;
import org.jspecify.annotations.NonNull;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(LivingEntityRenderer.class)
final class LivingEntityRendererMixin {
    @WrapMethod(
            method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
            require = 0
    )
    private final void sbo$fadePlayer(@NonNull final LivingEntityRenderState state, @NonNull final PoseStack poseStack, @NonNull final SubmitNodeCollector collector, @NonNull final CameraRenderState camera, @NonNull final Operation<Void> original) {
        final float opacity = state.getDataOrDefault(PlayerOpacity.OPACITY, 1.0F);
        if (opacity >= 1.0F) {
            original.call(state, poseStack, collector, camera);
            return;
        }
        FadedSubmits.withOpacity(opacity, () -> original.call(state, poseStack, collector, camera));
    }
}
