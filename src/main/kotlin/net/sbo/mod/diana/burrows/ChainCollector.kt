package net.sbo.mod.diana.burrows

import net.sbo.mod.settings.categories.Debug
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.math.SboVec

/**
 * Remembers every block dug in each running chain. A chain dug from its first to its last burrow goes to [BurrowMap].
 * A chain with a missed or unclear burrow is dropped, a wrong link would spoil the data.
 */
internal object ChainCollector {
    private val paths = mutableMapOf<Int, List<SboVec>>()

    /**
     * @param previous The chain id before this dig. Null if it is unknown or a new chain.
     * @param chain The id the chain has from this dig on.
     */
    fun onDig(previous: Int?, chain: Int, step: Int, total: Int, block: SboVec?) {
        val dug = previous?.let(paths::remove).orEmpty()
        paths.keys.removeIf { !ChainTracker.isActive(it) }
        if (block == null || dug.size != step - 1 || block in dug) return
        val path = dug + block
        if (step == total) record(path) else paths[chain] = path
    }

    fun onFinish(chain: Int?, block: SboVec?) {
        val dug = chain?.let(paths::remove) ?: return
        if (block != null && block !in dug) record(dug + block)
    }

    fun clear() = paths.clear()

    private fun record(path: List<SboVec>) {
        val skipped = BurrowMap.recordChain(path)
        if (Debug.debugOnlyMessages) {
            Chat.chat("SBO(debug): chain of ${path.size} burrows " + (skipped?.let { "skipped, $it" } ?: "collected"))
        }
    }
}
