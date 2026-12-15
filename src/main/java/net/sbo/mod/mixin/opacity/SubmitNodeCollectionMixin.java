package net.sbo.mod.mixin.opacity;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.world.item.ItemDisplayContext;
import net.sbo.mod.utils.render.FadedSubmits;
import org.jspecify.annotations.NonNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
//#if MC > 26.2
//$$ import net.minecraft.client.resources.model.geometry.ItemQuads;
//#else
import net.minecraft.client.resources.model.geometry.BakedQuad;
import java.util.List;
//#endif

/** Everything an entity is made of ends up here, so fading it here covers body, armor, cape, heads and held items. */
@Mixin(SubmitNodeCollection.class)
final class SubmitNodeCollectionMixin {
    @Inject(method = "submitModel", at = @At("HEAD"), cancellable = true, require = 0)
    private final void sbo$skipFadedGlint(@NonNull final CallbackInfo ci, @Local(argsOnly = true) @NonNull final RenderType renderType) {
        if (FadedSubmits.isFading() && FadedSubmits.isGlint(renderType)) ci.cancel();
    }

    @ModifyVariable(method = "submitModel", at = @At("HEAD"), argsOnly = true, require = 0)
    private final RenderType sbo$fadeModelType(@NonNull final RenderType renderType) {
        return FadedSubmits.isFading() ? FadedSubmits.fadeModelType(renderType) : renderType;
    }

    // The ints are light, overlay, tint and outline color
    @ModifyVariable(method = "submitModel", at = @At("HEAD"), argsOnly = true, ordinal = 2, require = 0)
    private final int sbo$fadeModelTint(final int tint) {
        return FadedSubmits.isFading() ? FadedSubmits.fadeColor(tint) : tint;
    }

    // Full descriptor, Fabric API adds an overload
    @WrapMethod(
            require = 0,
            //#if MC > 26.2
            //$$ method = "submitItem(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemDisplayContext;III[ILnet/minecraft/client/resources/model/geometry/ItemQuads;Lnet/minecraft/client/renderer/item/ItemStackRenderState$FoilType;)V"
            //#else
            method = "submitItem(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemDisplayContext;III[ILjava/util/List;Lnet/minecraft/client/renderer/item/ItemStackRenderState$FoilType;)V"
            //#endif
    )
    private final void sbo$fadeItem(
            @NonNull final PoseStack poseStack, @NonNull final ItemDisplayContext displayContext, final int lightCoords, final int overlayCoords, final int outlineColor, final int[] tints,
            //#if MC > 26.2
            //$$ @NonNull final ItemQuads quads,
            //#else
            @NonNull final List<BakedQuad> quads,
            //#endif
            final ItemStackRenderState.@NonNull FoilType foilType, @NonNull final Operation<Void> original
    ) {
        if (!FadedSubmits.isFading()) {
            original.call(poseStack, displayContext, lightCoords, overlayCoords, outlineColor, tints, quads, foilType);
            return;
        }
        original.call(poseStack, displayContext, lightCoords, overlayCoords, outlineColor, FadedSubmits.fadeTints(tints), FadedSubmits.fadeQuads(quads, tints.length), ItemStackRenderState.FoilType.NONE);
    }
}
