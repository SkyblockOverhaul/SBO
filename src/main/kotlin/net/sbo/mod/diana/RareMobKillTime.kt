package net.sbo.mod.diana

import it.unimi.dsi.fastutil.ints.IntSet
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.chat.RetryTag
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.configs.sbo.KillTimeTotals
import net.sbo.mod.utils.data.configs.sbo.SboData
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.time.TimeUtil
import net.sbo.mod.utils.waypoint.WaypointManager
import java.util.regex.Pattern
import kotlin.time.Duration
import net.sbo.mod.utils.events.annotations.SboModule

/** Tracks rare-mob combat time separately from the cocoon hatch animation. */
@SboModule
object RareMobKillTime {
    private val mobTimers = mutableMapOf<String, MutableList<MobTimer>>()
    private val pendingCocoons = mutableListOf<PendingCocoon>()

    private data class MobTimer(val startNs: Long, val hatchMs: Long? = null, val cocoon: Boolean = false)
    internal data class KillTimeMessage(
        val prefix: String?,
        val player: String,
        val elapsed: String,
        val mob: String
    )

    // Keep the sender styled for the removal notice, and parse the body as plain text.
    private val killTimeSenderRegex =
        Regex("""^(?<prefix>.*?> )?(?<player>.+?)(?:§[0-9a-fk-or])*:(?<body>.*\[SBO\].*)$""")

    private val killTimeBodyRegex: Regex by lazy {
        val rareNamePattern = DianaMobDetect.rareMobNames.joinToString("|") { Regex.escape(it) }
        val legacy = "Took (?<legacyElapsed>.+?) to kill the (?<legacyMob>$rareNamePattern)!.*"
        val duration = """\d+(?:\.\d+)?[dhms](?: \d+[dhms])*"""
        val hatch = """(?: \(cocoon hatch: $duration\)| \(cocoon hatch time unavailable\))?"""
        val updated = "(?<mob>$rareNamePattern) killed in (?<elapsed>$duration)$hatch"
        Regex(""" \[SBO\] (?:$legacy|$updated)""")
    }

    /** Ends the party message sent instead of the kill time when Kill Time Party Message is off. */
    private const val DIED = "died"

    /** The died message of [DIED] in party chat. SBO users do not see it. */
    private val diedPattern: Pattern = Pattern.compile(
        """^Party > (?<player>.+?): \[SBO] (?<mob>${RareMob.entries.joinToString("|") { Regex.escape(it.display) }}) $DIED(?:${RetryTag.PATTERN})?$"""
    )

    internal fun parseKillTimeMessage(message: String): KillTimeMessage? {
        if (!message.contains("[SBO]")) return null
        return killTimeSenderRegex.matchEntire(message)?.let(::parseKillTimeMatch)
    }

    private fun parseKillTimeMatch(sender: MatchResult): KillTimeMessage? {
        val body = sender.groups["body"]?.value?.removeFormatting() ?: return null
        val match = killTimeBodyRegex.matchEntire(body) ?: return null

        return KillTimeMessage(
            prefix = sender.groups["prefix"]?.value?.removeFormatting(),
            player = sender.groups["player"]?.value?.trim() ?: return null,
            elapsed = (match.groups["elapsed"] ?: match.groups["legacyElapsed"])?.value ?: return null,
            mob = (match.groups["mob"] ?: match.groups["legacyMob"])?.value ?: return null
        )
    }

    private data class PendingCocoon(
        val mob: String,
        val caughtNs: Long,
        val knownEntityIds: IntSet
    )

    fun init() {
        Register.command("sboresetpb") {
            Chat.clickableChat(
                "§6[SBO] §cReset all rare mob kill time personal bests? This cannot be undone. §7Averages will be kept. §e§nClick here to reset.",
                "Click to clear all kill time personal bests"
            ) {
                val data = DataManager.sboData
                resetPersonalBests(data)
                data.save()
                Chat.chat("§6[SBO] §aRare mob kill time personal bests have been reset.")
            }
        }

        Register.onTick {
            trackCocoonHatches()
        }

        Register.onChatMessage(killTimeSenderRegex) { _, match ->
            val kill = parseKillTimeMatch(match) ?: return@onChatMessage
            WaypointManager.removeRareMobWaypointBySpawner(kill.player, kill.mob)
        }

        Register.onChatMessageCancelable(diedPattern, noFormatting = true) { _, match ->
            WaypointManager.removeRareMobWaypointBySpawner(match.group("player"), match.group("mob"))
            false
        }
    }

    fun onMobSpawn(mob: String, fromCocoon: Boolean) {
        if (mob !in DianaMobDetect.rareMobNames || fromCocoon) return
        mobTimers[mob] = mutableListOf(MobTimer(System.nanoTime()))
    }

    internal fun onCocoonCaught(mob: String) {
        if (mob !in DianaMobDetect.rareMobNames) return
        val knownIds = DianaMobDetect.getKnownDianaMobEntityIds()
        pendingCocoons += PendingCocoon(mob, System.nanoTime(), knownIds)
    }

    internal fun clearTimers() {
        pendingCocoons.clear()
        mobTimers.clear()
    }

    private fun trackCocoonHatches() {
        if (!World.isInHub()) {
            clearTimers()
            return
        }

        val now = System.nanoTime()
        val tracked = DianaMobDetect.getTrackedRareMobs()
        val iterator = pendingCocoons.iterator()
        while (iterator.hasNext()) {
            val pending = iterator.next()
            val hatched = tracked.firstOrNull { (stand, mob) ->
                mob.display == pending.mob && !pending.knownEntityIds.contains(stand.id)
            }
            if (hatched != null) {
                val hatchMs = (now - pending.caughtNs).coerceAtLeast(0L) / 1_000_000L
                mobTimers.getOrPut(pending.mob) { mutableListOf() }.add(MobTimer(now, hatchMs, cocoon = true))
                iterator.remove()
            } else if (now - pending.caughtNs >= DianaMobDetect.COCOON_HATCH_WINDOW_NS) {
                // If the nametag never becomes trackable, retain a usable kill timer
                // from CAUGHT! and clearly mark the hatch duration as unavailable.
                mobTimers.getOrPut(pending.mob) { mutableListOf() }
                    .add(MobTimer(pending.caughtNs, cocoon = true))
                iterator.remove()
            }
        }
    }

    fun onMobDeath(mob: String, nearby: Boolean) {
        val timers = mobTimers[mob] ?: return
        if (timers.isEmpty()) return
        val timer = timers.removeAt(0)
        if (timers.isEmpty()) mobTimers.remove(mob)

        val now = System.nanoTime()
        val elapsedNs = now - timer.startNs
        if (!nearby || elapsedNs <= 0L) return

        val hundredths = RareMobs.showKillTimeHundredths
        val elapsed = formatKillTime(elapsedNs, hundredths)
        lastKill = FinishedKill(mob, elapsed, now)
        val hatch = timer.hatchMs?.let { " (cocoon hatch: ${TimeUtil.formatTime(it, decimalSeconds = true)})" }
            ?: if (timer.cocoon) " (cocoon hatch time unavailable)" else ""
        val data = DataManager.sboData
        val personalBest = recordKillTime(data, mob, elapsedNs, elapsed, hundredths)
        data.save()
        if (RareMobs.showKillTimeMessage) Chat.chat("§6[SBO] §e$mob killed in §6$elapsed§e$hatch$personalBest")
        val shareType = when (mob) {
            RareMob.INQ.display -> RareMob.INQ
            RareMob.MANTICORE.display -> RareMob.MANTICORE
            RareMob.KING.display -> RareMob.KING
            RareMob.SPHINX.display -> RareMob.SPHINX
            else -> null
        }
        if (shareType == null || shareType !in RareMobs.ShareMobs) return
        if (RareMobs.sendKillTimeMessage) {
            val message = "[SBO] Took $elapsed to kill the $mob!$hatch"
            Chat.pc(message, retry = RetryTag.retries(message))
            // TODO: Switch to the new party format once most players use a version that accepts both.
            // Chat.pc("[SBO] $mob killed in $elapsed$hatch")
        } else if (RareMobs.shareRareMob) {
            val message = "[SBO] $mob $DIED"
            Chat.pc(message, retry = RetryTag.retries(message))
        }
    }

    /** The rare mobs you spawned that are alive, with how long ago each one spawned. The oldest of a mob first. */
    internal fun runningTimers(now: Long = System.nanoTime()): List<Pair<String, Long>> =
        mobTimers.flatMap { (mob, timers) -> timers.map { mob to now - it.startNs } }

    /** The last rare mob you spawned that died near you. */
    internal var lastKill: FinishedKill? = null
        private set

    /** A kill of a rare mob you spawned, [elapsed] as the chat message shows it, [atNs] from [System.nanoTime]. */
    internal data class FinishedKill(val mob: String, val elapsed: String, val atNs: Long)

    internal fun formatKillTime(elapsedNs: Long, showHundredths: Boolean): String {
        if (!showHundredths && elapsedNs < 1_000_000L) return "0.0s"
        if (!showHundredths || elapsedNs >= 10_000_000_000L) {
            return TimeUtil.formatTime(elapsedNs / 1_000_000L, decimalSeconds = true)
        }
        val hundredths = (elapsedNs + 5_000_000L) / 10_000_000L
        return "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}s"
    }

    internal fun resetPersonalBests(data: SboData) {
        data.rareMobKillTimeBestsNs = emptyMap()
    }

    internal fun recordKillTime(data: SboData, mob: String, elapsedNs: Long, elapsed: String, showHundredths: Boolean): String {
        // Count every timed kill at full precision, including ties and slower kills.
        val totals = data.rareMobKillTimeTotals[mob] ?: KillTimeTotals()
        val updated = KillTimeTotals(totals.totalNs + elapsedNs, totals.count + 1)
        data.rareMobKillTimeTotals = data.rareMobKillTimeTotals + (mob to updated)

        val previousBest = data.rareMobKillTimeBestsNs[mob]?.let { formatKillTime(it, showHundredths) }
        if (previousBest != null && !isFasterKillTime(elapsed, previousBest)) {
            return " §8· §7PB: $previousBest"
        }

        data.rareMobKillTimeBestsNs = data.rareMobKillTimeBestsNs + (mob to elapsedNs)
        val oldBest = previousBest?.let { " (was $it)" }.orEmpty()
        return " §8· §d§lNew PB§r§7$oldBest"
    }

    // Compare what players see, including the switch to minute and hour units.
    internal fun isFasterKillTime(elapsed: String, previousBest: String): Boolean =
        Duration.parse(elapsed) < Duration.parse(previousBest)
}
