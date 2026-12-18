@file:CommonCode

package net.sbo.mod.diana.guesses

import net.sbo.mod.utils.events.annotations.CommonCode
import kotlin.math.floor

internal class BurrowSpotIndex(private val readSpots: () -> String?) {
    private val coordinateSeparator = Regex("[\\s,]+")
    private var spots: Set<Long>? = null
    private var loaded = false

    fun set(blocks: Set<Long>?) {
        spots = blocks
        loaded = true
    }

    fun isPossible(x: Double, y: Double, z: Double): Boolean {
        if (!loaded) load()
        return spots?.contains(keyAt(x, y, z)) != false
    }

    private fun load() {
        loaded = true
        val text = readSpots() ?: return
        val blocks = HashSet<Long>()
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val coords = trimmed.split(coordinateSeparator).mapNotNull { it.toIntOrNull() }
            if (coords.size == 3) blocks.add(key(coords[0], coords[1], coords[2]))
        }
        if (blocks.isNotEmpty()) spots = blocks
    }

    companion object {
        fun keyAt(x: Double, y: Double, z: Double): Long =
            key(floor(x).toInt(), floor(y).toInt(), floor(z).toInt())

        /** Packs a block into a Long, x and z within +-2^20 and y within 0..4095 (Hub coordinates fit easily). */
        private fun key(x: Int, y: Int, z: Int): Long =
            x.toLong() and 0x1FFFFF shl 33 or (z.toLong() and 0x1FFFFF shl 12) or (y.toLong() and 0xFFF)
    }
}
