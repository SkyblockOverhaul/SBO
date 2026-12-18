package net.sbo.mod.diana.tracker

/**
 * Ancient Claws that turn into Enchanted Ancient Claws through auto compact or a supercraft.
 * Both take 160 claws for one Enchanted Ancient Claw and put it into the sacks.
 * Those Enchanted Ancient Claws are no drop. The tracked claws turn into them instead.
 */
internal object Claws {
    const val PER_ENCHANTED = 160
    const val CLAW_NAME = "Ancient Claw"
    const val ENCHANTED_NAME = "Enchanted Ancient Claw"
    private const val SUPERCRAFT_WINDOW_MS = 40_000L

    /** Hypixel shows " x10" after the name for more than one. */
    val supercraftMessage = Regex("^You Supercrafted Enchanted Ancient Claw(?: x([\\d,]+))?!$")

    /** Enchanted Ancient Claws from supercrafts that no sack message or pickup log showed yet. */
    val supercrafted = Pending(SUPERCRAFT_WINDOW_MS)

    /** The amount of a supercraft message without formatting, null for any other message. */
    fun supercraftAmount(message: String): Int? {
        val match = supercraftMessage.matchEntire(message) ?: return null
        return match.groupValues[1].replace(",", "").toIntOrNull() ?: 1
    }

    /**
     * Splits the Enchanted Ancient Claws of one sack message.
     * The supercrafted ones and the 160 claws each of them took come off first.
     * The rest that has 160 removed claws each was auto compact. What is left over is a drop.
     */
    fun splitSack(addedEnchanted: Int, removedClaws: Int, supercrafted: Int): SackClaws {
        val added = addedEnchanted - supercrafted
        val removed = removedClaws - supercrafted * PER_ENCHANTED
        val compacted = minOf(added, removed / PER_ENCHANTED).coerceAtLeast(0)
        return SackClaws(compacted, (added - compacted).coerceAtLeast(0))
    }

    /** Enchanted Ancient Claws of one sack message that came from auto compact and that dropped. */
    data class SackClaws(val compacted: Int, val dropped: Int)

    /** An amount that waits to be taken and is forgotten after the window without a new add. */
    class Pending(windowMs: Long) {
        private val windowNs = windowMs * 1_000_000
        private var amount = 0
        private var addedAtNs = 0L

        fun add(amount: Int) {
            expire()
            this.amount += amount
            addedAtNs = System.nanoTime()
        }

        /** Takes up to the given amount and returns how much it took. */
        fun take(amount: Int): Int {
            expire()
            val taken = minOf(amount, this.amount).coerceAtLeast(0)
            this.amount -= taken
            return taken
        }

        private fun expire() {
            if (amount > 0 && System.nanoTime() - addedAtNs > windowNs) amount = 0
        }
    }
}
