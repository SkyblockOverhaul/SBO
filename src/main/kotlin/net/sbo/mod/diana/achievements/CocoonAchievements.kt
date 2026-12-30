package net.sbo.mod.diana.achievements

import net.sbo.mod.diana.RareMob
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Match chat to the death of a confirmed hatch. Chat and the 0 HP name can arrive in either order. */
internal class CocoonAchievements(private val unlock: (Int) -> Unit) {
    private class Encounter {
        var hatch: UUID? = null
        var hatchedAt = 0L
        var death: UUID? = null
        var diedAt = 0L
        var caughtAt: Long? = null
        var dropAt: Long? = null
    }

    private val encounters = mutableMapOf<RareMob, Encounter>()

    fun clear() = encounters.clear()

    fun dug(type: RareMob) {
        encounters.remove(type)
    }

    fun caught(type: RareMob, now: Long) {
        unlock(139)
        val encounter = encounters.getOrPut(type) { Encounter() }
        encounter.caughtAt = now
        checkRewards(encounter)
    }

    fun hatched(type: RareMob, uuid: UUID, loadedAt: Long) {
        val encounter = encounters[type] ?: return
        encounter.hatch = uuid
        encounter.hatchedAt = loadedAt
        checkRewards(encounter)
    }

    fun died(type: RareMob, uuid: UUID, now: Long) {
        val encounter = encounters[type] ?: return
        encounter.death = uuid
        encounter.diedAt = now
        checkRewards(encounter)
    }

    fun dropped(type: RareMob, now: Long) {
        val encounter = encounters[type] ?: return
        encounter.dropAt = now
        checkRewards(encounter)
    }

    private fun checkRewards(encounter: Encounter) {
        if (encounter.hatch == null || encounter.death != encounter.hatch) return
        // Use the time the stand loaded, even if ownership was confirmed after the kill.
        fun matches(time: Long?) = time != null && time >= encounter.hatchedAt &&
            time - encounter.diedAt in -EARLY_CHAT_NS..LATE_CHAT_NS
        if (matches(encounter.caughtAt)) {
            encounter.caughtAt = null
            unlock(140)
        }
        if (matches(encounter.dropAt)) {
            encounter.dropAt = null
            unlock(141)
        }
    }

    private companion object {
        val EARLY_CHAT_NS = TimeUnit.MILLISECONDS.toNanos(500)
        val LATE_CHAT_NS = TimeUnit.SECONDS.toNanos(2)
    }
}
