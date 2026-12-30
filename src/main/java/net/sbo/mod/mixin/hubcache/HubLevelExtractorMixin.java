package net.sbo.mod.mixin.hubcache;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.world.entity.Entity;
import net.sbo.mod.utils.hubcache.HubIslandRendering;
import org.jspecify.annotations.NonNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelExtractor.class)
final class HubLevelExtractorMixin {
    // Both vanilla and Sodium consider an empty, built section ready for entities.
    @Inject(method = "isEntityVisible", at = @At("HEAD"), cancellable = true)
    private void sbo$hideOutsideHubEntities(@NonNull final CallbackInfoReturnable<Boolean> cir,
                                           @Local(argsOnly = true) @NonNull final Entity entity) {
        if (HubIslandRendering.hidesEntity(entity)) cir.setReturnValue(false);
    }
}
