package net.sbo.mod.diana.burrows

import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.configs.sbo.ChainTarget
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.time.TimeUtil
import java.util.concurrent.TimeUnit

/**
 * The next burrow of every chain, kept over restarts: after a chain ran out the spade still points at it once, with no
 * burrow there anymore. Arrows can point at more than one block, all of them are kept with the same time.
 */
object ExpiredChains {
    /** Chains run out after 30 minutes without a dig. */
    private val EXPIRE_MS = TimeUnit.MINUTES.toMillis(30)
    /** An arrow guess is up to this far off the burrow. */
    private const val MATCH_DISTANCE = 10.0
    private const val MAX_TARGETS = 100
    private const val MAX_CHAINS = 7

    internal fun clear() = save(emptyList())

    /** Called when the arrow of a dug burrow shows where the chain goes on. */
    fun onArrowGuess(candidates: List<SboVec>, step: Int, max: Int, digAgeMillis: Long): Long {
        val now = TimeUtil.currentTimeMillis()
        val targets = DataManager.sboData.chainTargets
        // The timestamp also identifies all candidates from this arrow.
        var time = now - digAgeMillis
        while (targets.any { it.time == time }) time--
        val added = candidates.map { ChainTarget(it.x.toInt(), it.y.toInt(), it.z.toInt(), step, max, time) }
        save(withoutOldOnes(targets + added, now).takeLast(MAX_TARGETS))
        return time
    }

    internal fun onFailure(arrowTime: Long) {
        save(DataManager.sboData.chainTargets.filter { it.time != arrowTime })
    }

    /** Called when a burrow is dug, its chain no longer goes on there. */
    fun onBurrowDug(step: Int, max: Int, pos: SboVec) {
        save(withoutDug(DataManager.sboData.chainTargets, step, max, pos))
    }

    /**
     * Whether the block the spade points at is where a chain that ran out went on. Only true once per chain, a second
     * spade use pointing there found a new burrow.
     */
    fun take(pos: SboVec): Boolean {
        val targets = DataManager.sboData.chainTargets
        val time = expiredAt(targets, pos, TimeUtil.currentTimeMillis()) ?: return false
        save(targets.filter { it.time != time })
        return true
    }

    internal fun withoutDug(targets: List<ChainTarget>, step: Int, max: Int, pos: SboVec): List<ChainTarget> {
        val dug = targets.filter { it.step == step && it.max == max }.minByOrNull { it.pos().distanceTo(pos) } ?: return targets
        if (dug.pos().distanceTo(pos) > MATCH_DISTANCE) return targets
        return targets.filter { it.time != dug.time }
    }

    /** With [MAX_CHAINS] chains running the spade is done pointing at the ones that ran out before. */
    internal fun withoutOldOnes(targets: List<ChainTarget>, now: Long): List<ChainTarget> {
        val running = targets.filter { now - it.time <= EXPIRE_MS }
        return if (running.distinctBy { it.time }.size >= MAX_CHAINS) running else targets
    }

    /** The time of the target at [pos], null if there is none or its chain has not run out. */
    internal fun expiredAt(targets: List<ChainTarget>, pos: SboVec, now: Long): Long? {
        val newest = targets.lastOrNull { it.pos() == pos } ?: return null
        return newest.time.takeIf { now - it > EXPIRE_MS }
    }

    private fun save(targets: List<ChainTarget>) {
        if (targets == DataManager.sboData.chainTargets) return
        DataManager.sboData.chainTargets = targets
        DataManager.sboData.save()
    }
}
