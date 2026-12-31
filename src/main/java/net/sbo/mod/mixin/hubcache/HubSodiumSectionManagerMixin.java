package net.sbo.mod.mixin.hubcache;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.sbo.mod.utils.hubcache.SodiumCompat;
import org.jspecify.annotations.NonNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager", remap = false)
final class HubSodiumSectionManagerMixin {
    // Sodium ignores rebuilds until the first build is done. Without a pending update that build already runs with the
    // old filter state, so queue another one. Sodium keeps the newer result, whichever finishes first.
    @ModifyExpressionValue(method = "scheduleRebuild", require = 0, at = @At(value = "INVOKE",
        target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/RenderSection;isBuilt()Z"))
    private boolean sbo$rebuildRunningFirstBuilds(final boolean built, @Local @NonNull final RenderSection section) {
        return built || (SodiumCompat.refreshing && section.getPendingUpdate() == 0);
    }
}
