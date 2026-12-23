package net.sbo.mod.general

import net.sbo.mod.utils.overlay.ToastKind
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.guide.CenturyCakes
import net.sbo.mod.partyfinder.OwnStats
import net.sbo.mod.utils.data.SkyBlockProfile
import net.sbo.mod.settings.categories.Tools
import net.sbo.mod.utils.HypixelModApi
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.events.impl.game.DisconnectEvent
import net.sbo.mod.utils.overlay.HudToast
import net.sbo.mod.utils.time.TimeUtil

/**
 * When the next cake reminder may come: on the join, when a cake runs out and then once per hour.
 */
internal class CakeReminderTimer {
    /** The last reminder. The first join counts too, so an hour passes before the first hourly one. */
    private var hourFrom: Long? = null
    private var shownAt: Long? = null
    /** Cakes that ended until then had their turn. */
    private var endsSeenUntil: Long? = null
    private var profile: String? = null

    /** Every SkyBlock [profile] has its own cakes, so another one starts over. Returns whether it is another one. */
    fun switchTo(profile: String): Boolean {
        val switched = this.profile != null && this.profile != profile
        this.profile = profile
        if (switched) {
            hourFrom = null
            shownAt = null
            endsSeenUntil = null
        }
        return switched
    }

    /**
     * @param join a reminder on the join is wanted now
     * @param hourly the reminders when a cake runs out and every hour after that are on
     * @param ends when each known cake ends or ended
     */
    fun due(now: Long, join: Boolean, hourly: Boolean, ends: List<Long>): Boolean {
        val from = hourFrom ?: now.also { hourFrom = it }
        val seenUntil = endsSeenUntil ?: now.also { endsSeenUntil = it }
        val shown = shownAt
        val ranOut = ends.any { it <= now }
        // Cakes eaten one after the other also end one after the other, they get one reminder together
        val anotherEndsSoon = ends.any { it > now && it - now <= TOGETHER_MS }
        val justRanOut = !anotherEndsSoon && ends.any { it > seenUntil && it <= now }
        val due = join && (shown == null || now - shown >= REJOIN_GAP_MS) ||
            hourly && (justRanOut || ranOut && now - from >= HOUR_MS)
        if (due || !anotherEndsSoon) endsSeenUntil = now
        if (due) {
            hourFrom = now
            shownAt = now
        }
        return due
    }

    companion object {
        private const val HOUR_MS = 3_600_000L
        /** A quick rejoin after a disconnect shows no second reminder. */
        private const val REJOIN_GAP_MS = 10 * 60_000L
        private const val TOGETHER_MS = 60_000L
    }
}

/**
 * Reminds the player in chat and with a toast when the Magic Find or Tracking Century Cake ran out: once per connection
 * on the SkyBlock join, when one runs out and then every hour. A cake SBO never saw being eaten is only mentioned on the join, because the player
 * may not use cakes at all. Does nothing on the Alpha Network.
 */
@SboModule
object CakeReminder {
    private const val CHECK_TICKS = 100
    /** How many checks in a row have to be ready first. Hypixel's texture pack can start loading a moment after the join. */
    private const val READY_CHECKS = 2
    private const val TOAST_MS = 10_000L
    private val STATS = listOf("Magic Find", "Tracking")

    private val timer = CakeReminderTimer()
    private var joined = true
    private var readyChecks = 0

    fun init() {
        Register.onTick(CHECK_TICKS) { check() }
    }

    @SboEvent
    fun onDisconnect(event: DisconnectEvent) {
        joined = true
    }

    /** While the reminder is off nothing is checked. Turning it on counts like a join. */
    private fun check() {
        if (!Tools.cakeReminder) {
            joined = true
            readyChecks = 0
            return
        }
        if (!ready()) {
            readyChecks = 0
            return
        }
        if (++readyChecks < READY_CHECKS) return
        // Another profile or account counts like a join
        if (timer.switchTo("${OwnStats.uuid()}:${SkyBlockProfile.id}")) joined = true
        val now = TimeUtil.currentTimeMillis()
        val ends = STATS.associateWith { CenturyCakes.find(it)?.endsAt }
        val unknown = STATS.filter { ends[it] == null }
        val ranOut = STATS.filter { stat -> ends[stat]?.let { it <= now } == true }
        val missing = unknown.isNotEmpty() || ranOut.isNotEmpty()
        val due = timer.due(now, joined && missing && Tools.cakeReminderOnJoin, Tools.cakeReminderHourly, ends.values.filterNotNull())
        joined = false
        if (due) remind(ranOut, unknown)
    }

    /** The cakes are saved per profile, so Hypixel has to name it first. Not while a texture pack loads, nobody reads the chat then. */
    private fun ready(): Boolean =
        HypixelModApi.isOnSkyblock && !HypixelModApi.isAlpha && mc.player != null && mc.gui.overlay() == null &&
            SkyBlockProfile.id != null

    /** One message for all cakes. Cakes that ran out come first, unknown ones are only named when none did. */
    private fun remind(ranOut: List<String>, unknown: List<String>) {
        val stats = ranOut.ifEmpty { unknown }
        val names = stats.joinToString(" and ")
        val many = stats.size > 1
        val s = if (many) "s" else ""
        val toast = if (ranOut.isNotEmpty()) "Your $names cake$s ran out!" else "$names cake$s: eaten date unknown"
        HudToast.show(toast, if (ranOut.isNotEmpty()) ToastKind.WARNING else ToastKind.ERROR, "SBO Century Cake", TOAST_MS)
        Chat.chat(
            if (ranOut.isNotEmpty()) "§6[SBO] §eYour §b$names §eCentury Cake$s ran out. Eat ${if (many) "new ones" else "a new one"}!"
            else "§6[SBO] §cSBO does not know when you last ate your $names Century Cake$s. Eat ${if (many) "them" else "it"} once and SBO keeps track of ${if (many) "them" else "it"}."
        )
    }
}
