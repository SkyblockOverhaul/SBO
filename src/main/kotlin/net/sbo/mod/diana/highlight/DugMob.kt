package net.sbo.mod.diana.highlight

import net.minecraft.world.phys.Vec3
import net.sbo.mod.diana.CommonMob
import net.sbo.mod.diana.DianaMobDetect
import net.sbo.mod.diana.SpawnCandidates
import java.util.UUID
import java.util.concurrent.TimeUnit

/** A common mob you dug out whose name stands are not all known yet. Rare ones have [DianaMobDetect.OwnSpawn]. */
internal class DugMob private constructor(
    private val namePart: String, private val isLynx: Boolean, private val pos: Vec3, private val timeNs: Long, fromCocoon: Boolean
) {
    constructor(mob: CommonMob, pos: Vec3, timeNs: Long, fromCocoon: Boolean = false) :
        this(mob.display, mob == CommonMob.SIAMESE_LYNXES, pos, timeNs, fromCocoon)

    private val maxDistance = if (fromCocoon) COCOON_DISTANCE else DIG_DISTANCE
    // What hatches from a cocoon is a new stand, one that was already there is another mob
    private val earliestNs = if (fromCocoon) 0L else -MOB_LEAD_NS
    private val windowNs = if (fromCocoon) DianaMobDetect.COCOON_HATCH_WINDOW_NS else DIG_WINDOW_NS
    private val candidates = SpawnCandidates(timeNs, useLoadTime = !fromCocoon)
    private var standsLeft = if (isLynx) 2 else 1

    /** The name of a stand comes up to a second after it. */
    fun isOver(now: Long): Boolean = standsLeft == 0 || now - timeNs > windowNs + MOB_LEAD_NS

    fun observe(uuid: UUID, name: String, loadPos: Vec3, loadTimeNs: Long, now: Long) {
        val isSameMob = if (isLynx) ExtraHighlightMob.of(name) == ExtraHighlightMob.LYNX else namePart in name
        val distance = loadPos.distanceTo(pos)
        if (isSameMob && distance <= maxDistance && loadTimeNs - timeNs in earliestNs..windowNs) {
            candidates.observe(uuid, distance, loadTimeNs, now)
        }
    }

    /** The stands that turned out to be yours since the last call. */
    fun takeMatches(now: Long, owned: Set<UUID>): List<UUID> {
        // The wait starts with the first stand that is still free
        candidates.remove(owned)
        val matches = candidates.findMatches(now, owned, standsLeft)
        standsLeft -= matches.size
        candidates.remove(matches)
        return matches
    }

    companion object {
        fun unknown(name: String, pos: Vec3, timeNs: Long, fromCocoon: Boolean) =
            DugMob(name, ExtraHighlightMob.of(name) == ExtraHighlightMob.LYNX, pos, timeNs, fromCocoon)

        private const val DIG_DISTANCE = 8.0
        private const val COCOON_DISTANCE = 20.0
        /** The mob can show up a moment before the message. */
        private val MOB_LEAD_NS = TimeUnit.MILLISECONDS.toNanos(1500L)
        private val DIG_WINDOW_NS = TimeUnit.SECONDS.toNanos(3L)
    }
}
