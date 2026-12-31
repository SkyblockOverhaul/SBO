package net.sbo.mod.mixin.hubcache;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;
import net.sbo.mod.utils.hubcache.HubIslandRendering;
import org.jspecify.annotations.NonNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.world.LevelSlice", remap = false)
final class HubSodiumLevelSliceMixin {
    // Sodium uses an empty build result for null, keeping the visibility nodes without copying a level slice.
    @Inject(method = "prepare", at = @At("HEAD"), cancellable = true, require = 0)
    private static void sbo$hideOutsideHub(@NonNull final CallbackInfoReturnable<Object> cir,
                                          @Local(argsOnly = true) @NonNull final Level level,
                                          @Local(argsOnly = true) @NonNull final SectionPos section) {
        if (HubIslandRendering.hidesTerrain(level, section.getX(), section.getZ())) {
            cir.setReturnValue(null);
        }
    }
}
