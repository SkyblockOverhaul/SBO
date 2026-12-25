@file:CommonCode

package net.sbo.mod.utils.hubcache

import net.sbo.mod.utils.events.annotations.CommonCode
/**
 * The chunks of the Hub island itself, without the islands around it (The Park, Spider's Den, The Barn...).
 * Used by "Cache Hub Island Only" and "Render Hub Island Only".
 */
object HubIsland {
    /**
     * Chunk x ranges per chunk z of every chunk with a block of the main Hub island (everything connected to x 0 z 0).
     * Measured with /sbodebughubscan (dev client), which writes this list to sbo_hubscan.txt.
     *
     * Last scan: the live Hub after the Hub update (Dec 2026).
     */
    private val ISLAND_CHUNKS: Map<Int, List<IntRange>> = mapOf(
        -13 to listOf(-10..0),
        -12 to listOf(-10..2),
        -11 to listOf(-11..4),
        -10 to listOf(-12..6),
        -9 to listOf(-13..8),
        -8 to listOf(-13..9),
        -7 to listOf(-13..9),
        -6 to listOf(-13..8),
        -5 to listOf(-14..8),
        -4 to listOf(-14..8),
        -3 to listOf(-15..8),
        -2 to listOf(-15..8),
        -1 to listOf(-15..6),
        0 to listOf(-15..6),
        1 to listOf(-16..6),
        2 to listOf(-17..7),
        3 to listOf(-18..7),
        4 to listOf(-18..9),
        5 to listOf(-18..12),
        6 to listOf(-18..13),
        7 to listOf(-17..13),
        8 to listOf(-17..12),
        9 to listOf(-17..-11, -5..12),
        10 to listOf(-3..11),
        11 to listOf(2..9),
        12 to listOf(3..8),
    )

    // Bounds of [ISLAND_CHUNKS] plus the ring around it
    val minX = ISLAND_CHUNKS.values.flatten().minOf { it.first } - 1
    val minZ = ISLAND_CHUNKS.keys.min() - 1
    val maxX = ISLAND_CHUNKS.values.flatten().maxOf { it.last } + 1
    val maxZ = ISLAND_CHUNKS.keys.max() + 1
    private val width = maxX - minX + 1
    private val depth = maxZ - minZ + 1

    fun coveredBy(x: Int, z: Int, radius: Int): Boolean =
        x - radius <= minX && x + radius >= maxX && z - radius <= minZ && z + radius >= maxZ

    private val terrain = BooleanArray(width * depth).apply {
        for ((z, ranges) in ISLAND_CHUNKS) for (range in ranges) {
            val offset = (z - minZ) * width - minX
            fill(true, offset + range.first, offset + range.last + 1)
        }
    }

    /**
     * [ISLAND_CHUNKS] plus one chunk around them (vanilla only renders a chunk once its neighbors are there), as a grid
     * over their bounds: [contains] runs for every chunk lookup, an array index is cheaper than a hash set.
     */
    private val chunks = BooleanArray(width * depth).apply {
        for ((z, ranges) in ISLAND_CHUNKS) for (range in ranges) for (x in range) {
            for (dx in -1..1) for (dz in -1..1) this[(z + dz - minZ) * width + (x + dx - minX)] = true
        }
    }

    /** Only the scanned island can contribute geometry. The neighbor ring may contain other islands. */
    @JvmStatic
    fun containsTerrain(chunkX: Int, chunkZ: Int): Boolean =
        contains(terrain, chunkX, chunkZ)

    /** True for chunks of the Hub island and the ring around it. Runs for every chunk lookup. */
    @JvmStatic
    fun contains(chunkX: Int, chunkZ: Int): Boolean = contains(chunks, chunkX, chunkZ)

    private fun contains(mask: BooleanArray, chunkX: Int, chunkZ: Int): Boolean {
        val x = chunkX - minX
        val z = chunkZ - minZ
        return x in 0 until width && z in 0 until depth && mask[z * width + x]
    }

    /**
     * Sodium traverses adjacent render sections outwards from the camera. A sightline across a
     * bay can leave the island and re-enter it without a path through those sections. Fill the
     * gaps between row ends for visibility only, including the same one-column neighbor margin.
     */
    fun forEachVisibilityGap(visit: (Int, Int) -> Unit) {
        val covered = chunks.copyOf()
        for ((a, first) in ISLAND_CHUNKS) for ((b, last) in ISLAND_CHUNKS) {
            if (a >= b) continue
            for (z in a..b) {
                // Round outwards so the staircase between rows stays connected on diagonals.
                val left = Math.floorDiv(first.first().first * (b - z) + last.first().first * (z - a), b - a)
                val right = Math.ceilDiv(first.last().last * (b - z) + last.last().last * (z - a), b - a)
                for (row in z - 1..z + 1) {
                    val offset = (row - minZ) * width - minX
                    covered.fill(true, offset + left - 1, offset + right + 2)
                }
            }
        }
        for (i in covered.indices) {
            if (covered[i] && !chunks[i]) visit(i % width + minX, i / width + minZ)
        }
    }
}
