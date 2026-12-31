package net.sbo.mod.utils.hubcache

import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer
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

    /** True while [refreshOutsideIsland] runs, so sections whose first build still runs get rebuilt too. */
    @JvmField
    var refreshing = false

    fun isVisibilityGap(x: Int, z: Int): Boolean = visibilityGaps.contains(ChunkPos.pack(x, z))

    fun refreshOutsideIsland(level: ClientLevel) {
        val renderer = SodiumWorldRenderer.instanceNullable() ?: return
        val columns = ChunkTrackerHolder.get(level).readyChunks.iterator()
        val minY = level.minSectionY
        val maxY = level.maxSectionY
        refreshing = true
        try {
            while (columns.hasNext()) {
                val key = columns.nextLong()
                val x = ChunkPos.getX(key)
                val z = ChunkPos.getZ(key)
                if (!HubIsland.containsTerrain(x, z)) renderer.scheduleRebuildForChunks(x, minY, z, x, maxY, z, false)
            }
        } finally {
            refreshing = false
        }
    }

    // Connect the visibility graph across gaps outside the cached island and the server's view distance.
    fun setVisibilityGaps(level: ClientLevel, enabled: Boolean) {
        val tracker = ChunkTrackerHolder.get(level)
        val gaps = visibilityGaps.iterator()
        while (gaps.hasNext()) {
            val key = gaps.nextLong()
            val x = ChunkPos.getX(key)
            val z = ChunkPos.getZ(key)
            // The render filter leaves real chunks in place. Let Sodium track those normally.
            if (level.chunkSource.getChunk(x, z, VanillaChunkStatus.FULL, false) != null) continue
            if (enabled) {
                tracker.onChunkStatusAdded(x, z, ChunkStatus.FLAG_ALL)
            } else {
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
