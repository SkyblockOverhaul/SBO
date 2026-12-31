package net.sbo.mod.utils.hubcache;

import org.jspecify.annotations.Nullable;

/**
 * Added to {@link net.minecraft.client.multiplayer.ClientChunkCache} by HubClientChunkCacheMixin.
 */
public interface ChunkStorageExt {
    ChunkSquare sbo_getStorageSquare();

    @Nullable FakeChunkManager sbo_getFakeChunkManager();

    void sbo_setFakeChunkManager(@Nullable FakeChunkManager manager);

    /** The attached manager while it has fake chunks, otherwise null. */
    void sbo_setFakeChunkLookup(@Nullable FakeChunkManager manager);
}
