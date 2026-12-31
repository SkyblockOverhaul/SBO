package net.sbo.mod.diana.burrows

import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import net.sbo.mod.SBO
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.RareMobKillTime
import net.sbo.mod.diana.guesses.ArrowGuessBurrow
import net.sbo.mod.diana.guesses.PreciseGuessBurrow
import net.sbo.mod.diana.guesses.SpadeGuessOptimizer
import net.sbo.mod.overlays.Chains
import net.sbo.mod.settings.categories.Burrows
import net.sbo.mod.settings.categories.Debug
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.DianaEvents
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.diana.BurrowDugEvent
import net.sbo.mod.utils.events.impl.game.DisconnectEvent
import net.sbo.mod.utils.events.impl.game.GameCloseEvent
import net.sbo.mod.utils.events.impl.packets.ParticleReceiveEvent
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.waypoint.Waypoint
import net.sbo.mod.utils.waypoint.WaypointKind.ARROW_GUESS
import net.sbo.mod.utils.waypoint.WaypointKind.ARROW_SUB_GUESS
import net.sbo.mod.utils.waypoint.WaypointKind.OTHER_CHAT_COORDINATES
import net.sbo.mod.utils.waypoint.WaypointKind.DEBUG_WAYPOINT
import net.sbo.mod.utils.waypoint.WaypointKind.DIANA_RARE_MOB
import net.sbo.mod.utils.waypoint.WaypointKind.KNOWN_BURROW
import net.sbo.mod.utils.waypoint.WaypointKind.SPADE_GUESS
import net.sbo.mod.utils.waypoint.WaypointManager
import java.util.*
import java.util.regex.Pattern
import java.util.concurrent.TimeUnit
import net.minecraft.core.particles.ParticleTypes as MCParticleTypes
import net.sbo.mod.diana.DianaState
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent

@SboModule
object BurrowDetector {
    private enum class BurrowSource { PARTICLE, CHAT }
    private val deathMessageRegex = Regex("""^§c ☠ §7You .+$""")
    internal val burrowResetPattern = Pattern.compile("""^Poof! You have cleared your griffin burrows!$""")

    internal val burrows = mutableMapOf<String, Burrow>()
    private val internalStateWaypoints = mutableMapOf<String, Waypoint>()
    private data class MobDig(val block: SboVec, val target: ChainTracker.Step?)
    private var pendingMobDig: MobDig? = null

    private val RECENTLY_REMOVED_DURATION_NS = TimeUnit.SECONDS.toNanos(1)
    private val recentlyRemoved = mutableMapOf<String, Long>()

    internal val startedChains = StartedChainTracker(detailedWarnings = { Debug.startedChainDiagnostics }) { SBO.logger.warn(it) }

    var pendingUseSpadeTitle: String? = null
    private var useSpadeReason = ""
    private var spadeTitleYields = false

    /** The Use Spade title while every other title goes over it, null while it does not show or goes over the others. */
    val yieldingSpadeTitle: String?
        get() = if (spadeTitleYields) pendingUseSpadeTitle else null

    // The optimizer rechecks proximity itself when a failed use brings the spot back.
    val restorableSpadeTitle: String?
        get() = if (useSpadeReason == "spot") null else pendingUseSpadeTitle

    private fun markRecentlyRemoved(pos: SboVec) {
        val key = blockKey(pos)
        recentlyRemoved[key] = System.nanoTime()
    }

    fun wasRecentlyRemoved(pos: SboVec): Boolean = wasRecentlyRemoved(blockKey(pos))

    private fun wasRecentlyRemoved(posString: String): Boolean {
        val removedAt = recentlyRemoved[posString] ?: return false

        val elapsed = System.nanoTime() - removedAt
        if (elapsed <= RECENTLY_REMOVED_DURATION_NS) {
            return true
        }

        // Expired; clean it up so the map doesn't grow forever.
        recentlyRemoved.remove(posString, removedAt)
        return false
    }

    fun init() {
        Register.command("sborecoverchains") { DianaChainPersistence.recover() }
        Register.command("sboclearburrows", "sbocb") {
            WaypointManager.removeAllOfKind(OTHER_CHAT_COORDINATES)
            WaypointManager.removeAllOfKind(DIANA_RARE_MOB)
            WaypointManager.removeAllOfKind(DEBUG_WAYPOINT)
            clearAndSaveChains()
            Chat.chat("§6[SBO] §4Burrow Waypoints Cleared!")
        }

        Register.command("sboinvalidcachesize") {
            Chat.chat("§6[SBO] §eThe following information is only meant for debugging purposes by developers; you can freely ignore it if you do not understand what it means.")
            Chat.chat("§6[SBO] §eArrow Guess invalid cache size: ${ArrowGuessBurrow.invalidCacheSize()}")
            Chat.chat("§6[SBO] §eEst. memory occupied by invalid cache: ${ArrowGuessBurrow.estimatedInvalidCacheMemoryBytes() / (1024.0 * 1024.0)} MiB")
        }

        Register.command("sboclearinvalidcache") {
            ArrowGuessBurrow.clearInvalidCache()
            Chat.chat("§6[SBO] §aArrow Guess invalid cache cleared.")
        }

        Register.command("sboaddtestwaypoint") {
            val pos = Player.getLastPosition()
            val wayp = Waypoint("Test", pos.x, pos.y, pos.z, kind = DEBUG_WAYPOINT, ttl = 30)
            wayp.preventInvalidRemoval = true

            WaypointManager.addWaypoint(wayp)
        }

        Register.command("sbodebugburrows") { // TODO: Maybe remove at some point once we're fully sure internal state cannot bug out
            for (known in burrows.values) {
                if (!WaypointManager.waypointExists(KNOWN_BURROW, known.pos).first) {
                    val wayp = Waypoint("Internal Known (Debug)", known.pos.x, known.pos.y, known.pos.z, kind = DEBUG_WAYPOINT, ttl = 30)
                    wayp.preventInvalidRemoval = true

                    WaypointManager.addWaypoint(wayp)
                }
            }

            for (arrow in ArrowGuessBurrow.allGuesses) {
                val curr = arrow.getCurrent()
                if (!WaypointManager.waypointExists(ARROW_GUESS, curr).first) {
                    val wayp = Waypoint("Internal Arrow (Debug)", curr.x, curr.y, curr.z, kind = DEBUG_WAYPOINT, ttl = 30)
                    wayp.preventInvalidRemoval = true

                    WaypointManager.addWaypoint(wayp)
                }
            }
        }

        Register.onChatMessageCancelable(burrowResetPattern, noFormatting = true) { _, _ ->
            if (World.isInHub()) {
                onBurrowsReset()
                ExpiredChains.clear()
                Chains.onBurrowsReset()
            }
            true
        }

        Register.onChatMessage(deathMessageRegex) { _, _ ->
            if (!World.isInHub()) return@onChatMessage
            RareMobKillTime.clearTimers()
            onMobBurrowDeath()
        }

        // A handler, not a listener: listeners never see messages the Diana message hider hides, like this one
        Register.onChatMessageCancelable(
            Pattern.compile("""^${DianaEvents.CHAIN_FINISH_PREFIX}(?:.*?\((\d+)/\1\)\s*|.*)$""")
        ) { _, match ->
            val now = System.nanoTime()
            pendingMobDig = null
            val total = match.group(1)?.toIntOrNull()
            val block = DianaEvents.confirmedDigBlock(now)
            startedChains.onFinish(total, block, now)
            // A new chain starts somewhere, even where you've already looked.
            SpadeGuessOptimizer.reset(chainFinished = true)

            refreshBurrows(expectedTimesDug = 2)
            ChainCollector.onFinish(ChainTracker.onFinish(total, block), block)

            val anyClose = WaypointManager.getAllGuessesAndBurrows().any { it.distanceToPlayer < Burrows.chainEndTitleDistance }
            if (Burrows.showTitleWhenChainEnds && !anyClose) requestSpade("chain")
            true
        }

        // A handler, not a listener: listeners never see messages the Diana message hider hides, like mob spawns
        Register.onChatMessageCancelable(Pattern.compile("""§eYou (?:just )?dug (?!.*\(\d+/\d+\)$)""")) { message, _ ->
            // BurrowDugEvent only triggers when you get the "You dug out a Griffin Burrow!" message.
            // Mob spawns, feather drops, and Myth the Fish use different chat messages.

            val block = DianaEvents.confirmedDigBlock(System.nanoTime())
            val type = parseTypeFromChatMsg(message.string)
            DianaChainPersistence.pending?.record(PendingChains.Kind.FIRST_HIT, block, type = type)
            pendingMobDig = block?.takeIf { type == BurrowType.MOB }?.let {
                MobDig(it, ChainTracker.failureTarget(it))
            }
            refreshBurrows(expectedTimesDug = 1, burrowType = type)
            true
        }

        Register.onTick {
            updateInternalStateWaypoints()
            refreshUseSpadeTitle()
        }
        Register.onTick(60) { DianaChainPersistence.save() }
    }

    @SboEvent
    fun onDisconnect(event: DisconnectEvent) {
        event.mc.execute { DianaChainPersistence.disconnect() }
    }

    @SboEvent
    fun onGameClose(event: GameCloseEvent) {
        DianaChainPersistence.save()
    }

    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) {
        pendingMobDig = null
    }

    /** Unlike a local waypoint clear, Diana replaces every burrow and releases the spade from its chain. */
    internal fun onBurrowsReset() {
        clearAndSaveChains()
        SpadeGuessOptimizer.resumeNearest()
        BurrowParticleClock.onBurrowsReset()
        BurrowMap.forgetAll()
        TravelTime.cancelTrip()
    }

    private fun clearAndSaveChains() {
        DianaChainPersistence.pending?.clear()
        clearChainState()
        DianaChainPersistence.save()
    }

    internal fun clearChainState() {
        pendingMobDig = null
        WaypointManager.clearBurrowWaypoints()
        internalStateWaypoints.values.forEach(WaypointManager::removeWaypoint)
        internalStateWaypoints.clear()
        burrows.clear()
        recentlyRemoved.clear()
        DianaEvents.clearDigClick()
        pendingUseSpadeTitle = null
        ArrowGuessBurrow.clearChainGuesses()
        PreciseGuessBurrow.reset()
        startedChains.clear()
        ChainTracker.clear()
        ChainCollector.clear()
        SpadeGuessOptimizer.reset()
    }

    internal fun restoreBurrow(waypoint: Waypoint, confirmedByParticles: Boolean) {
        burrows[blockKey(waypoint.pos)] = Burrow(waypoint.pos, fromParticles = confirmedByParticles,
            type = requireNotNull(waypoint.burrowType), waypoint = waypoint)
    }

    internal fun isParticleConfirmed(pos: SboVec): Boolean = burrows[blockKey(pos)]?.fromParticles == true

    private fun updateInternalStateWaypoints() {
        if (!Debug.showInternalStateWaypoints || burrows.isEmpty() && ArrowGuessBurrow.allGuesses.isEmpty()) {
            if (internalStateWaypoints.isNotEmpty()) {
                internalStateWaypoints.values.forEach(WaypointManager::removeWaypoint)
                internalStateWaypoints.clear()
            }
            return
        }

        val candidates = linkedMapOf<String, Pair<String, SboVec>>()
        if (burrows.isNotEmpty()) {
            burrows.values.forEach { known ->
                if (!WaypointManager.waypointExists(KNOWN_BURROW, known.pos).first) {
                    candidates.putIfAbsent(blockKey(known.pos), "Internal Known (Debug)" to known.pos)
                }
            }
        }
        val allGuesses = ArrowGuessBurrow.allGuesses
        if (allGuesses.isNotEmpty()) {
            allGuesses.forEach { arrow ->
                val pos = arrow.getCurrent()
                if (!WaypointManager.waypointExists(ARROW_GUESS, pos).first) {
                    candidates.putIfAbsent(blockKey(pos), "Internal Arrow (Debug)" to pos)
                }
            }
        }

        val debugWaypoints = if (candidates.isEmpty()) emptyList() else WaypointManager.getWaypointsOfKind(DEBUG_WAYPOINT)
        val existingDebugBlocks = if (debugWaypoints.isEmpty()) {
            emptySet()
        } else {
            debugWaypoints.mapTo(mutableSetOf()) { blockKey(it.pos) }
        }
        if (internalStateWaypoints.isNotEmpty()) {
            internalStateWaypoints.keys.filter { it !in candidates }.forEach { key ->
                internalStateWaypoints.remove(key)?.let(WaypointManager::removeWaypoint)
            }
        }

        if (candidates.isEmpty()) return
        candidates.forEach { (key, candidate) ->
            if (key in internalStateWaypoints || key in existingDebugBlocks) return@forEach
            val (text, pos) = candidate
            val waypoint = Waypoint(text, pos.x, pos.y, pos.z, kind = DEBUG_WAYPOINT, ttl = 0)
            waypoint.preventInvalidRemoval = true
            WaypointManager.addWaypoint(waypoint)
            internalStateWaypoints[key] = waypoint
        }
    }

    private fun blockKey(pos: SboVec): String {
        val block = pos.roundLocationToBlock()
        return "${block.x.toInt()} ${block.y.toInt()} ${block.z.toInt()}"
    }

    private fun parseTypeFromChatMsg(message: String): BurrowType {
        if ("Griffin Feather" in message || " coins!" in message || "Mythos Fragment" in message || "Braided Griffin Feather" in message || "Myth the Fish" in message) {
            return BurrowType.TREASURE
        }

        return BurrowType.MOB // assume mob if not a known treasure drop
    }

    private fun canShowUseSpade() = Burrows.spadeGuess && DianaState.hasSpade && World.isInHub()

    private fun refreshUseSpadeTitle() {
        val title = pendingUseSpadeTitle ?: return
        if (canShowUseSpade()) {
            if (!spadeTitleYields || !isOtherTitleShowing(title)) Chat.showTitle(title, "", 0, 1, 0)
        } else {
            pendingUseSpadeTitle = null
        }
    }

    private fun isOtherTitleShowing(title: String): Boolean {
        val hud = mc.gui.hud
        if (hud.titleTime <= 0) return false
        val current = hud.title?.string ?: return false
        return current != title && (current.isNotEmpty() || !hud.subtitle?.string.isNullOrEmpty())
    }

    /** @param yields Whether other titles go over this one, for a title that can stay up for long. */
    fun requestSpade(reason: String, yields: Boolean = false) {
        if (!canShowUseSpade()) return

        val color = if (reason == "failure") "c" else "e"

        pendingUseSpadeTitle = "§${color}Use Spade!"
        useSpadeReason = reason
        spadeTitleYields = yields
        refreshUseSpadeTitle()
        val message = if (reason == "expired") "The spade pointed at an expired chain, use it again!" else "Use spade!"
        Chat.chat("§6[SBO] §${color}$message", true)
    }

    /** Takes the Use Spade title away if it shows for this reason. */
    fun cancelSpade(reason: String) {
        if (useSpadeReason == reason) pendingUseSpadeTitle = null
    }

    fun removeFromInternalState(pos: SboVec) {
        burrows.remove(blockKey(pos))
        // Dug or gone: a new burrow on this block is a new spawn
        BurrowMap.forget(pos)
    }

    fun hasKnownBurrowAt(pos: SboVec): Boolean = burrows.containsKey(blockKey(pos))

    @SboEvent
    fun onBurrowDug(event: BurrowDugEvent) {
        if (event.fromChainFinish) return // The announcement handler processes the finish and the waypoint.
        pendingMobDig = null
        val now = System.nanoTime()
        val block = DianaEvents.confirmedDigBlock(now)
        startedChains.onDig(event.currentBurrow, event.maxBurrow, block, now)
        if (event.currentBurrow > 1 && block != null) {
            ExpiredChains.onBurrowDug(event.currentBurrow, event.maxBurrow, block)
        }
        val previous = ChainTracker.onBurrowDug(event.currentBurrow, event.maxBurrow, block, now)
        ChainCollector.onDig(previous, ChainTracker.latestGeneration(), event.currentBurrow, event.maxBurrow, block)
        // Until the chain is finished the spade points at its next burrow
        if (event.currentBurrow != event.maxBurrow) SpadeGuessOptimizer.onChainDig()

        if (Burrows.closeBurrowDetection) {
            refreshBurrows(expectedTimesDug = 2)
        }
        previous?.let(ChainTracker::retire)
    }

    /**
     * The particles prove the burrow is there, it counts for the burrow map the first time they do. [BurrowMap] counts
     * a block once until the burrow is dug or gone, so seeing it again after a lobby switch doesn't count it twice.
     */
    private fun confirmFromParticles(burrow: Burrow) {
        if (burrow.fromParticles) return
        burrow.fromParticles = true
        val skipped = BurrowMap.record(burrow.pos)
        if (Debug.debugOnlyMessages) {
            Chat.chat("SBO(debug): burrow map ${blockKey(burrow.pos)} " + (skipped?.let { "skipped, $it" } ?: "counted"))
        }
    }

    @SboEvent
    fun onParticleReceive(event: ParticleReceiveEvent) {
        val packet = event.packet
        if (!Burrows.closeBurrowDetection || !World.isInHub()) return

        if (packet.particle.type == MCParticleTypes.LARGE_SMOKE && packet.maxSpeed == 0.01f && packet.xDist == 0.0f && packet.yDist == 0.0f && packet.zDist == 0.0f) {
            val pos = SboVec(packet.x, packet.y, packet.z).roundLocationToBlock().down()

            markRecentlyRemoved(pos)
            removeFromInternalState(pos)

            WaypointManager.removeWaypointAt(pos, KNOWN_BURROW)
            WaypointManager.removeWaypointAt(pos, ARROW_GUESS)
            WaypointManager.removeWaypointAt(pos, ARROW_SUB_GUESS)
            WaypointManager.removeWaypointAt(pos, SPADE_GUESS)
            WaypointManager.removeWaypointAt(pos, DIANA_RARE_MOB)
            WaypointManager.removeWaypointAt(pos, OTHER_CHAT_COORDINATES)
            WaypointManager.removeWaypointAt(pos, DEBUG_WAYPOINT)

            ArrowGuessBurrow.removeSubGuessFromInternalState(pos)
            ArrowGuessBurrow.removeOrMoveFromInternalState(pos)

            return
        }

        burrowDetect(packet, event.burrowParticleType() ?: return)
    }

    private fun burrowDetect(packet: ClientboundLevelParticlesPacket, particleType: BurrowParticleType) {
        val pos = SboVec(packet.x, packet.y, packet.z).roundLocationToBlock().down()
        val posString = blockKey(pos)

        if (wasRecentlyRemoved(posString)) return

        val type = when (particleType) {
            // Footsteps spread half a block around the burrow, one on the edge lands on the block next to it: they only
            // add to a burrow a particle in the middle of its block already found
            BurrowParticleType.FOOTSTEP -> {
                burrows[posString]?.hasFootstep = true
                return
            }
            BurrowParticleType.ENCHANT -> {
                val burrow = burrows.getOrPut(posString) { Burrow(pos) }
                burrow.hasEnchant = true
                confirmFromParticles(burrow)
                registerUnknownBurrow(burrow)
                return
            }
            BurrowParticleType.EMPTY -> BurrowType.START
            BurrowParticleType.MOB -> BurrowType.MOB
            BurrowParticleType.TREASURE -> BurrowType.TREASURE
        }

        registerBurrow(pos, type, BurrowSource.PARTICLE)
    }

    private fun registerUnknownBurrow(burrow: Burrow) {
        if (burrow.type != BurrowType.UNKNOWN || burrow.waypoint != null) return

        val existingWaypoint = WaypointManager.getWaypointAt(burrow.pos, KNOWN_BURROW)
        if (existingWaypoint != null) {
            burrow.waypoint = existingWaypoint
            burrow.type = requireNotNull(existingWaypoint.burrowType)
            return
        }

        val waypoint = Waypoint(BurrowType.UNKNOWN, burrow.pos.x, burrow.pos.y, burrow.pos.z)
        ChainTracker.ownerAt(burrow.pos)?.let { waypoint.dianaChainIds = setOf(it) }
        burrow.waypoint = waypoint
        WaypointManager.addWaypoint(waypoint, playSound = false)
    }

    private val guessKinds = EnumSet.of(ARROW_GUESS, ARROW_SUB_GUESS, SPADE_GUESS)

    private fun registerBurrow(
        pos: SboVec,
        type: BurrowType,
        source: BurrowSource,
        carriedTimesDug: Int? = null
    ) {
        if (!Burrows.closeBurrowDetection) return

        val posString = blockKey(pos)
        val owner = if (type == BurrowType.START) null else ChainTracker.ownerAt(pos)
        val replacedObservationDeadline = if (type == BurrowType.START || owner != null) null else {
            var earliest: Long? = null
            for (kind in guessKinds) {
                val deadline = WaypointManager.getWaypointAt(pos, kind)?.observationDeadline() ?: continue
                if (earliest == null || deadline < earliest) earliest = deadline
            }
            earliest
        }
        val burrow = burrows.getOrPut(posString) {
            Burrow(pos)
        }
        if (source == BurrowSource.PARTICLE) confirmFromParticles(burrow)

        if (burrow.type == BurrowType.UNKNOWN || burrow.waypoint?.burrowType == BurrowType.UNKNOWN) {
            burrow.type = type
        }

        ArrowGuessBurrow.removeArrowGuessFromSubGuess(pos)
        ArrowGuessBurrow.removeFromInternalState(pos)
        WaypointManager.removeWaypointAt(pos, SPADE_GUESS)

        val existingTimesDug =
            carriedTimesDug
                ?: burrow.waypoint?.timesDug
                ?: WaypointManager.digWaypointAt(pos)?.timesDug
                ?: 0

        val existingBurrowWaypoint = WaypointManager.getWaypointAt(pos, KNOWN_BURROW)
        if (existingBurrowWaypoint != null) {
            val wasUnknownType = existingBurrowWaypoint.burrowType == BurrowType.UNKNOWN
            if (wasUnknownType || existingBurrowWaypoint.timesDug != existingTimesDug) {
                WaypointManager.markWaypointsChanged()
            }
            if (wasUnknownType) {
                existingBurrowWaypoint.burrowType = type
                burrow.type = type
            }
            existingBurrowWaypoint.timesDug = existingTimesDug
            if (type == BurrowType.START) existingBurrowWaypoint.dianaChainIds = emptySet()
            else if (owner != null) existingBurrowWaypoint.dianaChainIds = setOf(owner)
            burrow.waypoint = existingBurrowWaypoint
            if (wasUnknownType && source == BurrowSource.PARTICLE) {
                WaypointManager.playBurrowFoundSound()
            }
            return
        }

        val waypoint = Waypoint(type, pos.x, pos.y, pos.z)

        waypoint.timesDug = existingTimesDug
        if (owner != null) waypoint.dianaChainIds = setOf(owner)
        waypoint.dianaObservationDeadline = replacedObservationDeadline

        burrow.waypoint = waypoint
        WaypointManager.addWaypoint(waypoint, source == BurrowSource.PARTICLE)
    }

    internal fun clearPendingMob() {
        pendingMobDig = null
    }

    internal fun restorePendingMob(block: SboVec, now: Long) {
        pendingMobDig = MobDig(block, ChainTracker.failureTarget(block, now))
    }

    private fun onMobBurrowDeath() {
        val dig = pendingMobDig ?: return
        pendingMobDig = null
        DianaChainPersistence.pending?.record(PendingChains.Kind.FAILURE, dig.block)
        val target = dig.target
        if (target != null) {
            ChainTracker.onFailure(target)
            startedChains.onFailure(dig.block, candidates = target.positions)
        }
        val waypoint = WaypointManager.getWaypointAt(dig.block, KNOWN_BURROW)
        if (waypoint?.burrowType == BurrowType.MOB && waypoint.dianaChainIds.isEmpty()) {
            removeFromInternalState(dig.block)
            WaypointManager.removeWaypoint(waypoint)
            WaypointManager.removeWaypointAt(dig.block, SPADE_GUESS)
        }
        if (waypoint == null || waypoint.dianaChainIds.isEmpty()) markRecentlyRemoved(dig.block)
        SpadeGuessOptimizer.reset(chainFinished = true)
    }

    private fun refreshBurrows(expectedTimesDug: Int, burrowType: BurrowType? = null) {
        val pos = DianaEvents.lastWaypointClicked ?: SboVec.ZERO

        val dugWaypoint = WaypointManager.digWaypointAt(pos)
        val knownWaypoint = dugWaypoint?.takeIf { it.kind == KNOWN_BURROW }

        if (knownWaypoint?.burrowType == BurrowType.UNKNOWN && burrowType != null) {
            // Particle-confirmed burrows can still have an unknown type when dug.
            // Use the chat-derived type before applying Start/Mob cleanup rules.
            registerBurrow(
                pos = pos,
                type = burrowType,
                source = BurrowSource.CHAT,
                carriedTimesDug = knownWaypoint.timesDug
            )
        }

        if (null != dugWaypoint) {
            val previousTimesDug = dugWaypoint.timesDug
            val startBurrow = dugWaypoint.burrowType == BurrowType.START
            if (!startBurrow) {
                dugWaypoint.timesDug++
            }

            if (dugWaypoint.timesDug != expectedTimesDug) {
                // Fix up the times dug from chat message in case it ever desyncs
                dugWaypoint.timesDug = expectedTimesDug
            }
            if (dugWaypoint.timesDug != previousTimesDug) WaypointManager.markWaypointsChanged()

            if (startBurrow || dugWaypoint.timesDug >= 2) {
                markRecentlyRemoved(dugWaypoint.pos)

                if (knownWaypoint != null) {
                    removeFromInternalState(knownWaypoint.pos)
                }

                ArrowGuessBurrow.removeArrowGuessFromSubGuess(dugWaypoint.pos)
                ArrowGuessBurrow.removeFromInternalState(dugWaypoint.pos)

                WaypointManager.removeWaypoint(dugWaypoint)
                WaypointManager.removeWaypointAt(dugWaypoint.pos, SPADE_GUESS)
            }
        }

        // Counted timesDug above already
        ArrowGuessBurrow.flushRemovals()

        if (dugWaypoint != null && dugWaypoint.kind in guessKinds && burrowType != null) {
            // The user dug a Guess waypoint before particles updated it into a real burrow type.
            // We promote it into a real burrow and preserve progression state.
            registerBurrow(
                pos = pos,
                type = burrowType,
                source = BurrowSource.CHAT,
                carriedTimesDug = expectedTimesDug
            )

            markRecentlyRemoved(dugWaypoint.pos)
            WaypointManager.removeWaypoint(dugWaypoint)
        }
    }
}
