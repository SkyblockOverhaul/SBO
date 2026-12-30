package net.sbo.mod.diana

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap
import it.unimi.dsi.fastutil.ints.IntOpenHashSet
import net.minecraft.client.player.RemotePlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.phys.Vec3
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.achievements.AchievementManager
import net.sbo.mod.diana.achievements.CocoonAchievements
import net.sbo.mod.diana.tracker.Tracker
import net.sbo.mod.partyfinder.PartyFinderManager
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.utils.game.World.isValidEntityInHub
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.chat.Chat.showTitle
import net.sbo.mod.utils.events.TickScheduler.sleep
import net.sbo.mod.utils.SoundHandler.playCustomSound
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.chat.ChatUtils.formattedString
import net.sbo.mod.utils.chat.RetryTag
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.events.DianaEvents
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.SBOEvent
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.entity.DianaMobDeathEvent
import net.sbo.mod.utils.events.impl.entity.EntityLoadEvent
import net.sbo.mod.utils.events.impl.entity.EntityUnloadEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.overlay.Overlay
import net.sbo.mod.utils.overlay.OverlayExamples
import net.sbo.mod.utils.overlay.OverlayTextLine
import net.sbo.mod.utils.waypoint.WaypointManager
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import kotlin.math.roundToInt
import net.sbo.mod.utils.Player as SboPlayer
import net.sbo.mod.utils.TextUtil
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.settings.categories.ChatSettings

@SboModule
object DianaMobDetect {
    private val cocoonedMobRegex = Pattern.compile("^§a§lCAUGHT!.*?You cocooned a (?<name>.+?)!.*$")

    private const val MYTHO_MOB_TYPE_CHAR = ""

    private const val ANNOUNCE_DELAY_MS = 5_000L

    private val NAME_CHECK_TIMEOUT_NS = TimeUnit.SECONDS.toNanos(1L)
    private val OWN_SPAWN_WINDOW_NS = TimeUnit.SECONDS.toNanos(5L)
    private val SCAN_HOLD_WINDOW_NS = TimeUnit.SECONDS.toNanos(5L)
    private val SPHINX_SPAWN_WINDOW_NS = TimeUnit.MINUTES.toNanos(2L)
    internal val COCOON_HATCH_WINDOW_NS = TimeUnit.SECONDS.toNanos(20L)
    private const val OWN_SPAWN_DISTANCE = 20.0

    private data class UnconfirmedMob(val entity: ArmorStand, val spawnTimeNs: Long, val loadPos: Vec3)
    private class TrackedMob(
        val entity: ArmorStand,
        val loadTimeNs: Long,
        val loadPos: Vec3,
        val confirmedAtNs: Long,
        var name: String,
    ) {
        var suppressSpawnAlert = false
        var hpLine: OverlayTextLine? = null
        var lootshareLine: OverlayTextLine? = null
    }
    internal class RareMobShare(val pos: SboVec, val partySession: Long?) {
        private var confirmed = false

        fun confirm(pos: SboVec, fromParty: Boolean, currentPartySession: Long) {
            if (this.pos == pos && fromParty == (partySession != null) &&
                (partySession == null || partySession == currentPartySession)) confirmed = true
        }

        fun wasSharedWith(currentPartySession: Long): Boolean =
            confirmed && (partySession == null || partySession == currentPartySession)
    }

    internal class OwnSpawn(val type: RareMob, val pos: SboVec, val timeNs: Long, val fromCocoon: Boolean = false) {
        val matchWindowNs = when {
            type == RareMob.SPHINX -> SPHINX_SPAWN_WINDOW_NS
            fromCocoon -> COCOON_HATCH_WINDOW_NS
            else -> OWN_SPAWN_WINDOW_NS
        }
        var standUuid: UUID? = null
        var share: RareMobShare? = null
        // The Sphinx question and cocoon hatch can delay the combat stand well after the spawn chat.
        private val candidates = SpawnCandidates(timeNs, useLoadTime = !fromCocoon && type != RareMob.SPHINX)
        val candidateUuids: Set<UUID> get() = candidates.uuids

        fun distanceTo(loadPos: Vec3): Double = pos.distanceTo(loadPos.x, loadPos.y, loadPos.z)

        fun shouldHoldScan(now: Long): Boolean = now - timeNs <= SCAN_HOLD_WINDOW_NS

        fun canMatch(loadTimeNs: Long, confirmedAtNs: Long, now: Long): Boolean =
            now - timeNs <= matchWindowNs && confirmedAtNs - timeNs >= 0 &&
                loadTimeNs - timeNs >= if (fromCocoon) 0L else -NAME_CHECK_TIMEOUT_NS

        fun observeCandidate(uuid: UUID, distance: Double, loadTimeNs: Long, now: Long) =
            candidates.observe(uuid, distance, loadTimeNs, now)

        fun findMatch(now: Long, owned: Set<UUID>, lastChance: Boolean = false): UUID? =
            candidates.findMatches(now, owned, lastChance = lastChance || now - timeNs > matchWindowNs).firstOrNull()

        fun hatchTimeNs(uuid: UUID): Long = candidates.loadTimeNs(uuid)
    }

    private val unconfirmed = Int2ObjectOpenHashMap<UnconfirmedMob>()
    private val tracked = Int2ObjectOpenHashMap<TrackedMob>()
    private val pendingOwnSpawns = mutableListOf<OwnSpawn>()
    // A personal CAUGHT! can also come from a mob someone else dug up. Keep its ownership separate.
    private val otherCocoons = mutableListOf<OwnSpawn>()
    internal val cocoons = CocoonAchievements(AchievementManager::unlockAchievement)
    private val ownStandUuids = mutableSetOf<UUID>()
    private val pendingPartyShares = mutableListOf<ReceivedPartyShare>()
    private val partySharesByStand = mutableMapOf<UUID, PartyShares>()
    private val unresolvedOwnStandUuids = mutableSetOf<UUID>()
    private var latestRareSpawn: OwnSpawn? = null
    private val defeated = IntOpenHashSet()
    private val warned = IntOpenHashSet()

    private val mobHpOverlay: Overlay = Overlay(name = "mythosMobHp", x = 10f, y = 10f, exampleView = OverlayExamples.mythosMobHpExample).setCondition { RareMobs.mythosMobHp }
    private val noShurikenOverlay: Overlay = Overlay(name = "noShuriken", x = 10f, y = 10f, scale = 3f, exampleView = OverlayExamples.dianaStarlessMobExample).setCondition { RareMobs.noShurikenOverlay }
    private val nextMobLines = ArrayList<OverlayTextLine>()
    private val noShurikenLines = listOf(OverlayTextLine("§c§lNO SHURIKEN!"))
    private var showingNoShuriken = false


    private val kingHitsRegex = """(?:§[0-9a-fk-or])*.*?(\d+)\s+Hits.*""".toRegex()

    internal val rareMobNames: Set<String> = RareMob.entries.mapTo(mutableSetOf()) { it.display }
    private val prefixes = setOf("Empyrean", "Exalted", "Runic", "Venerable", "Stalwart", "Blessed")

    private fun fallbackRemovePrefix(mobName: String): String {
        return prefixes.firstOrNull { mobName.startsWith("$it ") }
            ?.let { mobName.removePrefix("$it ") }
            ?: mobName
    }

    private fun findKingHits(name: String): MatchResult? {
        if (!World.isInHub()) return null
        if (!name.contains("Hits")) return null
        if (name.contains("Jerry")) return null
        return kingHitsRegex.find(name)
    }

    internal fun isKingHitPhase(name: String) =
        findKingHits(name) != null

    private class HealthCache(private val name: String) {
        private var parsed = false
        private var cached: Double? = null

        fun get(): Double? {
            if (!parsed) {
                cached = parseHealthFromName(name)
                parsed = true
            }

            return cached
        }
    }

    /**
     * Essentially equal to the old version based on healthRegex = """([0-9]+(?:\.[0-9]+)?[MK]?)§f/""".toRegex(), but without the expensive Regex machinery.
     */
    private fun parseHealthFromName(name: String): Double? {
        var i = 0

        while (i < name.length) {
            if (name[i] !in '0'..'9') {
                i++
                continue
            }

            val start = i

            // Integer portion.
            while (i < name.length && name[i] in '0'..'9') {
                i++
            }

            // Optional decimal portion.
            if (i + 1 < name.length && name[i] == '.' && name[i + 1] in '0'..'9') {
                i++

                while (i < name.length && name[i] in '0'..'9') {
                    i++
                }
            }

            val numberEnd = i

            // Optional multiplier.
            val multiplier = when {
                i < name.length && name[i] == 'M' -> {
                    i++
                    1_000_000.0
                }
                i < name.length && name[i] == 'K' -> {
                    i++
                    1_000.0
                }
                else -> 1.0
            }

            if (name.startsWith("§f/", i)) {
                return name.substring(start, numberEnd).toDoubleOrNull()?.times(multiplier)
            }

            // Regex.find also tries matches beginning inside the previous candidate.
            i = start + 1
        }

        return null
    }

    private fun parseStarFromName(name: String): Boolean = name.contains("") || name.contains("✯") // mf rework update changed the shuriken icon to depend on resourcepack. still check for legacy to keep compatibility with RitualPractice

    private fun shouldAlertForMob(name: String) = RareMob.fromName(name) != null && RareMobs.lowHpAlert && (RareMobs.hpAlert > 0.0 || RareMobs.soundHpAlert > 0.0)

    fun Entity.toDebugString(): String {
        val livingEntity = this as? LivingEntity

        val health = livingEntity?.let {
            " with health ${it.health}/${it.maxHealth}"
        }.orEmpty()

        val dead = livingEntity?.dead

        val passengers = passengers
            .takeIf { it.isNotEmpty() }
            ?.joinToString(", ") { passenger ->
                "${passenger.javaClass.simpleName} (${passenger.name.string})"
            }
            ?.let { " with passengers [$it]" }
            .orEmpty()

        val rider = vehicle
            ?.let {
                " riding ${it.javaClass.simpleName} (${it.name.string})"
            }
            .orEmpty()

        return "Entity with type ${javaClass.simpleName} " +
            "with name ${name.string} " +
            "id=$id, tickCount=$tickCount, " +
            "uuidVersion=${uuid.version()}, " +
            "dead=$dead, " +
            "isAlive=$isAlive, " +
            "isInvisible=$isInvisible" +
            "$health$passengers$rider " +
            "at x=$x,y=$y,z=$z" + if (this is RemotePlayer && DianaMobBodies.isDianaPlayer(this)) {
                " old=($xo,$yo,$zo) yaw=$yRot pitch=$xRot head=$yHeadRot hurtTime=$hurtTime deathTime=$deathTime" +
                    " vehicle=${vehicle?.id} passengers=${this.passengers.map { it.id }} " + DianaMobBodies.debug(this)
            } else if (this is ArmorStand && BleedCounter.matches(customName?.string)) {
                " " + DianaMobBodies.debugBleeds(this)
            } else ""
    }

    fun init() {
        mobHpOverlay.init()
        noShurikenOverlay.init()

        Register.command("sbodebugentities") {
            val level = mc.level ?: return@command

            level.entitiesForRendering().forEach { entity ->
                Chat.chat("§6[SBO] §e${entity.toDebugString()}")
            }
        }

        Register.onChatMessageCancelable(
            cocoonedMobRegex
        ) { _, matchResult ->
            val name = matchResult.group("name")
            val cleanName = name.removeFormatting()

            val rare = RareMob.fromName(cleanName)
            val isRare = rare != null
            val displayName =
                rare?.display ?: fallbackRemovePrefix(cleanName) // rare.display returns already without prefix; otherwise the fallback would remove the prefix

            var wasShared = false
            if (rare != null) {
                val now = System.nanoTime()
                cocoons.caught(rare, now)
                if (Tracker.lastSpawnedMob != displayName) {
                    otherCocoons.add(OwnSpawn(rare, SboPlayer.getLastPosition(), now, fromCocoon = true))
                }
            }
            // Check if cocooned mob is a diana mob by checking if it's either a rare mob or has the diana mob prefix like empyrean, then check if it is same as the last spawned mob of the player. The check is needed because otherwise we could track a rare mob someone else spawned and the player cocooned.
            if ((isRare || prefixes.any { cleanName.startsWith("$it ") }) && Tracker.lastSpawnedMob == displayName) {
                if (rare != null) {
                    latestRareSpawn?.takeIf { it.type == rare }?.let { spawn ->
                        wasShared = spawn.share?.wasSharedWith(PartyFinderManager.partyChatSession) == true
                        latestRareSpawn = null
                        if (pendingOwnSpawns.remove(spawn)) {
                            // A fast kill can beat the half-second wait for ownership confirmation.
                            if (spawn.fromCocoon) spawn.findMatch(System.nanoTime(), ownStandUuids, lastChance = true)?.let {
                                cocoons.hatched(rare, it, spawn.hatchTimeNs(it))
                            }
                            rememberUnresolvedCandidates(spawn)
                        }
                    }
                    // Rare mob kill time hook
                    RareMobKillTime.onCocoonCaught(displayName)
                }

                // Count as a new spawned mob, exactly as if it was received as spawned by a regular burrow, so that achievements and mob tracking work.
                // This will give an error in chat if we pass a string that matches no mob name in the tracker handler code.
                Tracker.trackMobOnSpawnAndSave(displayName, fromCocoon = true)
            }

            if (rare != null) announceCocoon(rare, wasShared)
            ChatSettings.HiddenMessage.COCOON !in ChatSettings.hideMessages
        }

        Register.onTick(20) {
            if (partySharesByStand.isNotEmpty()) prunePartyShares(System.nanoTime())
        }

        Register.onTick {
            val world = mc.level
            val player = mc.player
            val inHub = World.isInHub()

            if (player == null || world == null || !inHub) {
                DianaMobBodies.clear()
                unconfirmed.clear()
                tracked.clear()
                pendingOwnSpawns.clear()
                otherCocoons.clear()
                cocoons.clear()
                ownStandUuids.clear()
                partySharesByStand.clear()
                pendingPartyShares.clear()
                unresolvedOwnStandUuids.clear()
                latestRareSpawn = null
                defeated.clear()
                warned.clear()
                mobHpOverlay.clearLines()
                noShurikenOverlay.clearLines()
                showingNoShuriken = false
                return@onTick
            }

            val unconfirmedIterator = unconfirmed.int2ObjectEntrySet().fastIterator()
            val now = System.nanoTime()

            while (unconfirmedIterator.hasNext()) {
                val entry = unconfirmedIterator.next()
                val id = entry.intKey
                val data = entry.value
                val entity = data.entity
                val spawnTime = data.spawnTimeNs

                if (!entity.isValidEntityInHub()) {
                    unconfirmedIterator.remove()
                    continue
                }

                val name = entity.customName?.formattedString()
                if (name != null && "Bleeds" in name) DianaMobBodies.observeBleeds(entity)
                if (inHub && name != null && (hasMythoMobTypeChar(name) || isKingHitPhase(name))) {
                    tracked[id] = TrackedMob(entity, spawnTime, data.loadPos, now, name)
                    unconfirmedIterator.remove()
                } else if (now - spawnTime > NAME_CHECK_TIMEOUT_NS &&
                    !awaitingSphinxName(data, name, now)
                ) {
                    unconfirmedIterator.remove()
                }
            }

            matchSpawns(pendingOwnSpawns, now, own = true)
            if (otherCocoons.isNotEmpty()) matchSpawns(otherCocoons, now, own = false)
            if (pendingPartyShares.isNotEmpty()) matchPartyShares(now)

            var closestStarlessMob: ArmorStand? = null
            var closestDistanceSq = Double.MAX_VALUE
            DianaMobBodies.begin(world)
            val trackedIterator = tracked.int2ObjectEntrySet().fastIterator()

            while (trackedIterator.hasNext()) {
                val entry = trackedIterator.next()
                val id = entry.intKey
                val mob = entry.value
                val armorStand = mob.entity

                if (!armorStand.isValidEntityInHub()) {
                    trackedIterator.remove()
                    warned.remove(id)
                    defeated.remove(id)
                    continue
                }

                val name = armorStand.customName?.formattedString()
                if (name == null) {
                    trackedIterator.remove()
                    warned.remove(id)
                    defeated.remove(id)
                    continue
                }

                val hasMythoType = hasMythoMobTypeChar(name)
                val kingHitsMatch = findKingHits(name)

                if (!hasMythoType && kingHitsMatch == null) {
                    trackedIterator.remove()
                    warned.remove(id)
                    defeated.remove(id)
                    continue
                }

                mob.name = name
                if (id !in defeated) DianaMobBodies.observe(armorStand, name, kingHitsMatch != null)
                val health = HealthCache(name)

                checkDianaMob(armorStand, name, id, hasMythoType, kingHitsMatch, health)?.let { text ->
                    val line = mob.hpLine ?: OverlayTextLine(text, centered = true).also { mob.hpLine = it }
                    line.text = text
                    nextMobLines.add(line)
                    LootshareDisplay.overlayStatus(armorStand)?.let { status ->
                        val statusLine = mob.lootshareLine
                            ?: OverlayTextLine(status, centered = true).also { mob.lootshareLine = it }
                        statusLine.text = status
                        nextMobLines.add(statusLine)
                    }
                }

                val result = checkStarlessMob(
                    armorStand,
                    name,
                    id,
                    player,
                    closestStarlessMob,
                    closestDistanceSq,
                    health
                )
                closestStarlessMob = result.first
                closestDistanceSq = result.second
            }

            DianaMobBodies.finish()
            mobHpOverlay.setLinesIfChanged(nextMobLines)
            nextMobLines.clear()

            val showNoShuriken = closestStarlessMob != null
            if (showNoShuriken != showingNoShuriken) {
                showingNoShuriken = showNoShuriken
                if (showNoShuriken) noShurikenOverlay.setLines(noShurikenLines)
                else noShurikenOverlay.clearLines()
            }
        }
    }

    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) {
        DianaMobBodies.clear()
        pendingOwnSpawns.clear()
        otherCocoons.clear()
        cocoons.clear()
        ownStandUuids.clear()
        partySharesByStand.clear()
        pendingPartyShares.clear()
        unresolvedOwnStandUuids.clear()
        latestRareSpawn = null
    }

    // A Sphinx health stand can appear or gain its combat name after the question.
    private fun awaitingSphinxName(stand: UnconfirmedMob, name: String?, now: Long): Boolean =
        (name == null || RareMob.fromName(name) == RareMob.SPHINX) && pendingOwnSpawns.any {
            it.type == RareMob.SPHINX && it.canMatch(stand.spawnTimeNs, now, now) && it.distanceTo(stand.loadPos) <= OWN_SPAWN_DISTANCE
        }

    private fun OwnSpawn.matches(mob: TrackedMob, type: RareMob?, now: Long): Boolean =
        this.type == type && canMatch(mob.loadTimeNs, mob.confirmedAtNs, now) &&
            distanceTo(mob.loadPos) <= OWN_SPAWN_DISTANCE

    private fun matchSpawns(spawns: MutableList<OwnSpawn>, now: Long, own: Boolean) {
        val iterator = spawns.iterator()
        while (iterator.hasNext()) {
            val spawn = iterator.next()
            for (mob in tracked.values) {
                val stand = mob.entity
                if (stand.uuid in ownStandUuids || stand.id in defeated || !stand.isValidEntityInHub() ||
                    !spawn.matches(mob, RareMob.fromName(mob.name), now)
                ) continue

                if (own) mob.suppressSpawnAlert = true
                spawn.observeCandidate(stand.uuid, spawn.distanceTo(mob.loadPos), mob.loadTimeNs, now)
            }
            val standUuid = spawn.findMatch(now, ownStandUuids)
            if (standUuid != null) {
                iterator.remove()
                if (spawn.fromCocoon) cocoons.hatched(spawn.type, standUuid, spawn.hatchTimeNs(standUuid))
                if (!own) continue
                spawn.standUuid = standUuid
                ownStandUuids.add(standUuid)
                spawn.share?.let { rememberPartyShare(standUuid, it) }
                unresolvedOwnStandUuids.remove(standUuid)
                WaypointManager.onRareMobOwnershipConfirmed(spawn.type, standUuid)
            } else if (now - spawn.timeNs > spawn.matchWindowNs) {
                if (own) rememberUnresolvedCandidates(spawn)
                iterator.remove()
            }
        }
    }

    private fun rememberUnresolvedCandidates(spawn: OwnSpawn) {
        spawn.candidateUuids.filterTo(unresolvedOwnStandUuids) { it !in ownStandUuids }
    }

    internal enum class RareMobOwnership { OWN, POSSIBLY_OWN, OTHER }

    internal class ReceivedPartyShare(val type: RareMob, val pos: SboVec, val session: Long, val receivedAt: Long) {
        fun canReport(currentSession: Long, ownership: RareMobOwnership?, receiveEnabled: Boolean): Boolean =
            receiveEnabled && session == currentSession && ownership == RareMobOwnership.OTHER

        fun expired(now: Long, currentSession: Long): Boolean =
            session != currentSession || now - receivedAt > TimeUnit.SECONDS.toNanos(45)

        fun matches(mobType: RareMob?, loadedAt: Long, loadPos: Vec3): Boolean =
            type == mobType && loadedAt >= receivedAt - OWN_SPAWN_WINDOW_NS &&
                pos.distanceTo(loadPos.x, loadPos.y, loadPos.z) <= OWN_SPAWN_DISTANCE
    }

    internal fun receivePartyShare(type: RareMob, pos: SboVec) {
        if (!World.isInHub() || !PartyFinderManager.isInParty) return
        pendingPartyShares.add(ReceivedPartyShare(type, pos, PartyFinderManager.partyChatSession, System.nanoTime()))
    }

    private fun matchPartyShares(now: Long) {
        pendingPartyShares.removeIf { share ->
            if (!RareMobs.receiveRareMob || share.type !in RareMobs.ReceiveMobs ||
                share.expired(now, PartyFinderManager.partyChatSession)
            ) return@removeIf true
            val candidates = tracked.values.filter { mob ->
                mob.entity.isValidEntityInHub() && mob.entity.id !in defeated &&
                    share.matches(RareMob.fromName(mob.name), mob.loadTimeNs, mob.loadPos)
            }
            // Consume ambiguous shares too. Losing one candidate later cannot identify the original mob.
            candidates.singleOrNull()?.let { sharesFor(it.entity.uuid, share.session).received = share }
            candidates.isNotEmpty()
        }
    }

    internal class PartyShares(val session: Long) {
        var sent: RareMobShare? = null
        var received: ReceivedPartyShare? = null
        private var missingSince: Long? = null

        // A stand can briefly disappear and reload with the same UUID during a fight.
        fun expired(now: Long, currentSession: Long, active: Boolean): Boolean {
            if (session != currentSession) return true
            if (active) missingSince = null
            else if (missingSince == null) missingSince = now
            return missingSince?.let { now - it > LootshareDisplay.RESPAWN_WINDOW_NS } == true
        }
    }

    private fun sharesFor(uuid: UUID, session: Long): PartyShares {
        val existing = partySharesByStand[uuid]
        if (existing?.session == session) return existing
        return PartyShares(session).also { partySharesByStand[uuid] = it }
    }

    private fun rememberPartyShare(uuid: UUID, share: RareMobShare) {
        val session = share.partySession ?: return
        if (session == PartyFinderManager.partyChatSession) sharesFor(uuid, session).sent = share
    }

    private fun prunePartyShares(now: Long) {
        val session = PartyFinderManager.partyChatSession
        partySharesByStand.entries.removeIf { (uuid, shares) ->
            val active = tracked.values.any { it.entity.uuid == uuid && it.entity.id !in defeated } ||
                LootshareDisplay.awaitingDamage(uuid)
            shares.expired(now, session, active)
        }
    }

    // A delayed or queued message keeps its own evidence after the stand leaves the index.
    internal fun partyShares(stand: ArmorStand): PartyShares? = partySharesByStand[stand.uuid]

    internal fun canReportPartyDamage(shares: PartyShares, stand: ArmorStand, type: RareMob, ownership: RareMobOwnership?): Boolean {
        if (stand.level() !== mc.level || !World.isInHub()) return false
        val session = PartyFinderManager.partyChatSession
        if (shares.session != session) return false
        if (shares.sent?.wasSharedWith(session) == true) return true
        val received = shares.received ?: return false
        if (ownership != RareMobOwnership.OTHER || received.type != type) return false
        val currentOwnership = rareMobOwnership(stand, type, System.nanoTime()) ?: ownership
        return received.canReport(session, currentOwnership, RareMobs.receiveRareMob && type in RareMobs.ReceiveMobs)
    }

    /** A missing result means the stand has yet to be tracked or has already unloaded. */
    internal fun rareMobOwnership(stand: ArmorStand, type: RareMob, now: Long): RareMobOwnership? {
        if (stand.level() !== mc.level) return null
        if (stand.uuid in ownStandUuids) return RareMobOwnership.OWN
        val mob = tracked[stand.id]?.takeIf { it.entity === stand }
        if (stand.uuid in unresolvedOwnStandUuids || pendingOwnSpawns.any {
                stand.uuid in it.candidateUuids || mob != null && it.matches(mob, type, now)
            }
        ) return RareMobOwnership.POSSIBLY_OWN
        if (mob == null) return null
        return RareMobOwnership.OTHER
    }

    internal enum class RareMobScanStatus { OWN, WAITING, POSSIBLY_OWN, OTHER }

    internal fun rareMobScanStatus(stand: ArmorStand, type: RareMob, now: Long): RareMobScanStatus {
        if (stand.level() !== mc.level) return RareMobScanStatus.OTHER
        if (stand.uuid in ownStandUuids) return RareMobScanStatus.OWN
        val mob = tracked[stand.id]?.takeIf { it.entity === stand } ?: return RareMobScanStatus.OTHER
        if (pendingOwnSpawns.any { it.shouldHoldScan(now) && it.matches(mob, type, now) }) return RareMobScanStatus.WAITING
        return if (mob.suppressSpawnAlert) RareMobScanStatus.POSSIBLY_OWN else RareMobScanStatus.OTHER
    }

    internal fun confirmRareMobShare(type: RareMob, pos: SboVec, fromParty: Boolean) {
        val spawn = latestRareSpawn?.takeIf { it.type == type } ?: return
        spawn.share?.confirm(pos, fromParty, PartyFinderManager.partyChatSession)
    }

    @SboEvent
    fun onEntityLoad(event: EntityLoadEvent) {
        DianaMobBodies.load(event.entity)
        val entity = event.entity as? ArmorStand ?: return
        val id = entity.id

        // Remove on spawn, in case a newly-spawned mob has the same id as a previously-despawned mob. IDs are only guaranteed unique in the sense that two loaded entities can not have the same ID - a newly spawned one can get a previously despawned entity's ID.
        unconfirmed.remove(id)
        tracked.remove(id)
        warned.remove(id)
        defeated.remove(id)

        // Missing rare mobs spawned directly after warping to Hub is an acceptable trade-off compared to pointlessly tracking unconfirmed mobs in every other island and risking memory leaks.
        if (World.isInHub()) {
            unconfirmed[id] = UnconfirmedMob(entity, System.nanoTime(), entity.position())
        }
    }

    @SboEvent
    fun onEntityUnload(event: EntityUnloadEvent) {
        DianaMobBodies.unload(event.entity)
        val stand = event.entity as? ArmorStand ?: return
        val id = stand.id
        val trackedStand = tracked.remove(id)
        val pendingStand = unconfirmed.remove(id)
        if ((trackedStand?.entity === stand || pendingStand?.entity === stand) && id !in defeated &&
            World.isInHub() && mc.player != null && stand.level() === mc.level) {
            val name = stand.customName?.formattedString()
            if (name != null && hasMythoMobTypeChar(name) && !isKingHitPhase(name) && parseHealthFromName(name) == 0.0) {
                emitDeath(stand, name)
            }
        }
        warned.remove(id)
        defeated.remove(id)
    }

    private fun emitDeath(stand: ArmorStand, name: String) {
        if (!defeated.add(stand.id)) return
        RareMob.fromName(name)?.let { cocoons.died(it, stand.uuid, System.nanoTime()) }
        if (latestRareSpawn?.standUuid == stand.uuid) latestRareSpawn = null
        warned.remove(stand.id)
        SBOEvent.emit(DianaMobDeathEvent(name, stand))
    }

    private fun hasMythoMobTypeChar(name: String): Boolean = name.contains("§2$MYTHO_MOB_TYPE_CHAR") || name.contains("§2✿")

    private fun checkDianaMob(
        entity: ArmorStand,
        name: String,
        id: Int,
        hasMythoType: Boolean,
        kingHitsMatch: MatchResult?,
        health: HealthCache
    ): String? {
        if (name.isEmpty()) return null

        kingHitsMatch?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
            return "§6King Minos §7- §5$it Hits"
        }

        if (!hasMythoType) return null

        val parsedHealth = health.get()

        if (parsedHealth != null) {
            maybeTriggerHealthAlert(name, id, parsedHealth)

            if (parsedHealth <= 0.0) emitDeath(entity, name)
        }

        return name
    }

    private fun checkStarlessMob(
        entity: ArmorStand,
        name: String,
        id: Int,
        player: Player,
        currentClosest: ArmorStand?,
        currentDistanceSq: Double,
        health: HealthCache
    ): Pair<ArmorStand?, Double> {
        if (id in defeated) return currentClosest to currentDistanceSq
        val mobType = RareMob.fromName(name) ?: return currentClosest to currentDistanceSq

        val shouldCheck = mobType in RareMobs.NoShurikenMobs

        if (!shouldCheck) return currentClosest to currentDistanceSq
        if (parseStarFromName(name)) return currentClosest to currentDistanceSq

        val parsedHealth = health.get()
        if (parsedHealth != null && parsedHealth <= 0.0) return currentClosest to currentDistanceSq

        val distSq = player.distanceToSqr(entity)
        return if (distSq < currentDistanceSq) {
            entity to distSq
        } else {
            currentClosest to currentDistanceSq
        }
    }

    private fun announceCocoon(mob: RareMob, wasShared: Boolean) {
        val mobName = mob.display
        if (RareMobs.announceCocoon && wasShared) {
            // The cocoon party message only gets sent if share rare mob was on for the mob, mob was on the list of mobs to share, and the coordinates of the rare mob was sent before. The cocoon title and custom sound still play, so the cocooner knows they cocooned a rare mob eitherway. This avoids unnecessary communication for cocooning a rare mob that was explicitly opt-out'ed from being shared by the user.
            Chat.pc("[SBO] Cocooned a $mobName!")
        }

        if (RareMobs.cocoonTitle) {
            showTitle("§r§6§l<§b§l§kO§6§l> §b§lCOCOON! §6§l<§b§l§kO§6§l>", "§b$mobName", 10, 40, 10)
        }

        // Play the custom sound if the user set one, not conditioned on the title or party announcement.
        playCustomSound(DataManager.soundSettingsData.cocoonSound, volume = DataManager.soundSettingsData.cocoonVolume)
    }

    private fun maybeTriggerHealthAlert(name: String, id: Int, health: Double) {
        if (id in defeated || id in warned) return
        if (!shouldAlertForMob(name)) return
        val hpThreshold = if (RareMobs.hpAlert > 0.0) RareMobs.hpAlert * 1_000_000 else 0.0
        val soundHpThreshold = if (RareMobs.soundHpAlert > 0.0) RareMobs.soundHpAlert * 1_000_000 else 0.0

        if (health <= soundHpThreshold && soundHpThreshold > 0.0) {
            when (RareMob.fromName(name)) {
                RareMob.INQ -> playCustomSound(DataManager.soundSettingsData.lowInqHpSound, DataManager.soundSettingsData.lowInqHpVolume)
                RareMob.KING ->  playCustomSound(DataManager.soundSettingsData.lowKingHpSound, DataManager.soundSettingsData.lowKingHpVolume)
                RareMob.SPHINX -> playCustomSound(DataManager.soundSettingsData.lowSphinxHpSound, DataManager.soundSettingsData.lowSphinxHpVolume)
                RareMob.MANTICORE -> playCustomSound(DataManager.soundSettingsData.lowMantiHpSound, DataManager.soundSettingsData.lowMantiHpVolume)
                else -> {}
            }

            warned.add(id)
        }

        if (health <= hpThreshold && hpThreshold > 0.0) {
            showTitle("§cHP LOW!", null, 10, 40, 10)
            warned.add(id)
        }
    }

    fun onRareSpawn(mob: String, fromCocoon: Boolean) {
        val mobType: RareMob = when (mob) {
            RareMob.INQ.display -> RareMob.INQ
            RareMob.KING.display -> RareMob.KING
            RareMob.SPHINX.display -> RareMob.SPHINX
            RareMob.MANTICORE.display -> RareMob.MANTICORE
            else -> null
        } ?: return

        val mobDisplayName = WaypointManager.notifyRareMob("", mobType, true, true)

        val playerPos = SboPlayer.getLastPosition()
        val now = System.nanoTime()
        val digPos = if (fromCocoon) null else DianaEvents.takeRareSpawnDigPosition(now)
        if (!fromCocoon) cocoons.dug(mobType)
        val spawn = OwnSpawn(mobType, digPos ?: playerPos, now, fromCocoon)
        latestRareSpawn = spawn
        pendingOwnSpawns.add(spawn)
        val groundedPos = WaypointManager.floorToGround(playerPos)

        val waypoint = WaypointManager.addRareMobWaypoint(
            player = SboPlayer.getName().orEmpty(),
            pos = groundedPos,
            mobType = mobType,
            mobDisplayName = mobDisplayName,
            isOwnSpawn = true,
            showOwner = false
        )

        if (mobType == RareMob.SPHINX && waypoint != null) {
            // Keep the spawn waypoint through the question phase, when there may be no health stand.
            waypoint.preventStaleRareMobRemoval = true
        }

        if (RareMobs.shareRareMob) {
            if (mobType !in RareMobs.ShareMobs) return

            val x = groundedPos.x.roundToInt()
            val y = groundedPos.y.roundToInt()
            val z = groundedPos.z.roundToInt()
            val sentPos = SboVec(x.toDouble(), y.toDouble(), z.toDouble())
            val message = "[SBO] x: $x, y: $y, z: $z | $mob"
            val level = mc.level
            val sendIf = { latestRareSpawn === spawn && mc.level === level }
            val retry = RetryTag.retries(message)
            if (RareMobs.shareRareMobInPublicChat) {
                Chat.allChat(message, sendIf, retry) { spawn.share = RareMobShare(sentPos, partySession = null) }
            } else {
                val partySession = PartyFinderManager.partyChatSession
                Chat.pc(message, sendIf, retry) {
                    val share = RareMobShare(sentPos, partySession)
                    spawn.share = share
                    spawn.standUuid?.let { rememberPartyShare(it, share) }
                }
            }
        }

        when (mob) {
            RareMob.INQ.display -> announceSpawn(RareMobs.announceInqText, "inq")
            RareMob.SPHINX.display -> announceSpawn(RareMobs.announceSphinxText, "sphinx")
            RareMob.MANTICORE.display -> announceSpawn(RareMobs.announceMantiText, "manti")
            RareMob.KING.display -> announceSpawn(RareMobs.announceKingText, "king")
        }
    }

    // All lines go out as one message, empty means off
    private fun announceSpawn(lines: Array<String>, mob: String) {
        val text = TextUtil.joinLines(lines)
        if (text.isEmpty()) return
        val message = DropMessages.getSpawnMessage(text, mob)
        sleep(ANNOUNCE_DELAY_MS) { Chat.pc(message) }
    }

    /**
     * Returns confirmed rare Diana mob nametag armor stands regardless of waypoint receive settings.
     */
    internal fun getTrackedRareMobs(): List<Pair<ArmorStand, RareMob>> =
        tracked.values.mapNotNull { trackedMob ->
            val mob = RareMob.fromName(trackedMob.name) ?: return@mapNotNull null
            trackedMob.entity to mob
        }

    /** [loadTimeNs] and [loadPos] are from when the name stand showed up. */
    internal class LiveMob(val stand: ArmorStand, val name: String, val rareMob: RareMob?, val loadTimeNs: Long, val loadPos: Vec3)

    internal fun getLiveMobs(): List<LiveMob> =
        tracked.values.mapNotNull { mob ->
            if (mob.entity.id in defeated) return@mapNotNull null
            val rareMob = RareMob.fromName(mob.name) ?: if (isKingHitPhase(mob.name)) RareMob.KING else null
            LiveMob(mob.entity, mob.name, rareMob, mob.loadTimeNs, mob.loadPos)
        }

    internal fun getKnownDianaMobEntityIds(): IntOpenHashSet =
        IntOpenHashSet(tracked.size + unconfirmed.size).apply {
            addAll(tracked.keys)
            addAll(unconfirmed.keys)
        }
}
