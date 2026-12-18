package net.sbo.mod.diana.tracker

/**
 * Drops whose message came in but not yet what the Archfiend Helmet did to them.
 * Each one belongs to the trackers that were loaded then, named by [owner]: once others are loaded, after a profile or
 * account switch, it counts nowhere anymore.
 */
internal class WaitingDrops(private val owner: () -> Any) {
    class Drop(val name: String, val owner: Any, val onResult: (amount: Int) -> Unit)

    private val waiting = mutableListOf<Drop>()

    fun add(name: String, onResult: (amount: Int) -> Unit): Drop = Drop(name, owner(), onResult).also { waiting += it }

    /**
     * Ends the wait of the first drop that [matches] with [amount] of it and returns it, null when none waits.
     * A drop of other trackers only ends when none of the loaded ones matches, and gets no result.
     */
    fun finish(amount: Int, matches: (name: String) -> Boolean): Drop? {
        val drop = waiting.firstOrNull { isCurrent(it) && matches(it.name) } ?: waiting.firstOrNull { matches(it.name) } ?: return null
        end(drop, amount)
        return drop
    }

    /** Ends the wait of [drop] when it is not over yet, the helmet did nothing to it. */
    fun timeOut(drop: Drop) {
        if (drop in waiting) end(drop, 1)
    }

    fun isCurrent(drop: Drop): Boolean = drop.owner == owner()

    private fun end(drop: Drop, amount: Int) {
        waiting.remove(drop)
        if (isCurrent(drop)) drop.onResult(amount)
    }
}
