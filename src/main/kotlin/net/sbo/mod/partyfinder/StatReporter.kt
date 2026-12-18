package net.sbo.mod.partyfinder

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
    /** The server takes at most one report a minute, a few seconds more cover the way there. */
    private const val MIN_GAP_MS = MINUTE_MS + 5000L
    /** Closing the game waits this long at most. */
    private const val CLOSE_WAIT_MS = 2000L

    private const val TRIGGER_START = "start"
    private const val TRIGGER_SCHEDULED = "scheduled"
    private const val TRIGGER_HOUR = "hour"
    private const val TRIGGER_LEAVE = "leave"
    private const val TRIGGER_CLOSE = "close"
    private const val TRIGGER_PRIVATE = "private"

    private val jitterMs = Random.nextLong(MAX_JITTER_MS)
    private val startedAt = TimeUtil.currentTimeMillis()

    @Volatile private var lastSent: BphReport? = null
    /** When the last report went out, and when the last one was taken. A failed one is tried again after a minute. */
    @Volatile private var lastSentAt = 0L
    @Volatile private var lastOkAt = 0L
    @Volatile private var startSent = false
    /** The pace the server asked for, null for the normal one. */
    @Volatile private var paceMs: Long? = null
    /** The profile and the record playtime at which it shows a value, from the last answer. */
    @Volatile private var hourAt: Pair<String, Long>? = null
    /** What the party finder shows for the profile the player is on, from the last answer. */
    @Volatile internal var partyFinderBph: Int? = null
        private set
    @Volatile private var inFlight: CountDownLatch? = null
    /** A report that came too soon after the last one, it goes out once the minute is over. */
    @Volatile private var waiting: String? = null
    @Volatile private var outdatedShown = false
    private var wasOnSkyblock = false
    /** The account whose sharing the server stopped in this game, null while sharing. */
    @Volatile private var privateFor: String? = null

    /** What the party finder shows for the profile the player is on, "off" while the player doesn't share. */
    internal val partyFinderText: String?
        get() = if (!sharing()) "off" else partyFinderBph?.let { "$it/h" }

    private fun sharing(): Boolean = Privacy.bphSharing == Privacy.BphSharing.SHARE

    internal fun init() {
        Register.onTick(20) { tick() }
    }

    private fun tick(now: Long = TimeUtil.currentTimeMillis()) {
        // Leaving SkyBlock (lobby, another game): the last numbers go out now
        if (wasOnSkyblock && !HypixelModApi.isOnSkyblock) report(TRIGGER_LEAVE, now)
        wasOnSkyblock = HypixelModApi.isOnSkyblock
        if (!sharing()) {
            if (privateFor != SboFolder.uuid && inFlight == null && now - lastSentAt >= MIN_GAP_MS) stopSharing(now)
            return
        }
        val hidden = privateFor
        if (hidden != null) {
            // Sharing again: a report goes out as soon as the server takes one and shows the player again
            privateFor = null
            lastSent = null
            waiting = TRIGGER_SCHEDULED
        }
        when {
            waiting != null && now - lastSentAt >= MIN_GAP_MS -> waiting?.let { report(it, now) }
            !startSent -> if (now - startedAt >= STARTUP_DELAY_MS + jitterMs) {
                startSent = true
                report(TRIGGER_START, now)
            }
            now - lastOkAt >= paceMs ?: INTERVAL_MS + jitterMs -> report(TRIGGER_SCHEDULED, now)
            hourDue() -> report(TRIGGER_HOUR, now)
        }
    }

    /** Whether the profile the player is on has the playtime the server said it needs for a value. */
    private fun hourDue(): Boolean {
        val (profile, playtime) = hourAt ?: return false
        if (profile != ProfileData.current || Mayor.mayorElectedYear == 0) return false
        return EventRecord.current(Mayor.mayorElectedYear).playtimeMs >= playtime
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

    /** Sends the event record if it changed since the last report. [trigger] says why, see [StatsReportBody.trigger]. */
    internal fun report(trigger: String, now: Long = TimeUtil.currentTimeMillis()) {
        if (!sharing() || !canReport()) return
        if (inFlight != null || now - lastSentAt < MIN_GAP_MS) {
            // Leaving and the first hour should not get lost, they go out a bit later
            if (trigger == TRIGGER_LEAVE || trigger == TRIGGER_HOUR) waiting = trigger
            return
        }
        waiting = null
        // First the server's copy, so a second PC or a lost file goes on from there
        if (!EventRecord.synced && trigger != TRIGGER_CLOSE) return EventRecord.syncWithServer(now) { send(trigger, now) }
        send(trigger, now)
    }

    /**
     * Only from the main network: burrows on the Alpha Network don't count. After an account switch the record belongs to
     * the other account.
     */
    private fun canReport(): Boolean =
        SboKey.get().startsWith("sbo") && Mayor.mayorElectedYear != 0 && !HypixelModApi.isAlpha && !DataManager.alphaActive &&
            SboFolder.sameAccount()

    /** Tells the server once per game and account that the player doesn't share, it then shows nothing of them. */
    private fun stopSharing(now: Long) {
        if (!canReport()) return
        val account = SboFolder.uuid
        val latch = CountDownLatch(1)
        inFlight = latch
        lastSentAt = now
        val body = BphReport(burrows = 0, playtimeMs = 0, mayorYear = Mayor.mayorElectedYear, modified = false, share = false)
        PartyFinderApi.reportStats(StatsReportBody(body, TRIGGER_PRIVATE), onError = { error ->
            logger.warn("[SBO] Burrows per hour not hidden: ${error.code} ${error.message}")
            inFlight = null
            latch.countDown()
        }) {
            privateFor = account
            lastSent = null
            partyFinderBph = null
            paceMs = null
            hourAt = null
            inFlight = null
            latch.countDown()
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
        val latch = CountDownLatch(1)
        inFlight = latch
        lastSentAt = now
        PartyFinderApi.reportStats(StatsReportBody(next, trigger), onError = { error ->
            if (error.code == PfError.MOD_OUTDATED) {
                showOutdated()
                // Nothing will change that until an update, the normal pace is enough
                lastOkAt = now
            } else if (error.code == "TOO_SOON") {
                // Another report of this account came first, this one goes out after the next minute
                waiting = trigger
            } else {
                logger.warn("[SBO] Burrows per hour not reported: ${error.code} ${error.message}")
            }
            inFlight = null
            latch.countDown()
        }) { answer ->
            lastSent = next
            lastOkAt = now
            onAnswer(answer, year, trigger)
            inFlight = null
            latch.countDown()
        }
    }

    private fun onAnswer(answer: StatsReportAnswer, year: Int, trigger: String) {
        paceMs = answer.nextReportSeconds?.let { maxOf(MIN_GAP_MS, it * 1000L) }
        partyFinderBph = answer.partyFinderBph
        // The report at an hour of playtime loads the first verified bph value
        if (trigger == TRIGGER_HOUR && answer.partyFinderBph != null) reloadOwnStats()
        // Once this profile has the playtime for a value, report right away instead of waiting for the next one
        val profile = ProfileData.current
        hourAt = answer.showsAfterMs[profile]?.let { profile to EventRecord.current(year).playtimeMs + it }
    }

    /** Loads the own stats again from SBO */
    private fun reloadOwnStats() {
        PlayerStatsCache.own(fromCache = false, onError = { logger.info("[SBO] Own stats not reloaded: ${it.code}") }) {}
    }

    private fun showOutdated() {
        if (outdatedShown) return
        outdatedShown = true
        Chat.chat("§6[SBO] §eYour burrows per hour no longer count for requirements with this SBO version. Please update SBO.")
    }
}
