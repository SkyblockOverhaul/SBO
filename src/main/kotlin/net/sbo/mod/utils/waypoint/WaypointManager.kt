package net.sbo.mod.utils.waypoint

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.util.ARGB
import net.minecraft.world.phys.Vec3
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.sbo.mod.diana.RareMob
import net.sbo.mod.diana.RareMobHighlight
import net.sbo.mod.diana.RareMobKillTime
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.DianaMobDetect
import net.sbo.mod.diana.DianaMobDetect.RareMobScanStatus
import net.sbo.mod.diana.burrows.BurrowDetector
import net.sbo.mod.diana.burrows.BurrowRoute
import net.sbo.mod.diana.burrows.ChainTracker
import net.sbo.mod.diana.burrows.DianaChainPersistence
import net.sbo.mod.diana.burrows.TravelTime
import net.sbo.mod.diana.burrows.BurrowType
import net.sbo.mod.diana.guesses.ArrowGuessBurrow
import net.sbo.mod.diana.guesses.SpadeGuessOptimizer
import net.sbo.mod.settings.categories.Burrows
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.settings.categories.Warps
import net.sbo.mod.settings.categories.ChatSettings.patcherWaypoints
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.events.TickScheduler.sleep
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.SoundHandler.playCustomSound
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.chat.RetryTag
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.render.RenderUtils3D
import net.sbo.mod.utils.render.WaypointRenderer
import java.time.Duration
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import net.sbo.mod.diana.DianaState
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.waypoint.WaypointKind.ARROW_GUESS
import net.sbo.mod.utils.waypoint.WaypointKind.ARROW_SUB_GUESS
import net.sbo.mod.utils.waypoint.WaypointKind.OTHER_CHAT_COORDINATES
import net.sbo.mod.utils.waypoint.WaypointKind.DEBUG_WAYPOINT
import net.sbo.mod.utils.waypoint.WaypointKind.DIANA_RARE_MOB
import net.sbo.mod.utils.waypoint.WaypointKind.KNOWN_BURROW
import net.sbo.mod.utils.waypoint.WaypointKind.SPADE_GUESS

private const val RARE_MOB_STALE_TICKS = 20
private const val RARE_MOB_VALIDATION_DISTANCE = 25.0
private const val CLOSE_SPADE_GUESS_DISTANCE = 15.0
private const val MAX_GUESS_CHAIN_LINES = 3

@SboModule
object WaypointManager {
    internal const val SUB_GUESS_LABEL = "Possible"
    private val sharedCoordinatesRegex = Regex("^(?<channel>.*> )?(?<playerName>.+?)[§&][f7]: (?:[§&]r)?(?:\\[SBO\\] )?x: (?<x>[^ ,]+),? y: (?<y>[^ ,]+),? z: (?<z>[^ ,]+)(?<trailing>.*)$")
    private val zeroHealth = Regex("""(?<![\d.,])0+(?:\.0+)?[KMB]?\s*/\s*(?=\d)""")
    private val deathRegex = Regex("""^\s*☠ (?<player>[A-Za-z0-9_]{1,16}) .+$""")
    private val plainSharedCoordinatesRegex = Regex(
        sharedCoordinatesRegex.pattern.replace("[§&][f7]: (?:[§&]r)?", ": ")
    )

    /**
     * The player position in the Patcher coordinates format with [SBO] in front, the [args] of the command after it.
     * SBO reads the prefix since 0.7.2.
     */
    private fun coordsText(args: Array<String>): String {
        val playerPos = Player.getLastPosition()
        val coords = "[SBO] x: ${playerPos.x.roundToInt()}, y: ${playerPos.y.roundToInt() - 1}, z: ${playerPos.z.roundToInt()}"
        return if (args.isNotEmpty()) "$coords | ${args.joinToString(" ")}" else coords
    }

    private fun sharedRareMob(trailing: String): RareMob? =
        RareMob.fromDisplay(RetryTag.strip(trailing).replace("|", "").trim())

    internal fun hasZeroHealth(name: String): Boolean = zeroHealth.containsMatchIn(name)

    private fun parseSharedCoordinates(match: MatchResult): SboVec? {
        val x = match.groups["x"]?.value?.toIntOrNull() ?: return null
        val y = match.groups["y"]?.value?.toIntOrNull() ?: return null
        val z = match.groups["z"]?.value?.toIntOrNull() ?: return null
        return SboVec(x.toDouble(), y.toDouble(), z.toDouble())
    }

    fun handlesChatWaypoint(message: CharSequence): Boolean {
        if (!RareMobs.receiveRareMob && !patcherWaypoints) return false

        val match = plainSharedCoordinatesRegex.matchEntire(message) ?: return false
        if (match.groups["channel"]?.value?.contains("Guild") == true) return false
        if (parseSharedCoordinates(match) == null) return false

        val mob = sharedRareMob(match.groups["trailing"]?.value.orEmpty())
        if (RareMobs.receiveRareMob && mob != null) {
            return mob in RareMobs.ReceiveMobs
        }
        return patcherWaypoints
    }

    private val waypoints = WaypointBuckets()
    private var waypointsChanged = false
        set(value) {
            if (value) ChainTracker.invalidateChainEnds()
            field = value
        }

    internal fun markWaypointsChanged() {
        waypointsChanged = true
    }
    private class PreparedLine(
        val start: Vec3,
        val end: Vec3,
        val color: Int,
        val width: Float
    )
    private var preparedSubGuessLines: List<PreparedLine> = emptyList()
    private var preparedGuessChainLines: List<PreparedLine> = emptyList()

    fun init() {
        Register.command("sbosendping", argName = "message") { args ->
            val text = coordsText(args)
            Chat.pc(text, retry = RetryTag.retries(text))
        }

        Register.command("sbosendcoords", argName = "message") { args ->
            val text = coordsText(args)
            Chat.allChat(text, retry = RetryTag.retries(text))
        }

        Register.onChatMessage(
            sharedCoordinatesRegex
        ) { _, match ->
            val channel = match.groups["channel"]?.value.orEmpty()
            val player = match.groups["playerName"]?.value ?: "Unknown"
            val world = mc.level ?: return@onChatMessage

            val sentPos = parseSharedCoordinates(match) ?: return@onChatMessage
            val pos = floorToGround(world, sentPos)

            val trailing = match.groups["trailing"]?.value.orEmpty()
            val selfName = Player.getName().orEmpty()
            val isOwnShare = selfName.isNotEmpty() &&
                player.removeFormatting().trim().substringAfterLast(' ').equals(selfName, ignoreCase = true)
            if (!channel.contains("Guild")) {
                val mobType = sharedRareMob(trailing)
                if (mobType != null && isOwnShare) {
                    when (channel.removeFormatting().trim()) {
                        "Party >" -> DianaMobDetect.confirmRareMobShare(mobType, sentPos, fromParty = true)
                        "", "All >" -> DianaMobDetect.confirmRareMobShare(mobType, sentPos, fromParty = false)
                    }
                }

                // If mobType is not null, handle it as a rare mob waypoint.
                // Otherwise, the else if falls to patcherWaypoints case.
                if (RareMobs.receiveRareMob && mobType != null) {
                    if (mobType !in RareMobs.ReceiveMobs) return@onChatMessage

                    val existing = getWaypointsOfKind(DIANA_RARE_MOB)
                    if (existing.any { it.rareMobType == mobType && it.rareMobSentBy == player && it.pos.distanceTo(pos) <= 10 }) {
                        return@onChatMessage
                    }

                    if (!isOwnShare && selfName.isNotEmpty() && channel.removeFormatting().trim() == "Party >") {
                        DianaMobDetect.receivePartyShare(mobType, sentPos)
                    }
                    val mobDisplayName = notifyRareMob(player, mobType, isOwnShare)

                    addRareMobWaypoint(
                        player,
                        pos,
                        mobType,
                        mobDisplayName,
                        isOwnShare
                    )
                } else if (patcherWaypoints) {
                    if (RareMobs.OwnWaypoint.COORDINATES in RareMobs.hideOwnWaypoints && isOwnShare) return@onChatMessage

                    addWaypoint(Waypoint(player, pos.x, pos.y, pos.z, kind = OTHER_CHAT_COORDINATES, ttl = 30))
                }
            }
        }

        // The player who dug a rare mob's burrow dying always kills the mob, someone else dying doesn't
        Register.onChatMessage(deathRegex, noFormatting = true) { _, match ->
            if (!World.isInHub()) return@onChatMessage
            val dead = match.groups["player"]?.value ?: return@onChatMessage
            val name = if (dead == "You") Player.getName().orEmpty() else dead
            if (name.isNotEmpty()) removeRareMobWaypointsOfSpawner(name)
        }

        Register.onTick {
            if (World.isInHub() && DianaState.hasSpade && RareMobs.receiveRareMob) {
                updateRareMobWaypoints()
            }

            updateWaypoints()
        }

        LevelRenderEvents.COLLECT_SUBMITS.register(WaypointRenderer)

    }

    private fun <T> MutableSet<T>?.adding(value: T): MutableSet<T> =
        (this ?: linkedSetOf()).apply { add(value) }

    /**
     * Removes the waypoints that are no longer valid, picks the closest one and formats all of them. Every tick, and before
     * the next frame after a waypoint came or went: a guess made between two ticks would only show on the next one.
     */
    private fun updateWaypoints() {
        val inHub = World.isInHub()
        val hasSpade = DianaState.hasSpade

        val knownBurrows = getWaypointsOfKind(KNOWN_BURROW)
        val shovelGuesses = waypoints[SPADE_GUESS]
        val arrowGuesses = waypoints[ARROW_GUESS]

        // These do not change location when using the shovel
        val hasStaticTargets = knownBurrows.isNotEmpty() || !arrowGuesses.isNullOrEmpty()

        // Remove all TTL expired waypoints
        var targetExpired = false
        var expiredArrowPositions: MutableSet<SboVec>? = null
        var expiredBurrowPositions: MutableSet<SboVec>? = null

        val currentTime = System.nanoTime()

        this.forEachWaypoint { waypoint ->
            val observationDeadline = waypoint.dianaObservationDeadline
            val expired = if (observationDeadline != null) currentTime - observationDeadline >= 0
                else waypoint.ttl > 0L && currentTime - waypoint.creationNs > TimeUnit.SECONDS.toNanos(waypoint.ttl)
            if (waypoint.dianaChainIds.isEmpty() && expired) {
                if (waypoint.kind.isBurrowTarget) targetExpired = true
                when (waypoint.kind) {
                    ARROW_GUESS -> expiredArrowPositions = expiredArrowPositions.adding(waypoint.pos.roundLocationToBlock())
                    KNOWN_BURROW -> expiredBurrowPositions = expiredBurrowPositions.adding(waypoint.pos.roundLocationToBlock())
                    else -> Unit
                }
                true
            } else {
                false
            }
        }

        expiredArrowPositions?.forEach(ArrowGuessBurrow::removeFromInternalState)
        expiredBurrowPositions?.forEach(BurrowDetector::removeFromInternalState)
        if (targetExpired) SpadeGuessOptimizer.onTargetsExpired()

        // Burrows and guesses outside the Hub island can never be real.
        if (inHub) {
            var invalidArrowPositions: MutableSet<SboVec>? = null
            var invalidBurrowPositions: MutableSet<SboVec>? = null

            this.forEachWaypoint { waypoint ->
                if (waypoint.preventInvalidRemoval || waypoint.kind == OTHER_CHAT_COORDINATES || waypoint.kind == DIANA_RARE_MOB) {
                    return@forEachWaypoint false
                }

                if (!ArrowGuessBurrow.isInHubBounds(waypoint.pos)) {
                    when (waypoint.kind) {
                        ARROW_GUESS -> invalidArrowPositions = invalidArrowPositions.adding(waypoint.pos.roundLocationToBlock())
                        KNOWN_BURROW -> invalidBurrowPositions = invalidBurrowPositions.adding(waypoint.pos.roundLocationToBlock())
                        else -> Unit
                    }
                    true
                } else {
                    false
                }
            }

            // Do not mutate waypoint lists until forEachWaypoint has finished.
            invalidArrowPositions?.forEach(ArrowGuessBurrow::removeOrMoveFromInternalState)
            invalidBurrowPositions?.forEach(BurrowDetector::removeFromInternalState)
        }

        // Remove shovel guesses pointing to invalid burrow locations
        if (inHub && !shovelGuesses.isNullOrEmpty()) {
            val invalidShovelIterator = shovelGuesses.iterator()
            while (invalidShovelIterator.hasNext()) {
                val shovelGuess = invalidShovelIterator.next()
                if (!ArrowGuessBurrow.isBlockValid(shovelGuess.pos)) {
                    invalidShovelIterator.remove()
                }
            }
        }

        // Remove arrow guesses pointing to invalid burrow locations after being existing for over 15 seconds (During 15 seconds period, we hide them instead to give time for moveToNext to do its job)
        if (inHub && !arrowGuesses.isNullOrEmpty()) {
            var invalidBlockArrowPositions: MutableSet<SboVec>? = null
            val invalidArrowIterator = arrowGuesses.iterator()

            while (invalidArrowIterator.hasNext()) {
                val arrowGuess = invalidArrowIterator.next()

                if (!ArrowGuessBurrow.isBlockValid(arrowGuess.pos)) {
                    if (arrowGuess.isOlderThan(Duration.ofSeconds(15))) {
                        invalidArrowIterator.remove()
                        ChainTracker.invalidateChainEnds()
                        invalidBlockArrowPositions = invalidBlockArrowPositions.adding(arrowGuess.pos.roundLocationToBlock())
                    } else {
                        arrowGuess.hidden = true
                    }
                } else {
                    arrowGuess.hidden = false
                }
            }

            // Perform state cleanup only after the iterator is no longer active.
            invalidBlockArrowPositions?.forEach(ArrowGuessBurrow::removeOrMoveFromInternalState)
        }

        // Remove the shovel guess if a known burrow, or an arrow guess exists at the same block, or 2 blocks near it (a shovel guess is exact or next to the burrow, so a farther one is a different burrow).
        // A spade used closer than 15 blocks to the burrow guesses up to ~3 blocks off, 4 blocks for those.
        if (inHub && !shovelGuesses.isNullOrEmpty()) {
            val playerPos = Player.getLastPosition()
            fun shovelMergeDistanceOf(shovelGuess: Waypoint) = when {
                shovelGuess.pos.distanceTo(playerPos) < CLOSE_SPADE_GUESS_DISTANCE -> 4
                else -> 2
            }
            if (hasStaticTargets && (knownBurrows.isNotEmpty() || !arrowGuesses.isNullOrEmpty())) {
                val allStaticBurrowWaypoints = knownBurrows.asSequence() + arrowGuesses.orEmpty().asSequence()
                val redundantShovelIterator = shovelGuesses.iterator()
                while (redundantShovelIterator.hasNext()) {
                    val shovelGuess = redundantShovelIterator.next()
                    val shovelGuessBlock = shovelGuess.pos.roundLocationToBlock()
                    val shovelMergeDistance = shovelMergeDistanceOf(shovelGuess)

                    // Prefer an exact match, otherwise use the first waypoint within the spade error radius.
                    var mergeTarget: Waypoint? = null
                    for (staticBurrow in allStaticBurrowWaypoints) {
                        if (staticBurrow.hiddenBySetting) continue
                        val waypointBlock = staticBurrow.pos.roundLocationToBlock()
                        if (waypointBlock == shovelGuessBlock) {
                            mergeTarget = staticBurrow
                            break
                        }
                        if (mergeTarget == null && waypointBlock.distanceTo(shovelGuessBlock) <= shovelMergeDistance) {
                            mergeTarget = staticBurrow
                        }
                    }
                    if (mergeTarget != null) {
                        mergeTarget.carryOverState(shovelGuess)
                        redundantShovelIterator.remove()
                    }
                }
            }

            // Remove duplicate shovel guesses that are within 2 blocks of each other (4 close to you, 30 with the old spade guess)
            if (shovelGuesses.size > 1) {
                var duplicates: MutableSet<Waypoint>? = null
                for (index in 0 until shovelGuesses.lastIndex) {
                    val shovelGuess = shovelGuesses[index]
                    val shovelGuessBlock = shovelGuess.pos.roundLocationToBlock()
                    val shovelMergeDistance = shovelMergeDistanceOf(shovelGuess)
                    for (otherIndex in index + 1 until shovelGuesses.size) {
                        val otherGuess = shovelGuesses[otherIndex]
                        if (shovelGuessBlock.distanceTo(otherGuess.pos.roundLocationToBlock()) <= shovelMergeDistance) {
                            val keep = if (shovelGuess.hasStrongerStateThan(otherGuess)) shovelGuess else otherGuess
                            val remove = if (keep === shovelGuess) otherGuess else shovelGuess
                            keep.carryOverState(remove)
                            duplicates = duplicates.adding(remove)
                            break
                        }
                    }
                }
                // A marked guess can still transfer state to a later match.
                duplicates?.let { removed -> shovelGuesses.removeAll { it in removed } }
            }
        }

        // Remove the arrow guesses representing the same blocks as an already-known treasure/mob/start burrow, and transfer its state to the known burrow instead if the arrow guess was dug more times than the known burrow
        if (inHub && !arrowGuesses.isNullOrEmpty() && knownBurrows.isNotEmpty()) {
            var duplicateArrowPositions: MutableSet<SboVec>? = null
            val duplicateArrowIterator = arrowGuesses.iterator()

            while (duplicateArrowIterator.hasNext()) {
                val arrowGuess = duplicateArrowIterator.next()
                val arrowGuessBlock = arrowGuess.pos.roundLocationToBlock()

                knownBurrows.firstOrNull { knownBurrow ->
                    !knownBurrow.hiddenBySetting && knownBurrow.pos.roundLocationToBlock() == arrowGuessBlock
                }?.let { knownBurrow ->
                    knownBurrow.carryOverState(arrowGuess)
                    duplicateArrowIterator.remove()
                    ChainTracker.invalidateChainEnds()
                    duplicateArrowPositions = duplicateArrowPositions.adding(arrowGuessBlock)
                }
            }

            // All arrow-guess traversal is finished, so clean up the associated state.
            duplicateArrowPositions?.forEach(ArrowGuessBurrow::removeFromInternalState)
        }

        // The line and the warp text go to the guess the warp is for, after warping another one can be the nearest
        val targets = if (inHub) waypoints.visibleTargets() else emptyList()
        val nearestGuess = if (inHub) getBestGuessAt(Player.getLastPosition(), targets, preview = false) else null
        val route = nearestGuess?.let { simulateWarps(it.pos, targets) }
        guessWarp = route?.warp
        val bestGuessWp = route?.let {
            // A preview can expire while checking whether another warp would be faster.
            val expired = targets.size > 1 && (Warps.groupNearbyBurrows || Warps.chainEndsLast) && BurrowRoute.cacheExpired()
            if (it.preview != null && !expired) it.preview else getBestGuessAt(it.warp.pos, targets, preview = true)
        } ?: nearestGuess

        val rareWp = getWaypointsOfKind(DIANA_RARE_MOB)
        val showSubGuesses = Burrows.showArrowSubGuesses

        this.forEachWaypoint { waypoint ->
            if (showSubGuesses || waypoint.kind != ARROW_SUB_GUESS) {
                waypoint.isClosest = waypoint == bestGuessWp
                waypoint.format(rareWp)
            }
            false
        }

        if (inHub && hasSpade) {
            prepareGuessLines(targets)
        } else {
            preparedSubGuessLines = emptyList()
            preparedGuessChainLines = emptyList()
        }
        waypointsChanged = false
    }

    private data class RareMobData(
        val title: String,
        val sound: String,
        val volume: Float,
        val mobName: String
    )

    fun notifyRareMob(
        player: String,
        mobType: RareMob,
        isOwnSpawn: Boolean,
        fromSelfSpawnMessage: Boolean = false,
        showAlert: Boolean = true
    ): String {
        val mobData = when (mobType) {
            RareMob.INQ -> RareMobData(
                RareMob.INQ.spawnTitle,
                DataManager.soundSettingsData.inqSound,
                DataManager.soundSettingsData.inqVolume,
                "§dInquisitor"
            )

            RareMob.KING -> RareMobData(
                RareMob.KING.spawnTitle,
                DataManager.soundSettingsData.kingSound,
                DataManager.soundSettingsData.kingVolume,
                "§6King Minos"
            )

            RareMob.MANTICORE -> RareMobData(
                RareMob.MANTICORE.spawnTitle,
                DataManager.soundSettingsData.mantiSound,
                DataManager.soundSettingsData.mantiVolume,
                "§2Manticore"
            )

            RareMob.SPHINX -> RareMobData(
                RareMob.SPHINX.spawnTitle,
                DataManager.soundSettingsData.sphinxSound,
                DataManager.soundSettingsData.sphinxVolume,
                "§9Sphinx"
            )
        }

        if (showAlert && (!isOwnSpawn || fromSelfSpawnMessage)) {
            // The self-spawn message always shows the title and plays the custom sound to let user know they spawned a rare mob.
            // For other's mobs, the title and sound does not play unless the mob was selected in "Mobs to Receive".
            if (!fromSelfSpawnMessage && mobType !in RareMobs.ReceiveMobs) return mobData.mobName

            if (RareMobs.rareMobSpawnTitle) {
                Chat.showTitle(
                    mobData.title,
                    player.ifEmpty { null },
                    RareMobs.rareMobTitleFadeInTime,
                    RareMobs.rareMobTitleStayTime,
                    RareMobs.rareMobTitleFadeOutTime
                )
            }

            playCustomSound(mobData.sound, mobData.volume)
        }

        return mobData.mobName
    }

    fun floorToGround(pos: SboVec): SboVec = floorToGround(mc.level!!, pos)

    private fun floorToGround(level: ClientLevel, pos: SboVec): SboVec {
        val x = pos.x.roundToInt()
        val y = pos.y.roundToInt()
        val z = pos.z.roundToInt()

        val isGrass: (BlockState) -> Boolean = {
            it.`is`(Blocks.GRASS_BLOCK)
        }

        val isSolid: (BlockState) -> Boolean = {
            !it.isAir()
        }

        // 1. Prefer grass directly below.
        findGroundY(level, x, y, z, isGrass)?.let {
            return SboVec(x.toDouble(), it.toDouble(), z.toDouble())
        }

        // 2. Prefer nearby grass over nearby solid blocks.
        findNearby(level, x, y, z, isGrass)?.let {
            return it
        }

        // 3. Fallback to any solid block directly below.
        findGroundY(level, x, y, z, isSolid)?.let {
            return SboVec(x.toDouble(), it.toDouble(), z.toDouble())
        }

        // 4. Last solid fallback.
        findNearby(level, x, y, z, isSolid)?.let {
            return it
        }

        return pos
    }

    private fun findGroundY(
        level: ClientLevel,
        x: Int,
        startY: Int,
        z: Int,
        predicate: (BlockState) -> Boolean,
        maxDepth: Int = 10
    ): Int? {
        var y = startY
        var depth = 0

        while (y > level.minY && depth++ < maxDepth) {
            val state = level.getBlockState(BlockPos(x, y, z))
            if (predicate(state)) {
                return y
            }
            y--
        }

        return null
    }

    private fun findNearby(
        level: ClientLevel,
        x: Int,
        startY: Int,
        z: Int,
        predicate: (BlockState) -> Boolean
    ): SboVec? {
        var best: BlockPos? = null
        var bestDistance = Double.MAX_VALUE

        for (dx in -3..3) {
            for (dz in -3..3) {
                val groundY = findGroundY(
                    level,
                    x + dx,
                    startY,
                    z + dz,
                    predicate
                ) ?: continue

                val candidate = BlockPos(x + dx, groundY, z + dz)
                val distance = candidate.distSqr(BlockPos(x, startY, z))

                if (distance < bestDistance) {
                    bestDistance = distance
                    best = candidate
                }
            }
        }

        return best?.let {
            SboVec(
                it.x.toDouble(),
                it.y.toDouble(),
                it.z.toDouble()
            )
        }
    }

    private fun updateRareMobWaypoints() {
        val level = mc.level ?: return
        val player = mc.player ?: return

        val shouldAddWaypoints = RareMobs.scanWorldForRareMob

        val existing = getWaypointsOfKind(DIANA_RARE_MOB).toMutableList()
        val rareMobPositions = mutableListOf<SboVec>()
        val now = System.nanoTime()

        for ((stand, mobType) in DianaMobDetect.getTrackedRareMobs()) {
            if (stand.level() != level) continue
            val name = stand.customName?.string ?: continue
            if (stand.isDeadOrDying() || hasZeroHealth(name)) continue

            val standPos = SboVec(stand.x, stand.y, stand.z)
            rareMobPositions += standPos

            if (!shouldAddWaypoints) continue

            val receiveType = mobType

            if (receiveType !in RareMobs.ReceiveMobs) continue
            if (existing.any { it.rareMobType == receiveType && it.pos.distanceTo(standPos) <= 60 }) continue

            val scanStatus = DianaMobDetect.rareMobScanStatus(stand, receiveType, now)
            if (scanStatus == RareMobScanStatus.WAITING) continue
            // If ownership stays ambiguous, prefer hiding the possible own spawn.
            if (scanStatus != RareMobScanStatus.OTHER && RareMobs.hidesOwn(receiveType)) continue
            val isOwnSpawn = scanStatus == RareMobScanStatus.OWN

            // Best-effort to not be considered a cheat.
            if (!player.hasLineOfSight(stand)) continue

            val pos = floorToGround(level, standPos)

            addRareMobWaypoint(
                player = "",
                pos = pos,
                mobType = receiveType,
                mobDisplayName = notifyRareMob("", receiveType, isOwnSpawn, showAlert = scanStatus != RareMobScanStatus.POSSIBLY_OWN),
                isOwnSpawn = isOwnSpawn
            )?.let { waypoint ->
                waypoint.scannedRareMobUuid = stand.uuid
                existing.add(waypoint)
            }
        }

        removeStaleRareMobWaypoints(existing, rareMobPositions)
    }

    internal fun onRareMobOwnershipConfirmed(type: RareMob, standUuid: UUID) {
        if (!RareMobs.hidesOwn(type)) return
        if (waypoints[DIANA_RARE_MOB]?.removeIf { it.scannedRareMobUuid == standUuid } == true) {
            waypointsChanged = true
        }
    }

    private fun removeStaleRareMobWaypoints(existing: List<Waypoint>, rareMobPositions: List<SboVec>) {
        val player = mc.player ?: return
        val playerPos = SboVec(player.x, player.y, player.z)

        existing.forEach { waypoint ->
            if (waypoint.preventStaleRareMobRemoval) {
                return@forEach
            }

            if (playerPos.distanceTo(waypoint.pos) > RARE_MOB_VALIDATION_DISTANCE) {
                waypoint.rareMobMissingTicks = 0
                return@forEach
            }

            val mobPresent = rareMobPositions.any {
                it.distanceTo(waypoint.pos) <= 30
            }

            if (mobPresent) {
                waypoint.rareMobMissingTicks = 0
                return@forEach
            }

            waypoint.rareMobMissingTicks++

            if (waypoint.rareMobMissingTicks >= RARE_MOB_STALE_TICKS) {
                removeWaypoint(waypoint)
            }
        }
    }

    fun addRareMobWaypoint(
        player: String,
        pos: SboVec,
        mobType: RareMob,
        mobDisplayName: String,
        isOwnSpawn: Boolean,
        showOwner: Boolean = true
    ): Waypoint? {
        if (isOwnSpawn && RareMobs.hidesOwn(mobType)) return null

        // Self-spawn still adds the waypoint, even if not in receive list, because hide own waypoints setting controls that, not receive.
        if (!isOwnSpawn && mobType !in RareMobs.ReceiveMobs) return null

        val owner = if (showOwner && player.isNotEmpty()) " §7($player§7)" else ""
        val waypoint = Waypoint("$mobDisplayName$owner", pos.x, pos.y, pos.z, kind = DIANA_RARE_MOB, ttl = 45, rareMobType = mobType, rareMobSentBy = player)

        addWaypoint(waypoint)
        return waypoint
    }

    fun removeNearbyRareMobWaypointAt(pos: SboVec) {
        removeWithinDistanceFrom(pos, DIANA_RARE_MOB, 32, 1)
    }

    fun removeRareMobWaypointBySpawner(player: String, mobType: RareMob) {
        val cleanPlayer = player.removeFormatting().trim()
        val waypoint = getWaypointsOfKind(DIANA_RARE_MOB)
            .asSequence()
            .filter { it.rareMobSentBy?.removeFormatting()?.trim() == cleanPlayer && it.rareMobType == mobType }
            .maxByOrNull { it.creationNs }
            ?: return

        removeWaypoint(waypoint)
        Chat.chat("§6[SBO] §eRemoved the ${mobType.display} waypoint by §r$player§e since the mob died.")
    }

    /**
     * Removes the rare mob waypoints sent by a player, their mobs die with them.
     * @param name The player's name, without rank.
     */
    private fun removeRareMobWaypointsOfSpawner(name: String) {
        val waypoints = getWaypointsOfKind(DIANA_RARE_MOB).filter {
            it.rareMobSentBy?.removeFormatting()?.trim()?.substringAfterLast(' ').equals(name, ignoreCase = true)
        }
        for (waypoint in waypoints) {
            removeWaypoint(waypoint)
            Chat.chat("§6[SBO] §eRemoved the ${waypoint.rareMobType?.display} waypoint by §r${waypoint.rareMobSentBy}§e since they died.")
        }
    }

    /**
     * Renders all waypoints in the management system.
     * @param context The world render context.
     */
    fun renderAllWaypoints(context: LevelRenderContext) {
        val geometry = RenderUtils3D.WaypointGeometryBatch(context)
        RareMobHighlight.drawBoxes(context)
        if (!World.isInHub() || !DianaState.hasSpade) {
            getWaypointsOfKind(OTHER_CHAT_COORDINATES).forEach { waypoint -> waypoint.render(context, geometry) }
            getWaypointsOfKind(DEBUG_WAYPOINT).forEach { waypoint -> waypoint.render(context, geometry) }
            geometry.flush()
            return
        }

        if (waypointsChanged) updateWaypoints()

        val showSubGuesses = Burrows.showArrowSubGuesses
        this.forEachWaypoint { waypoint ->
            if (showSubGuesses || waypoint.kind != ARROW_SUB_GUESS) waypoint.render(context, geometry)
            false
        }

        if (showSubGuesses) renderSubGuessLines(geometry)
        renderGuessChainLines(geometry)
        geometry.flush()
    }

    private fun renderSubGuessLines(geometry: RenderUtils3D.WaypointGeometryBatch) {
        preparedSubGuessLines.forEach { line ->
            RenderUtils3D.drawLine(geometry, line.start, line.end, line.color, line.width)
        }
    }

    private fun prepareGuessLines(targets: List<Waypoint>) {
        val playerPos = Player.getLastPosition()
        val dynamicOpacity = Burrows.dynamicWaypointOpacity
        val waypointOpacity = Burrows.waypointOpacity / 100f
        val lineWidth = Burrows.dianaLineWidth.toFloat()

        preparedSubGuessLines = if (!Burrows.arrowGuess || !Burrows.showArrowSubGuesses) emptyList() else {
            val rgb = Burrows.SubGuessColor
            var hiddenPositions: MutableSet<SboVec>? = null
            for (arrow in getWaypointsOfKind(ARROW_GUESS)) {
                if (arrow.hidden) hiddenPositions = hiddenPositions.adding(arrow.pos.roundLocationToBlock())
            }
            buildList {
                for (guess in ArrowGuessBurrow.allGuesses) {
                    val chain = guess.getVisibleChain()
                    if (chain.size < 2) continue
                    var previous: Vec3? = null
                    for (index in chain.indices) {
                        val point = chain[index]
                        if (hiddenPositions != null && point.roundLocationToBlock() in hiddenPositions) {
                            previous = null
                            continue
                        }
                        val center = point.center()
                        val current = center.toVec3d().add(0.0, 0.5, 0.0)
                        val start = previous
                        previous = current
                        if (start == null) continue
                        val opacity = (if (dynamicOpacity) calculateDynamicOpacity(playerPos.distanceTo(center)) else waypointOpacity)
                            .coerceIn(0.4f, 1f)
                        add(
                            PreparedLine(
                                start, current,
                                ARGB.color(opacity, rgb), lineWidth
                            )
                        )
                    }
                }
            }
        }

        preparedGuessChainLines = if (!Burrows.drawOptimalOrderLines || SpadeGuessOptimizer.hidesBurrows()) emptyList() else {
            val chain = buildGreedyGuessChain(playerPos, targets, MAX_GUESS_CHAIN_LINES + 1)
            val rgb = Burrows.OptimalOrderLineColor
            val width = (lineWidth / 1.6f).coerceIn(1.0f, 20.0f)
            buildList {
                for (index in 1 until chain.size) {
                    val start = chain[index - 1].pos
                    val end = chain[index].pos
                    val distance = playerPos.distanceTo(end)
                    // Always show the first line. Later lines require a nearby destination.
                    if (index > 1 && distance > 50) continue
                    val opacity = (if (dynamicOpacity) calculateDynamicOpacity(distance) else waypointOpacity)
                        .coerceIn(0.3f, 0.5f)
                    add(
                        PreparedLine(
                            start.toVec3d().add(0.5, 1.0, 0.5),
                            end.toVec3d().add(0.5, 1.0, 0.5),
                            ARGB.color(opacity, rgb), width
                        )
                    )
                }
            }
        }
    }

    private fun buildGreedyGuessChain(startPos: SboVec, targets: List<Waypoint>, maxWaypoints: Int): List<Waypoint> {
        if (targets.isEmpty()) return emptyList()
        val remaining = ArrayList(targets)

        val chainSize = minOf(maxWaypoints, remaining.size)
        val chain = ArrayList<Waypoint>(chainSize)
        var currentPos = startPos
        val ignoreYLevel = Warps.ignoreYLevel

        repeat(chainSize) {
            var nextIndex = 0
            // Double.compareTo orders NaN after every numeric distance, as minByOrNull does.
            var nextDistance = Double.NaN
            for (index in remaining.indices) {
                val pos = remaining[index].pos
                val distance = if (ignoreYLevel) {
                    pos.distanceToIgnoringY(currentPos)
                } else {
                    pos.distanceTo(currentPos)
                }
                if (distance.compareTo(nextDistance) < 0) {
                    nextIndex = index
                    nextDistance = distance
                }
            }

            val next = remaining.removeAt(nextIndex)
            chain.add(next)
            currentPos = next.pos
        }

        return chain
    }

    private fun renderGuessChainLines(geometry: RenderUtils3D.WaypointGeometryBatch) {
        preparedGuessChainLines.forEach { line ->
            RenderUtils3D.drawLine(geometry, line.start, line.end, line.color, line.width)
        }
    }

    /**
     * Adds a waypoint to the management system.
     * @param waypoint The waypoint to add.
     * @param playSound Whether or not to play the burrow found sound, only if the waypoint's kind is KNOWN_BURROW.
     */
    fun addWaypoint(waypoint: Waypoint, playSound: Boolean = true) {
        val kind = waypoint.kind

        waypoints.add(waypoint)
        waypointsChanged = true

        if (kind == KNOWN_BURROW && playSound) {
            playBurrowFoundSound()
        }
    }

    fun playBurrowFoundSound() {
        playCustomSound(DataManager.soundSettingsData.burrowFoundSound, volume = DataManager.soundSettingsData.burrowVolume)
    }

    /**
     * Removes a specific waypoint from the management system.
     * @param waypoint The waypoint to remove.
     */
    fun removeWaypoint(waypoint: Waypoint) {
        if (waypoints[waypoint.kind]?.remove(waypoint) == true) waypointsChanged = true
    }

    /**
     * Gets a waypoint at a specific position and kind, or null if it does not exist.
     * @param pos The position of the waypoint to get.
     * @param kind The kind of the waypoint to get.
     */
    fun getWaypointAt(pos: SboVec, kind: WaypointKind): Waypoint? {
        val list = waypoints[kind]
        val waypoint = list?.find { it.pos.roundLocationToBlock() == pos.roundLocationToBlock() }
        if (waypoint != null) {
            return waypoint
        }
        return null
    }

    /** Live digs prefer an arrow over a spade guess. Pending snapshot replay has its own order. */
    internal fun digWaypointAt(pos: SboVec): Waypoint? =
        getWaypointAt(pos, KNOWN_BURROW)
            ?: getWaypointAt(pos, ARROW_GUESS)
            ?: getWaypointAt(pos, SPADE_GUESS)
            ?: getWaypointAt(pos, ARROW_SUB_GUESS)

    /**
     * Removes a waypoint at a specific position and kind.
     * @param pos The position of the waypoint to remove.
     * @param kind The kind of the waypoint to remove.
     */
    fun removeWaypointAt(pos: SboVec, kind: WaypointKind) {
        val list = waypoints[kind]
        val waypoint = list?.find { it.pos.roundLocationToBlock() == pos.roundLocationToBlock() }
        if (waypoint != null) {
            list.remove(waypoint)
            waypointsChanged = true
        }
    }

    /**
     * Removes all waypoints of a specific kind.
     * @param kind The kind of waypoints to remove.
     */
    fun removeAllOfKind(kind: WaypointKind) {
        val list = waypoints[kind] ?: return
        if (list.isEmpty()) return
        list.clear()
        waypointsChanged = true
    }

    internal fun clearBurrowWaypoints() {
        DianaChainPersistence.waypointKinds.forEach(::removeAllOfKind)
        BurrowRoute.clear()
        guessWarp = null
        preparedSubGuessLines = emptyList()
        preparedGuessChainLines = emptyList()
    }

    fun removeRareMobAndWorldWaypoints() {
        removeAllOfKind(DIANA_RARE_MOB)
        removeAllOfKind(OTHER_CHAT_COORDINATES)
    }

    /**
     * Removes limit number of waypoints of a specific kind that are within a certain distance from the given position.
     * @param pos The position where [distance] amount of radius around it is eligible for removal.
     * @param kind The kind of waypoints to remove.
     * @param distance The amount of blocks around [pos] for waypoints to be removed.
     * @param limit The limit of the waypoints that can be removed.
     */
    private fun removeWithinDistanceFrom(pos: SboVec, kind: WaypointKind, distance: Int, limit: Int) {
        if (limit <= 0) return

        val list = waypoints[kind] ?: return

        var removed = 0

        val iterator = list.iterator()
        while (iterator.hasNext()) {
            val waypoint = iterator.next()
            if (removed >= limit) break

            if (waypoint.pos.distanceTo(pos) < distance) {
                iterator.remove()
                removed++
            }
        }
        if (removed > 0) waypointsChanged = true
    }

    /**
     * Adds a spade guess waypoint.
     * @param pos The position for the spade guess waypoint.
     */
    fun addSpadeGuess(pos: SboVec, chain: Int? = null) {
        val existing = getWaypointAt(pos, KNOWN_BURROW)?.takeUnless { it.hiddenBySetting } ?: getWaypointAt(pos, SPADE_GUESS)
        if (existing != null) {
            if (chain != null && existing.burrowType != BurrowType.START) existing.dianaChainIds += chain
        } else if (!BurrowDetector.wasRecentlyRemoved(pos)) {
            val waypoint = Waypoint("Spade Guess", pos.x, pos.y, pos.z, kind = SPADE_GUESS)
            if (chain != null) waypoint.dianaChainIds = setOf(chain)
            addWaypoint(waypoint)
        }
    }

    internal fun addArrowGuess(pos: SboVec, chain: Int?, deadline: Long) =
        addArrowWaypoint(pos, ARROW_GUESS, "Guess", chain, deadline)

    internal fun addArrowSubGuess(pos: SboVec, chain: Int?, deadline: Long) =
        addArrowWaypoint(pos, ARROW_SUB_GUESS, SUB_GUESS_LABEL, chain, deadline)

    private fun addArrowWaypoint(pos: SboVec, kind: WaypointKind, text: String, chain: Int?, deadline: Long) {
        val existing = getWaypointAt(pos, kind)
        val waypoint = existing ?: Waypoint(text, pos.x, pos.y, pos.z, kind)
        if (chain != null) waypoint.dianaChainIds += chain
        if (existing == null) {
            waypoint.dianaObservationDeadline = deadline
            addWaypoint(waypoint)
        }
    }

    internal fun removeArrowWaypoint(pos: SboVec, kind: WaypointKind, chain: Int?) {
        val waypoint = getWaypointAt(pos, kind) ?: return
        if (chain != null) {
            if (chain !in waypoint.dianaChainIds) return
            waypoint.dianaChainIds -= chain
        }
        if (waypoint.dianaChainIds.isEmpty()) removeWaypoint(waypoint)
    }

    /**
     * Checks if a waypoint of a specific kind exists at a given position.
     * @param kind The kind of the waypoint to check.
     * @param pos The position to check for the waypoint.
     * @return A pair containing a boolean indicating existence and the waypoint if found.
     */
    fun waypointExists(kind: WaypointKind, pos: SboVec): Pair<Boolean, Waypoint?> {
        val waypoint = getWaypointsOfKind(kind).find { it.pos.roundLocationToBlock() == pos.roundLocationToBlock() }
        return (waypoint != null) to waypoint
    }

    /**
     * Iterates over all waypoints and removes each waypoint for which the predicate returns true.
     */
    private inline fun forEachWaypoint(removeIf: (Waypoint) -> Boolean) {
        waypoints.forEachBucket { list ->
            val iterator = list.iterator()
            while (iterator.hasNext()) {
                if (removeIf(iterator.next())) {
                    iterator.remove()
                    ChainTracker.invalidateChainEnds()
                }
            }
        }
    }

    /**
     * Retrieves all waypoints of a specific kind.
     * @param kind The kind of waypoints to retrieve.
     * @return The waypoints of the specified kind, or an empty list if none exist.
     */
    fun getWaypointsOfKind(kind: WaypointKind): List<Waypoint> = waypoints[kind].orEmpty()

    fun getAllGuessesAndBurrows(): List<Waypoint> {
        val known = getWaypointsOfKind(KNOWN_BURROW)
        val arrow = getWaypointsOfKind(ARROW_GUESS)
        val spade = getWaypointsOfKind(SPADE_GUESS)

        // Avoids calling CollectionsKt#plus which calls ArrayList#addAll which calls EmptyList#toArray if all the lists are already empty, small performance optimization.
        if (known.isEmpty() && arrow.isEmpty() && spade.isEmpty()) return emptyList()

        return known + arrow + spade
    }

    /** The warp for the closest guess, null if going there without a warp is faster. */
    var guessWarp: WarpPoint? = null
        private set

    private fun getBestGuessAt(pos: SboVec, targets: List<Waypoint>, preview: Boolean): Waypoint? {
        // A place to use the spade comes before any burrow
        SpadeGuessOptimizer.shownSpot()?.let { return it }
        // Keep routing paused while the optimizer waits for a guess or times out after a spade use at its spot.
        if (SpadeGuessOptimizer.hidesBurrows()) return null

        if (targets.isEmpty()) return null
        if (Warps.groupNearbyBurrows || Warps.chainEndsLast) return BurrowRoute.first(pos, targets, preview)
        val ignoreYLevel = Warps.ignoreYLevel
        return targets.minByOrNull { if (ignoreYLevel) it.pos.distanceToIgnoringY(pos) else it.pos.distanceTo(pos) }
    }

    /** The hub warp and the added warps, if unlocked. */
    fun allowedWarps(): List<WarpPoint> = (listOf(hubWarpPoint) + Warps.allowedWarps.map { it.warpPoint }).filter { it.unlocked }

    /**
     * Gets the closest warp point to a given position.
     * @param pos The position to find the closest warp to.
     * @param playerPos The player's position to warp from.
     * @return The closest warp point, or null if no warps are available.
     */
    private fun getClosestWarp(pos: SboVec, playerPos: SboVec): WarpPoint? {
        if (BurrowDetector.pendingUseSpadeTitle != null) {
            // Prevent warping before using spade.
            return null
        }

        val ignoreYLevel = Warps.ignoreYLevel
        val playerDistance = if (ignoreYLevel) pos.distanceToIgnoringY(playerPos) else pos.distanceTo(playerPos)

        if (Warps.warpByTravelTime) {
            return if (Warps.dontWarpIfBurrowClose && playerDistance <= 60) null else TravelTime.fasterWarp(playerPos, pos)
        }

        var closestWarpPoint: WarpPoint? = null
        var closestDistance = Double.MAX_VALUE
        var closestPriority = Int.MAX_VALUE

        var secondClosestWarpPoint: WarpPoint? = null
        var secondClosestDistance = Double.MAX_VALUE
        var secondClosestPriority = Int.MAX_VALUE

        fun isBetter(distance: Double, priority: Int, currentDistance: Double, currentPriority: Int): Boolean =
            distance < currentDistance || distance == currentDistance && priority < currentPriority

        // Hub has the highest tie priority.
        val hubWarp = hubWarpPoint
        val hubPriority = 0

        if (hubWarp.unlocked) {
            val distance = if (ignoreYLevel) {
                pos.distanceToIgnoringY(hubWarp.pos)
            } else {
                pos.distanceTo(hubWarp.pos)
            }

            if (isBetter(distance, hubPriority, closestDistance, closestPriority)) {
                secondClosestWarpPoint = closestWarpPoint
                secondClosestDistance = closestDistance
                secondClosestPriority = closestPriority

                closestWarpPoint = hubWarp
                closestDistance = distance
                closestPriority = hubPriority
            } else if (isBetter(distance, hubPriority, secondClosestDistance, secondClosestPriority)) {
                secondClosestWarpPoint = hubWarp
                secondClosestDistance = distance
                secondClosestPriority = hubPriority
            }
        }

        for (warp in Warps.allowedWarps) {
            val warpPoint = warp.warpPoint
            if (!warpPoint.unlocked) continue

            val distance = if (ignoreYLevel) {
                pos.distanceToIgnoringY(warpPoint.pos)
            } else {
                pos.distanceTo(warpPoint.pos)
            }

            if (isBetter(distance, warp.priority, closestDistance, closestPriority)) {
                secondClosestWarpPoint = closestWarpPoint
                secondClosestDistance = closestDistance
                secondClosestPriority = closestPriority

                closestWarpPoint = warpPoint
                closestDistance = distance
                closestPriority = warp.priority
            } else if (isBetter(distance, warp.priority, secondClosestDistance, secondClosestPriority)) {
                secondClosestWarpPoint = warpPoint
                secondClosestDistance = distance
                secondClosestPriority = warp.priority
            }
        }

        val preferredAgainst = secondClosestWarpPoint?.preferWarpAgainstCompetitive

        if (
            Warps.badWarpDistance > 0 &&
            preferredAgainst != null &&
            preferredAgainst == closestWarpPoint?.warpType &&
            secondClosestDistance - closestDistance < Warps.badWarpDistance
        ) {
            closestWarpPoint = secondClosestWarpPoint
            closestDistance = secondClosestDistance
        }

        val extra = closestWarpPoint?.extraBlocks ?: 0

        val warpIsWorthIt =
            playerDistance > closestDistance + Warps.warpDiff + extra

        val targetIsFarEnough =
            !Warps.dontWarpIfBurrowClose ||
            playerDistance > 60

        val playerToWarpDistance = closestWarpPoint?.let {
            if (ignoreYLevel) {
                playerPos.distanceToIgnoringY(it.pos)
            } else {
                playerPos.distanceTo(it.pos)
            }
        } ?: Double.MAX_VALUE

        val warpIsFarEnough =
            !Warps.dontWarpIfBurrowClose ||
            playerToWarpDistance > 60

        return if (warpIsWorthIt && targetIsFarEnough && warpIsFarEnough) {
            closestWarpPoint
        } else {
            null
        }
    }

    /**
     * Gets the final closest warp point to a given target position.
     * Simulates up to ten warps as the preferred guess changes. If a warp repeats, use the warp where the cycle began.
     * @param targetPos The target position to find the closest warp to.
     * @return The closest warp point, or null if no warps are available.
     */
    fun getFinalClosestWarp(targetPos: SboVec): WarpPoint? = simulateWarps(targetPos, waypoints.visibleTargets())?.warp

    private class WarpRoute(val warp: WarpPoint, val preview: Waypoint?)

    private fun simulateWarps(targetPos: SboVec, targets: List<Waypoint>): WarpRoute? {
        val start = Player.getLastPosition()
        val visitedWarps = HashSet<WarpPoint>()
        var lastWarp: WarpPoint? = null
        var lastPreview: Waypoint? = null

        repeat(10) {
            val warp = getClosestWarp(lastPreview?.pos ?: targetPos, lastWarp?.pos ?: start) ?: return lastWarp?.let { WarpRoute(it, lastPreview) }
            // On a cycle the previous preview can belong to a different warp.
            if (!visitedWarps.add(warp)) return WarpRoute(warp, null)

            lastWarp = warp
            lastPreview = getBestGuessAt(warp.pos, targets, preview = true) ?: return WarpRoute(warp, null)
        }

        return lastWarp?.let { WarpRoute(it, lastPreview) }
    }

    fun getFinalClosestWarpToFixedTarget(targetPos: SboVec): WarpPoint? {
        var simulatedPlayerPos = Player.getLastPosition()
        var lastWarp: WarpPoint? = null

        repeat(10) {
            val warp = getClosestWarp(targetPos, simulatedPlayerPos) ?: return lastWarp
            if (warp == lastWarp) return warp

            lastWarp = warp
            simulatedPlayerPos = warp.pos
        }

        return lastWarp
    }

    fun warpToGuess() {
        guessWarp?.let { executeWarpCommand(it) }
    }

    fun warpToRareMob() {
        val newestRareMob = getWaypointsOfKind(DIANA_RARE_MOB).maxByOrNull { it.creationNs }
        val pos = newestRareMob?.pos ?: return
        val warp = getFinalClosestWarpToFixedTarget(pos) ?: return

        executeWarpCommand(warp)
    }

    fun warpBoth() {
        if (getWaypointsOfKind(DIANA_RARE_MOB).isEmpty()) {
            warpToGuess()
        } else {
            warpToRareMob()
        }
    }

    private var tryWarp: Boolean = false

    private fun executeWarpCommand(warp: WarpPoint) {
        if (!World.isInHub() || !DianaState.hasSpade) return
        if (Warps.dontWarpWhileCocooned && RareMobKillTime.waitingForHatch) {
            Chat.chat("§6[SBO] §cNot warping, your rare mob cocoon has not hatched yet.")
            return
        }
        if (!tryWarp) {
            tryWarp = true
            Chat.chat("§6[SBO] §eWarping to §b${warp.label}", true)
            Chat.command("warp ${warp.commandName}")
            sleep(500) {
                tryWarp = false
            }
        }
    }
}
