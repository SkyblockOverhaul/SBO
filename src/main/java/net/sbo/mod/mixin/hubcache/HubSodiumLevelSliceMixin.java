package net.sbo.mod.mixin.hubcache;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.SectionPos;
import net.sbo.mod.utils.hubcache.HubChunkCache;
import net.sbo.mod.utils.hubcache.HubIsland;
import org.jspecify.annotations.NonNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.world.LevelSlice", remap = false)
final class HubSodiumLevelSliceMixin {
    // The visibility connections also make parts of the neighbor ring renderable. Use Sodium's
    // empty-section result for those meshes, retaining the graph nodes and neighbor data.
    @Inject(method = "prepare", at = @At("HEAD"), cancellable = true, require = 0)
    private static void sbo$hideSupportGeometry(@NonNull final CallbackInfoReturnable<Object> cir,
                                               @Local(argsOnly = true) @NonNull final SectionPos section) {
        if (HubChunkCache.hidesOutsideIsland() && !HubIsland.containsTerrain(section.getX(), section.getZ())) {
            cir.setReturnValue(null);
        }
    }
}
