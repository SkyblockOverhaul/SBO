package net.sbo.mod.diana.achievements

import net.sbo.mod.diana.RareMob
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Match chat to the death of a confirmed hatch. Chat and the 0 HP name can arrive in either order. */
internal class CocoonAchievements(private val unlock: (Int) -> Unit) {
    private class MobEvent(val uuid: UUID, val time: Long)
    private class Encounter {
        var hatch: MobEvent? = null
        var death: MobEvent? = null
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
        encounters.getOrPut(type, ::Encounter).update { caughtAt = now }
    }

    fun hatched(type: RareMob, uuid: UUID, loadedAt: Long) {
        encounters[type]?.update { hatch = MobEvent(uuid, loadedAt) }
    }

    fun died(type: RareMob, uuid: UUID, now: Long) {
        encounters[type]?.update { death = MobEvent(uuid, now) }
    }

    fun dropped(type: RareMob, now: Long) {
        encounters[type]?.update { dropAt = now }
    }

    private fun Encounter.update(change: Encounter.() -> Unit) {
        change()
        val spawn = hatch ?: return
        val kill = death ?: return
        if (spawn.uuid != kill.uuid) return
        // Use the time the stand loaded, even if ownership was confirmed after the kill.
        fun matches(time: Long?) = time != null && time >= spawn.time && time - kill.time in -EARLY_CHAT_NS..LATE_CHAT_NS
        if (matches(caughtAt)) {
            caughtAt = null
            unlock(140)
        }
        if (matches(dropAt)) {
            dropAt = null
            unlock(141)
        }
    }

    private companion object {
        val EARLY_CHAT_NS = TimeUnit.MILLISECONDS.toNanos(500)
        val LATE_CHAT_NS = TimeUnit.SECONDS.toNanos(2)
    }
}
