package net.sbo.mod.diana

import net.minecraft.ChatFormatting
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.Util
import net.sbo.mod.diana.burrows.BurrowDetector
import net.sbo.mod.utils.chat.Chat
import net.minecraft.ChatFormatting.AQUA
import net.minecraft.ChatFormatting.LIGHT_PURPLE
import net.minecraft.ChatFormatting.RED
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.mod.SBO.mc
import net.sbo.mod.overlays.DianaOverlay
import net.sbo.mod.partyfinder.PartyFinderManager
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.settings.categories.Debug
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.overlay.CHAT_SCREEN_FILTER
import net.sbo.mod.utils.overlay.OverlayEditScreen
import net.sbo.mod.utils.overlay.OverlayExamples
import net.sbo.mod.utils.overlay.OverlayTextLine
import java.util.EnumMap
import java.util.TreeMap
import java.util.UUID
import java.util.regex.Pattern
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import net.sbo.mod.utils.TextUtil
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.settings.categories.ChatSettings

/**
 * While a rare mob is around, lists the party with who lootshared it: red until they sent the
 * lootshare party message from [LootshareDisplay] (ends in its marker), aqua after. Whoever shared the
 * mob's coords in party chat is shown as the spawner, they always get the loot.
 */
@SboModule
object LootshareParty : DianaOverlay<LootshareParty.View>("lootshareParty", Trackers.TrackerLook.LOOTSHARE, { RareMobs.lootsharePartyOverlay },
    y = 60f,
    allowedScreens = listOf(CHAT_SCREEN_FILTER),
    extraCondition = { true },
    exampleLines = OverlayExamples.lootsharePartyExample
) {
    // Messages up to this long before the mob showed up still count, the spawn share usually comes first
    private val MESSAGE_LEAD_NS = TimeUnit.SECONDS.toNanos(30L)
    // How long the overlay stays after the last rare mob is gone
    private val LINGER_NS = TimeUnit.SECONDS.toNanos(2L)

    private val partyChatRegex = Pattern.compile("^§9[^§]+ §[0-9a-fk-or]> (.*?)(?:§[0-9a-fk-or])*: ?(.*)$")
    // Older SBO versions send "[SBO] Lootshared <mob>!", newer ones any text ending in the marker
    private val lootsharedRegex = Regex("""^\[SBO] Lootshared .+!$|.*${Regex.escape(LootshareDisplay.MARKER)}$""")
    // The rare mob share from DianaMobDetect.onRareSpawn: "x: 1, y: 2, z: 3 | King Minos"
    private val spawnShareRegex = Regex("""x: -?\d+, y: -?\d+, z: -?\d+ \| (.+)$""")

    private val names = PartyNames(
        tabName = { mc.connection?.getPlayerInfo(it)?.profile?.name() },
        fetch = { id ->
            val resolver = mc.services().profileResolver()
            CompletableFuture.supplyAsync({ resolver.fetchById(id).orElse(null)?.name() }, Util.nonCriticalIoPool())
        }
    )
    private val notification = LootshareNotification()
    private var partySession = -1L
    private val lootshared = TreeMap<String, Long>(String.CASE_INSENSITIVE_ORDER)
    private var spawner: String? = null
    private val pendingSpawns = PendingSpawns(MESSAGE_LEAD_NS)
    private var encounterId = 0L
    private var startNanos = 0L
    private var lastMobNanos = 0L

    internal enum class Status { SPAWNED, SHARED, MISSING }

    // What update() last found, empty while the overlay is hidden
    private var shownMobs: List<RareMob>? = null
    private var members: List<Pair<String, Status>> = emptyList()

    fun init() {
        initOverlays()

        Register.onChatMessageCancelable(partyChatRegex) { _, match ->
            syncParty()
            val sender = TextUtil.getPlayerName(match.group(1))
            val text = match.group(2).removeFormatting().trim()
            val now = System.nanoTime()
            val enabled = RareMobs.lootsharePartyOverlay
            when {
                lootsharedRegex.matches(text) -> {
                    if (enabled) lootshared[sender] = now
                    return@onChatMessageCancelable ChatSettings.HiddenMessage.LOOTSHARE !in ChatSettings.hideMessages
                }
                enabled -> {
                    val mobName = spawnShareRegex.find(text)?.groupValues?.get(1) ?: return@onChatMessageCancelable true
                    RareMob.fromName(mobName)?.let { pendingSpawns.record(it, sender, now) }
                }
            }
            true
        }

        Register.onTick(5) { update() }
    }

    private fun syncParty() {
        val session = PartyFinderManager.partyChatSession
        if (session == partySession) return
        partySession = session
        names.clear()
        lootshared.clear()
        spawner = null
        pendingSpawns.clear()
    }

    private fun update() {
        syncParty()
        val now = System.nanoTime()
        val enabled = RareMobs.lootsharePartyOverlay
        // Resolve other lobbies before the first encounter, even when no one has spoken.
        if (enabled) names.update(PartyFinderManager.currentPartyMembers, Player.getUUID(), now)
        val newest = if (enabled) LootshareDisplay.newestEncounter else null
        if (!enabled) {
            lastMobNanos = 0L
            encounterId = 0L
            lootshared.clear()
            spawner = null
            pendingSpawns.clear()
        } else if (newest != null) {
            if (lastMobNanos == 0L || newest.id != encounterId) {
                // A new target can arrive during linger or while the previous one is still loaded.
                if (lastMobNanos != 0L) lootshared.clear()
                startNanos = now
                encounterId = newest.id
                spawner = null
            }
            // Consume only this type, whether chat arrived before or after detection.
            if (spawner == null && !LootshareDisplay.ownsEncounter(encounterId)) {
                spawner = pendingSpawns.consume(newest.type, now)
            }
            lastMobNanos = now
        } else if (lastMobNanos != 0L && now - lastMobNanos > LINGER_NS) {
            lastMobNanos = 0L
            lootshared.clear()
            spawner = null
        }

        if (lastMobNanos == 0L || !(PartyFinderManager.isInParty || Debug.lootshareDisplayTest)) {
            shownMobs = null
            members = emptyList()
        } else {
            shownMobs = LootshareDisplay.rareMobsAround.distinct()
            members = names.members(Player.getName()).map { it to memberStatus(it, now) }
            if (RareMobs.everyoneLootsharedNotification && PartyFinderManager.isInParty) {
                notification.update(encounterId, members, BurrowDetector.pendingUseSpadeTitle != null,
                    sound = {
                        mc.player?.let { player ->
                            mc.level?.playSound(player, player.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 1f, 1f)
                        }
                    },
                    title = { Chat.showTitle("§aEveryone Lootshared", "", 0, 25, 10) }
                )
            }
        }
        updateLines()
    }

    private fun memberStatus(name: String, now: Long): Status {
        val isSelf = name.equals(Player.getName(), ignoreCase = true)
        val spawned = if (LootshareDisplay.ownsEncounter(encounterId)) isSelf else name.equals(spawner, ignoreCase = true)
        return when {
            spawned -> Status.SPAWNED
            isSelf && LootshareDisplay.lootsharedEncounter(encounterId) || lootshared.isRecent(name, now) -> Status.SHARED
            else -> Status.MISSING
        }
    }

    override fun generateLines(): List<OverlayTextLine> {
        val mobs = shownMobs ?: return emptyList()
        val header = mobs.joinToString("§7, §d") { it.display }.ifEmpty { "gone" }
        val lines = mutableListOf(OverlayTextLine("§6Lootshare §7- §d$header"))
        members.forEach { (name, status) ->
            lines += OverlayTextLine(when (status) {
                Status.SPAWNED -> "§d$name §7(spawned)"
                Status.SHARED -> "§b$name ✔"
                Status.MISSING -> "§c$name ✖"
            })
        }
        return lines
    }

    data class View(val mobs: String, val rows: List<Row>)

    override fun view(): View {
        // An example in /sboguis while no rare mob is around, so it can be placed
        val mobs = shownMobs ?: return if (mc.gui.screen() is OverlayEditScreen) EXAMPLE else View("", emptyList())
        return View(mobs.joinToString(", ") { it.display }.ifEmpty { "Gone" }, members.map { (name, status) -> memberRow(name, status) })
    }

    private fun memberRow(name: String, status: Status): Row {
        val (color: ChatFormatting, value: String) = when (status) {
            Status.SPAWNED -> LIGHT_PURPLE to "Spawned"
            Status.SHARED -> AQUA to "✔"
            Status.MISSING -> RED to "✖"
        }
        return Row(null, name, color, value, valueClass = colorClass(color))
    }

    private val EXAMPLE = View(RareMob.KING.display, listOf(
        memberRow("Saotzuri", Status.SPAWNED),
        memberRow("Friend", Status.SHARED),
        memberRow("OtherFriend", Status.MISSING)
    ))

    override fun NodeBuilder.content(view: View) {
        if (view.rows.isEmpty() && view.mobs.isEmpty()) return
        tracker("lootshare") {
            head("Lootshare") { badge(view.mobs, extraClass = "mob") }
            view.rows.forEach { row(it) }
        }
    }

    private fun Map<String, Long>.isRecent(key: String, now: Long): Boolean {
        val sent = this[key] ?: return false
        return sent >= startNanos - MESSAGE_LEAD_NS && sent <= now
    }
}

internal class LootshareNotification {
    private var sounded = 0L
    private var shown = 0L

    fun update(
        id: Long, rows: List<Pair<String, LootshareParty.Status>>, spadePending: Boolean,
        sound: () -> Unit, title: () -> Unit
    ) {
        // Encounter IDs increase, but an older mob can become the newest again.
        if (id <= shown || id < sounded || rows.size < 2) return
        if (rows.any { it.second == LootshareParty.Status.MISSING } || rows.none { it.second == LootshareParty.Status.SHARED }) return
        if (id != sounded) {
            sounded = id
            sound()
        }
        if (!spadePending) {
            shown = id
            title()
        }
    }
}

internal class PartyNames(
    private val tabName: (UUID) -> String?,
    private val fetch: (UUID) -> CompletableFuture<String?>
) {
    private class Member(val id: UUID) {
        var name: String? = null
        var lookup: CompletableFuture<String?>? = null
        var failedAt: Long? = null
    }

    private var roster: List<String>? = null
    private var others = emptyMap<String, Member>()
    private var resolved = false

    fun clear() {
        roster = null
        others = emptyMap()
    }

    fun update(uuids: List<String>, self: UUID, now: Long) {
        // The manager replaces the list on each packet. Drop departed members and their pending results.
        if (roster === uuids && resolved) return
        if (roster !== uuids) {
            roster = uuids
            others = buildMap {
                for (uuid in uuids) {
                    val id = runCatching { UUID.fromString(uuid) }.getOrNull() ?: continue
                    if (id != self) put(uuid, others[uuid] ?: Member(id))
                }
            }
        }
        resolved = true
        for (member in others.values) {
            if (member.name != null) continue
            member.name = tabName(member.id)
            if (member.name != null) continue
            resolved = false
            val lookup = member.lookup
            if (lookup != null) {
                if (!lookup.isDone) continue
                member.lookup = null
                member.name = lookup.getNow(null)
                if (member.name == null) member.failedAt = now
            } else if (member.failedAt?.let { now - it < TimeUnit.MINUTES.toNanos(1) } != true) {
                member.lookup = fetch(member.id).exceptionally { null }
            }
        }
    }

    fun members(self: String?): List<String> = buildList {
        if (self != null) add(self)
        for (member in others.values) add(member.name ?: "[${member.id.toString().take(8)}]")
    }.distinctBy { it.lowercase() }
}

internal class PendingSpawns(private val maxAgeNanos: Long) {
    private data class Announcement(val sender: String, val sentNanos: Long)
    private val latest = EnumMap<RareMob, Announcement>(RareMob::class.java)

    fun record(type: RareMob, sender: String, now: Long) {
        latest[type] = Announcement(sender, now)
    }

    fun consume(type: RareMob, now: Long): String? =
        latest.remove(type)?.takeIf { now - it.sentNanos <= maxAgeNanos }?.sender

    fun clear() = latest.clear()
}
