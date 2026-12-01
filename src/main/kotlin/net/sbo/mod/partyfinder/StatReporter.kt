package net.sbo.mod.partyfinder

import net.sbo.mod.SBOKotlin.logger
import net.sbo.mod.partyfinder.api.BphProfileReport
import net.sbo.mod.partyfinder.api.BphReport
import net.sbo.mod.partyfinder.api.PartyFinderApi
import net.sbo.mod.partyfinder.api.PfError
import net.sbo.mod.partyfinder.api.StatsReportBody
import net.sbo.mod.utils.HypixelModApi
import net.sbo.mod.utils.SboKey
import net.sbo.mod.utils.SboTimerManager
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.ProfileData
import net.sbo.mod.utils.data.SboFolder
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.game.Mayor
import kotlin.random.Random

/** Sends stats only the mod can measure to the backend. For now the totals of the Diana mayor tracker. */
internal object StatReporter {
    private const val INTERVAL_TICKS = 20 * 60 * 15
    private const val STARTUP_DELAY_TICKS = 20 * 30
    // Spreads the reports, so players who start together don't all report together
    private const val MAX_JITTER_TICKS = 20 * 60

    @Volatile
    private var lastSent: BphReport? = null
    @Volatile
    private var outdatedShown = false

    internal fun init() {
        // Once shortly after the start, so short sessions report too
        Register.onTick(STARTUP_DELAY_TICKS + Random.nextInt(MAX_JITTER_TICKS)) { unregister ->
            unregister()
            report()
        }
        Register.onTick(INTERVAL_TICKS + Random.nextInt(MAX_JITTER_TICKS)) { report() }
    }

    internal fun report() {
        // Only from the main network: burrows on the Alpha Network don't count, also with Separate Alpha Data off.
        // After an account switch the tracker belongs to the other account.
        if (!SboKey.get().startsWith("sbo") || Mayor.mayorElectedYear == 0 || HypixelModApi.isAlpha || DataManager.alphaActive || !SboFolder.sameAccount()) return
        // Every SkyBlock profile of this event, the SBO server judges each one with Hypixel's burrows of that profile. Until
        // the first burrow after an election a tracker still holds the last event, which was already reported, so only this
        // event's trackers count.
        val year = Mayor.mayorElectedYear
        val profiles = ProfileData.eventProfiles(
            year,
            ProfileData.current,
            DataManager.trackerTree(DataManager.dianaTrackerMayorData),
            SboTimerManager.timerMayor.getElapsedMillis(),
        )
        if (profiles.none { it.burrows > 0 || it.playtimeMs > 0 }) return
        val mods = BphGuard.foreignMods()
        val next = BphReport(
            burrows = profiles.sumOf { it.burrows },
            playtimeMs = profiles.sumOf { it.playtimeMs },
            mayorYear = year,
            resetCount = profiles.sumOf { it.resetCount },
            modified = mods.isNotEmpty(),
            edited = profiles.any { it.edited },
            mods = mods,
            profiles = profiles.map {
                BphProfileReport(it.id, DataManager.profileName(it.id), it.burrows, it.playtimeMs, it.resetCount, it.edited)
            },
        )
        if (next == lastSent) return
        PartyFinderApi.reportStats(StatsReportBody(next), onError = { error ->
            if (error.code == PfError.MOD_OUTDATED) showOutdated()
            else logger.warn("[SBO] Burrows per hour not reported: ${error.code} ${error.message}")
        }) { lastSent = next }
    }

    private fun showOutdated() {
        if (outdatedShown) return
        outdatedShown = true
        Chat.chat("§6[SBO] §eYour burrows per hour no longer count for requirements with this SBO version. Please update SBO.")
    }
}
