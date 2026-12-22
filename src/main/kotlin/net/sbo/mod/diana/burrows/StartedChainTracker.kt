package net.sbo.mod.diana.burrows

import net.sbo.mod.utils.math.SboVec

/** Counts chains from confirmed digs. Arrow targets only help identify which chain a dig advanced. */
internal class StartedChainTracker(
    private val detailedWarnings: () -> Boolean = { false },
    private val warn: (String) -> Unit = {}
) {
    companion object {
        const val MAX_CHAINS = 7
        private const val MAX_POSSIBILITIES = 32
        private val EXPIRE_NANOS = DianaChainClock.LIFETIME_NANOS
    }

    data class Estimate(val min: Int, val max: Int, val uncertain: Boolean)

    data class SavedChain(val id: Long, val step: Int, val total: Int, val expiresAt: Long, val targets: Set<SboVec>)
    data class Snapshot(val possibilities: List<List<SavedChain>>, val uncertainUntil: Long?)

    private data class Chain(
        val digId: Long,
        val nextStep: Int,
        val total: Int,
        val dugAt: Long,
        val dugBlock: SboVec?,
        val targets: Set<SboVec> = emptySet()
    )

    // When a dig fits several chains, keep each possible assignment until later digs or expiry resolve it.
    private var possibilities = listOf(emptySet<Chain>())
    private var uncertainSince: Long? = null
    private var nextDigId = 0L

    fun estimate(now: Long = System.nanoTime()): Estimate {
        expire(now)
        val min = possibilities.minOf { it.size }
        val max = possibilities.maxOf { it.size }
        // A missing target can make the chain's identity ambiguous even when the active count is known.
        return Estimate(min, max, min != max || uncertainSince != null)
    }

    fun onDig(step: Int, total: Int, block: SboVec?, now: Long = System.nanoTime()) {
        if (step !in 1..total) return
        if (step == total) {
            onFinish(total, block, now)
            return
        }
        expire(now)
        val advanced = Chain(nextDigId++, step + 1, total, now, block)
        if (step > 1 && advance(block, advanced, now) { it.nextStep == step && it.total == total }) return

        // A middle dig can recover a chain whose start was missed. Other records of that length may be stale.
        if (step > 1 && possibilities.any { chains -> chains.any { it.total == total } }) uncertainSince = now
        val withRoom = possibilities.filter { it.size < MAX_CHAINS }
        if (withRoom.isNotEmpty()) {
            possibilities = withRoom.map { it + advanced }.distinct()
        } else {
            uncertainSince = now
            val summary = "Diana dig $step/$total would exceed $MAX_CHAINS started chains. Count is uncertain."
            if (detailedWarnings()) {
                val tracked = possibilities.flatten().distinct().joinToString {
                    "${it.nextStep}/${it.total} next, last dug at ${it.dugBlock}"
                }
                warn("$summary Dig at $block. Candidates: $tracked")
            } else {
                warn(summary)
            }
            keep(possibilities.flatMap { chains -> chains.map { chains - it + advanced } }, now)
        }
    }

    fun onFinish(total: Int?, block: SboVec?, now: Long = System.nanoTime()) {
        expire(now)
        val matched = advance(block, null, now) { it.nextStep == it.total && (total == null || it.total == total) }
        if (!matched && possibilities.any { it.isNotEmpty() }) uncertainSince = now
    }

    /** A death during a mob burrow can end the chain at any step. */
    fun onFailure(block: SboVec, now: Long = System.nanoTime(), candidates: List<SboVec> = emptyList()) {
        expire(now)
        val targetBlocks = candidates.mapTo(mutableSetOf(), SboVec::roundLocationToBlock)
        val failed = possibilities.asSequence().flatten().distinct().singleOrNull { chain ->
            if (targetBlocks.isEmpty()) block in chain.targets else targetBlocks == chain.targets
        } ?: return
        keep(possibilities.filter { failed in it }.map { it - failed }, now)
    }

    private inline fun advance(block: SboVec?, advanced: Chain?, now: Long, matchesStep: (Chain) -> Boolean): Boolean {
        val matches = possibilities.flatMap { chains ->
            chains.filter(matchesStep).map { chains to it }
        }
        if (matches.isEmpty()) return false
        val exact = if (block == null) emptyList() else matches.filter { block in it.second.targets }
        keep(exact.ifEmpty { matches }.map { (chains, dug) ->
            val remaining = chains - dug
            if (advanced == null) remaining else remaining + advanced
        }, now)
        return true
    }

    fun onArrowTargets(
        dugBlock: SboVec,
        step: Int,
        total: Int,
        targets: List<SboVec>,
        dugAt: Long
    ) {
        val targetBlocks = targets.mapTo(mutableSetOf(), SboVec::roundLocationToBlock)
        possibilities = possibilities.map { chains ->
            chains.mapTo(mutableSetOf()) { chain ->
                if (chain.dugAt == dugAt && chain.dugBlock == dugBlock && chain.nextStep == step + 1 && chain.total == total) {
                    chain.copy(targets = targetBlocks)
                } else chain
            }
        }.distinct()
    }

    private fun expire(now: Long) {
        if (possibilities.any { chains -> chains.any { now - it.dugAt >= EXPIRE_NANOS } }) {
            possibilities = possibilities.map { chains ->
                chains.filterTo(mutableSetOf()) { now - it.dugAt < EXPIRE_NANOS }
            }.distinct()
        }
        if (uncertainSince?.let { now - it >= EXPIRE_NANOS } == true) uncertainSince = null
    }

    private fun keep(updated: List<Set<Chain>>, now: Long) {
        val distinct = updated.distinct()
        if (distinct.size > MAX_POSSIBILITIES) uncertainSince = now
        possibilities = distinct.take(MAX_POSSIBILITIES)
    }

    fun clear() {
        possibilities = listOf(emptySet())
        uncertainSince = null
        nextDigId = 0L
    }

    fun snapshot(clock: DianaChainClock): Snapshot = Snapshot(
        possibilities.map { chains ->
            chains.map { SavedChain(it.digId, it.nextStep, it.total, clock.save(it.dugAt + EXPIRE_NANOS), it.targets) }
        },
        uncertainSince?.let { clock.save(it + EXPIRE_NANOS) }
    )

    fun restore(snapshot: Snapshot, clock: DianaChainClock) {
        possibilities = snapshot.possibilities.asSequence().take(MAX_POSSIBILITIES).map { chains ->
            chains.take(MAX_CHAINS).mapNotNull { saved ->
                val deadline = clock.restore(saved.expiresAt) ?: return@mapNotNull null
                if (saved.step !in 2..saved.total) return@mapNotNull null
                Chain(saved.id, saved.step, saved.total, deadline - EXPIRE_NANOS, null, saved.targets)
            }.toSet()
        }.distinct().ifEmpty { sequenceOf(emptySet()) }.toList()
        uncertainSince = snapshot.uncertainUntil?.let(clock::restore)?.minus(EXPIRE_NANOS)
        nextDigId = (possibilities.flatten().maxOfOrNull { it.digId } ?: -1L) + 1L
    }
}
