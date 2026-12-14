package net.sbo.mod.general

import net.minecraft.ChatFormatting
import net.minecraft.client.gui.components.toasts.SystemToast
import net.minecraft.network.chat.Component
import net.sbo.mod.SBO
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.guide.CenturyCakes
import net.sbo.mod.partyfinder.OwnStats
import net.sbo.mod.settings.categories.Tools
import net.sbo.mod.utils.HypixelModApi
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.events.impl.game.DisconnectEvent
import net.sbo.mod.utils.time.TimeUtil

/**
 * When the next cake reminder may come. One on the join and then one per hour, never two close together.
 */
internal class CakeReminderTimer {
    /** The last reminder. The first join counts too, so an hour passes before the first hourly one. */
    private var hourFrom: Long? = null
    private var shownAt: Long? = null

    /**
     * @param join a reminder on the join is wanted now
     * @param hourly an hourly reminder is wanted now
     */
    fun due(now: Long, join: Boolean, hourly: Boolean): Boolean {
        val from = hourFrom ?: now.also { hourFrom = it }
        val shown = shownAt
        val due = join && (shown == null || now - shown >= REJOIN_GAP_MS) || hourly && now - from >= HOUR_MS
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
    }
}

/**
 * Reminds the player in chat and with a toast when the Magic Find Century Cake ran out: once per connection on the
 * SkyBlock join and then every hour. A cake SBO never saw being eaten is only mentioned on the join, because the player
 * may not use cakes at all. Does nothing on the Alpha Network.
 */
@SboModule
object CakeReminder {
    private const val CHECK_TICKS = 100
    /** How many checks in a row have to be ready first. Hypixel's texture pack can start loading a moment after the join. */
    private const val READY_CHECKS = 2
    private const val TOAST_MS = 10_000L
    private const val STAT = "Magic Find"

    private val timer = CakeReminderTimer()
    private val toastId = SystemToast.SystemToastId(TOAST_MS)
    private var joined = true
    private var readyChecks = 0

    fun init() {
        Register.onTick(CHECK_TICKS) { check() }
    }

    @SboEvent
    fun onDisconnect(event: DisconnectEvent) {
        joined = true
    }

    private fun check() {
        if (!ready()) {
            readyChecks = 0
            return
        }
        if (++readyChecks < READY_CHECKS) return
        val now = TimeUtil.currentTimeMillis()
        val cake = CenturyCakes.find(STAT)
        val missing = cake == null || cake.endsAt <= now
        val due = timer.due(now, joined && missing && Tools.cakeJoinReminder, missing && cake != null && Tools.cakeHourlyReminder)
        joined = false
        if (due) remind(known = cake != null)
    }

    /** The cakes are saved per profile, so Hypixel has to name it first. A loading texture pack would hide the toast. */
    private fun ready(): Boolean =
        HypixelModApi.isOnSkyblock && !HypixelModApi.isAlpha && mc.player != null && mc.gui.overlay() == null &&
            OwnStats.profileId() != null

    private fun remind(known: Boolean) {
        val toast = if (known) "Your $STAT cake ran out!" else "$STAT cake: eaten date unknown"
        SBO.toast(
            Component.literal("SBO Century Cake").withStyle(ChatFormatting.GOLD),
            Component.literal(toast).withStyle(ChatFormatting.YELLOW),
            toastId
        )
        Chat.chat(
            if (known) "§6[SBO] §eYour §b$STAT §eCentury Cake ran out. Eat a new one!"
            else "§6[SBO] §cSBO does not know when you last ate your $STAT Century Cake. Eat it once and SBO keeps track of it."
        )
    }
}
