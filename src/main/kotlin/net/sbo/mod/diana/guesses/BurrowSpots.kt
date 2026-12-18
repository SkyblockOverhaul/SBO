package net.sbo.mod.diana.guesses

import net.sbo.mod.utils.math.SboVec

/**
 * The blocks burrows can spawn on, if known. With a list the spade guess only uses blocks on it, without one any block
 * [ArrowGuessBurrow.isBlockValid] accepts.
 *
 * The list is read from /assets/sbo/diana/burrow_spots.txt when it exists, with one grass block per line as "x y z".
 * Empty lines and lines starting with # are skipped. It can also be set with [set].
 */
object BurrowSpots {
    private const val RESOURCE = "/assets/sbo/diana/burrow_spots.txt"
    private val index = BurrowSpotIndex {
        BurrowSpots::class.java.getResourceAsStream(RESOURCE)?.use { it.readBytes().decodeToString() }
    }

    /**
     * Replaces the list.
     * @param blocks The blocks burrows can spawn on, or null to allow any valid block.
     */
    fun set(blocks: Collection<SboVec>?) {
        index.set(blocks?.mapTo(HashSet()) { BurrowSpotIndex.keyAt(it.x, it.y, it.z) })
    }

    /** Whether a burrow can be on the block according to the list, always true without a list. */
    fun isPossible(block: SboVec): Boolean = index.isPossible(block.x, block.y, block.z)
}
