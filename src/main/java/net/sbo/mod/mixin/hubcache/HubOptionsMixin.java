package net.sbo.mod.mixin.hubcache;

import net.minecraft.client.Options;
import net.sbo.mod.utils.hubcache.HubChunkCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(Options.class)
final class HubOptionsMixin {
    // Vanilla caps the render distance at the server's view distance, fake chunks go up to the client's.
    @ModifyArg(method = "getEffectiveRenderDistance", at = @At(value = "INVOKE", target = "Ljava/lang/Math;min(II)I", remap = false), index = 1)
    private final int sbo$useClientRenderDistance(final int serverRenderDistance) {
        return HubChunkCache.isActive() ? Integer.MAX_VALUE : serverRenderDistance;
    }
}
