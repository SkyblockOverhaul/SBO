package net.sbo.mod.utils.hubcache

import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkStatus
import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTrackerHolder
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.chunk.status.ChunkStatus as VanillaChunkStatus

/**
 * Sodium tracks loaded chunks itself and does not see fake chunks. Only touched when Sodium is loaded.
 */
internal object SodiumCompat {
    private val visibilityGaps = LongOpenHashSet().apply {
        HubIsland.forEachVisibilityGap { x, z -> add(ChunkPos.pack(x, z)) }
    }

    fun isVisibilityGap(x: Int, z: Int): Boolean = visibilityGaps.contains(ChunkPos.pack(x, z))

    // The island filter rejects packets here and getChunk returns vanilla's empty fallback.
    // Only Sodium needs these columns, to connect its visibility graph across empty space.
    fun setVisibilityGaps(level: ClientLevel, enabled: Boolean) {
        val tracker = ChunkTrackerHolder.get(level)
        val gaps = visibilityGaps.iterator()
        while (gaps.hasNext()) {
            val key = gaps.nextLong()
            val x = ChunkPos.getX(key)
            val z = ChunkPos.getZ(key)
            if (enabled) {
                tracker.onChunkStatusAdded(x, z, ChunkStatus.FLAG_ALL)
            } else if (level.chunkSource.getChunk(x, z, VanillaChunkStatus.FULL, false) == null) {
                // ClientLevel.hasChunk always returns true. Keep flags if real data has arrived
                // since the filter was turned off.
                tracker.onChunkStatusRemoved(x, z, ChunkStatus.FLAG_ALL)
            }
        }
    }

    fun readyChunkCount(level: ClientLevel): Int = ChunkTrackerHolder.get(level).readyChunks.size

    fun onFakeChunkAdded(level: ClientLevel, chunkX: Int, chunkZ: Int) {
        // Fake chunks always come with light, so all flags at once.
        ChunkTrackerHolder.get(level).onChunkStatusAdded(chunkX, chunkZ, ChunkStatus.FLAG_ALL)
    }

    fun onFakeChunkRemoved(level: ClientLevel, chunkX: Int, chunkZ: Int, willBeReplaced: Boolean) {
        // When a real chunk replaces it, keep the light flag so Sodium does not hide the chunk until
        // vanilla's delayed light update arrives.
        val flags = if (willBeReplaced) ChunkStatus.FLAG_HAS_BLOCK_DATA else ChunkStatus.FLAG_ALL
        ChunkTrackerHolder.get(level).onChunkStatusRemoved(chunkX, chunkZ, flags)
    }
}
