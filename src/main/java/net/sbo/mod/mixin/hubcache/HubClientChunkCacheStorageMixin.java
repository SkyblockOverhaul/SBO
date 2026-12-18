package net.sbo.mod.mixin.hubcache;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.sbo.mod.utils.hubcache.HubChunkCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "net/minecraft/client/multiplayer/ClientChunkCache$Storage")
final class HubClientChunkCacheStorageMixin {
    @ModifyReturnValue(method = "inRange", at = @At("RETURN"))
    private final boolean sbo$filterHubChunk(final boolean original, final int chunkX, final int chunkZ) {
        return original && !HubChunkCache.hidesChunk(chunkX, chunkZ);
    }
}
