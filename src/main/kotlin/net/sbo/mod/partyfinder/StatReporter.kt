package net.sbo.mod.partyfinder

import net.sbo.mod.SBO
import net.sbo.mod.SBO.logger
import net.sbo.mod.partyfinder.api.BphReport
import net.sbo.mod.partyfinder.api.PartyFinderApi
import net.sbo.mod.partyfinder.api.PfError
import net.sbo.mod.partyfinder.api.StatsReportAnswer
import net.sbo.mod.partyfinder.api.StatsReportBody
import net.sbo.mod.settings.categories.Privacy
import net.sbo.mod.utils.HypixelModApi
import net.sbo.mod.utils.SboKey
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.ProfileData
import net.sbo.mod.utils.data.SboFolder
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.DisconnectEvent
import net.sbo.mod.utils.events.impl.game.GameCloseEvent
import net.sbo.mod.utils.game.Mayor
import net.sbo.mod.utils.time.TimeUtil
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import net.sbo.mod.utils.events.annotations.SboModule

/**
 * Sends stats only the mod can measure to the backend: the event record of each SkyBlock profile (see EventRecord).
 * Reports go out shortly after the start, every 15 minutes, once a profile has the playtime for a value, when the
 * player leaves SkyBlock and when the game closes, always only when the numbers changed.
 *
 * Modifying this code can get you banned from the SBO API.
 */
@SboModule
internal object StatReporter {
    private const val MINUTE_MS = 60_000L
    private const val INTERVAL_MS = 15 * MINUTE_MS
    private const val STARTUP_DELAY_MS = 30_000L
    /** Spreads the reports, so players who start together don't all report together. */
    private const val MAX_JITTER_MS = MINUTE_MS
    private const val MIN_GAP_MS = MINUTE_MS + 5000L
    private const val CLOSE_WAIT_MS = 2000L

    private const val TRIGGER_START = "start"
    private const val TRIGGER_SCHEDULED = "scheduled"
    private const val TRIGGER_HOUR = "hour"
    private const val TRIGGER_LEAVE = "leave"
    private const val TRIGGER_CLOSE = "close"
    private const val TRIGGER_PRIVATE = "private"

    private val jitterMs = Random.nextLong(MAX_JITTER_MS)
    private val normalPaceMs = INTERVAL_MS + jitterMs
    private val startedAt = TimeUtil.currentTimeMillis()

    @Volatile private var lastSent: BphReport? = null
    @Volatile private var lastSentAt = 0L
    @Volatile private var lastOkAt = 0L
    @Volatile private var startSent = false
    /** The pace the server asked for, null for the normal one. */
    @Volatile private var paceMs: Long? = null
    @Volatile private var lastAnswer: ProfileAnswer? = null
    @Volatile private var inFlight: CountDownLatch? = null
    /** The trigger of a report that came too soon after the last one. */
    @Volatile private var waiting: String? = null
    @Volatile private var outdatedShown = false
    private var wasOnSkyblock = false
    /** The account whose sharing the server stopped in this game, null while sharing. */
    @Volatile private var privateFor: String? = null

    internal val partyFinderText: String?
        get() = if (!sharing()) "off" else currentAnswer()?.partyFinderBph?.let { "$it/h" }

    private class ProfileAnswer(
        val account: String,
        val profile: String,
        val partyFinderBph: Int?,
        /** The record playtime at which the party finder shows a value, null once it shows one. */
        val showsAtMs: Long?,
    )

    private fun currentAnswer(): ProfileAnswer? =
        lastAnswer?.takeIf { it.account == SboFolder.uuid && it.profile == ProfileData.current }

    private fun sharing(): Boolean = Privacy.bphSharing == Privacy.BphSharing.SHARE

    internal fun init() {
        Register.onTick(20) { tick() }
    }

    private fun tick(now: Long = TimeUtil.currentTimeMillis()) {
        if (wasOnSkyblock && !HypixelModApi.isOnSkyblock) report(TRIGGER_LEAVE, now)
        wasOnSkyblock = HypixelModApi.isOnSkyblock
        if (!sharing()) {
            if (privateFor != SboFolder.uuid && inFlight == null && now - lastSentAt >= MIN_GAP_MS) stopSharing(now)
            return
        }
        val hiddenAccount = privateFor
        if (hiddenAccount != null) {
            privateFor = null
            lastSent = null
            waiting = TRIGGER_SCHEDULED
        }
        val delayed = waiting
        when {
            delayed != null && now - lastSentAt >= MIN_GAP_MS -> report(delayed, now)
            !startSent -> if (now - startedAt >= STARTUP_DELAY_MS + jitterMs) {
                startSent = true
                report(TRIGGER_START, now)
            }
            scheduledDue(now) -> report(TRIGGER_SCHEDULED, now)
            hourDue() -> report(TRIGGER_HOUR, now)
        }
    }

    private fun scheduledDue(now: Long): Boolean {
        val pace = paceMs ?: normalPaceMs
        return now - lastOkAt >= pace
    }

    private fun hourDue(): Boolean {
        val showsAt = currentAnswer()?.showsAtMs ?: return false
        return Mayor.mayorElectedYear != 0 && EventRecord.current(Mayor.mayorElectedYear).playtimeMs >= showsAt
    }

    @SboEvent
    fun onDisconnect(event: DisconnectEvent) {
        if (wasOnSkyblock) report(TRIGGER_LEAVE)
        wasOnSkyblock = false
    }

    @SboEvent
    fun onGameClose(event: GameCloseEvent) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(CLOSE_WAIT_MS)
        fun left() = maxOf(0L, deadline - System.nanoTime())
        // A leave report on its way usually has the last numbers already
        inFlight?.await(left(), TimeUnit.NANOSECONDS)
        report(TRIGGER_CLOSE)
        inFlight?.await(left(), TimeUnit.NANOSECONDS)
    }

    private fun report(trigger: String, now: Long = TimeUtil.currentTimeMillis()) {
        if (!sharing() || !canReport()) return
        if (inFlight != null || now - lastSentAt < MIN_GAP_MS) {
            // Leaving and the first hour should not get lost, they go out a bit later
            if (trigger == TRIGGER_LEAVE || trigger == TRIGGER_HOUR) waiting = trigger
            return
        }
        waiting = null
        // Reports wait for the first sync. Otherwise the server's copy would already contain the counts just sent, and
        // the sync would add them a second time.
        if (EventRecord.synced) send(trigger, now)
        else EventRecord.syncWithServer(now) { SBO.mc.execute { report(trigger) } }
    }

    private fun canReport(): Boolean =
        SboKey.get().startsWith("sbo") && Mayor.mayorElectedYear != 0 && !HypixelModApi.isAlpha && !DataManager.alphaActive &&
            SboFolder.sameAccount()

    private fun stopSharing(now: Long) {
        if (!canReport()) return
        val account = SboFolder.uuid
        val body = BphReport(burrows = 0, playtimeMs = 0, mayorYear = Mayor.mayorElectedYear, modified = false, share = false)
        request(body, TRIGGER_PRIVATE, now, onError = { error ->
            logger.warn("[SBO] Burrows per hour not hidden: ${error.code} ${error.message}")
        }) {
            privateFor = account
            lastSent = null
            lastAnswer = null
            paceMs = null
        }
    }

    private fun send(trigger: String, now: Long) {
        val year = Mayor.mayorElectedYear
        val profiles = EventRecord.eventProfiles(year)
        if (profiles.isEmpty()) return
        val mods = BphGuard.foreignMods()
        val next = BphReport(
            burrows = profiles.sumOf { it.burrows },
            playtimeMs = profiles.sumOf { it.playtimeMs },
            mayorYear = year,
            modified = mods.isNotEmpty(),
            mods = mods,
            eventRecord = profiles,
        )
        if (next == lastSent) return
        val account = SboFolder.uuid
        val profile = ProfileData.current
        request(next, trigger, now, onError = { error -> onError(error, trigger, now) }) { answer ->
            lastSent = next
            lastOkAt = now
            paceMs = answer.nextReportSeconds?.let { maxOf(MIN_GAP_MS, it * 1000L) }
            val playtime = profiles.firstOrNull { it.id == profile }?.playtimeMs ?: 0L
            lastAnswer = ProfileAnswer(account, profile, answer.partyFinderBph, answer.showsAfterMs[profile]?.let { playtime + it })
            if (trigger == TRIGGER_HOUR && answer.partyFinderBph != null) reloadOwnStats()
        }
    }

    private fun onError(error: PfError, trigger: String, now: Long) {
        when (error.code) {
            PfError.MOD_OUTDATED -> {
                showOutdated()
                // Nothing will change that until an update, the normal pace is enough
                lastOkAt = now
            }
            PfError.TOO_SOON -> waiting = trigger
            else -> logger.warn("[SBO] Burrows per hour not reported: ${error.code} ${error.message}")
        }
    }

    private fun request(
        body: BphReport, trigger: String, now: Long, onError: (PfError) -> Unit, onAnswer: (StatsReportAnswer) -> Unit,
    ) {
        val latch = CountDownLatch(1)
        inFlight = latch
        lastSentAt = now
        fun done() {
            inFlight = null
            latch.countDown()
        }
        PartyFinderApi.reportStats(StatsReportBody(body, trigger), onError = { error ->
            onError(error)
            done()
        }) { answer ->
            onAnswer(answer)
            done()
        }
    }

    private fun reloadOwnStats() {
        PlayerStatsCache.own(fromCache = false, onError = { logger.info("[SBO] Own stats not reloaded: ${it.code}") }) {}
    }

    private fun showOutdated() {
        if (outdatedShown) return
        outdatedShown = true
        Chat.chat("§6[SBO] §eYour burrows per hour no longer count for requirements with this SBO version. Please update SBO.")
    }
}
