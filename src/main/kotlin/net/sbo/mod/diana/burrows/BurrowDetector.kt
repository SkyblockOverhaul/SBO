package net.sbo.mod.diana.burrows

import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import net.sbo.mod.diana.RareMobKillTime
import net.sbo.mod.diana.guesses.ArrowGuessBurrow
import net.sbo.mod.diana.guesses.SpadeGuessOptimizer
import net.sbo.mod.settings.categories.Burrows
import net.sbo.mod.settings.categories.Debug
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.DianaEvents
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.diana.BurrowDugEvent
import net.sbo.mod.utils.events.impl.packets.ParticleReceiveEvent
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.waypoint.Waypoint
import net.sbo.mod.utils.waypoint.WaypointManager
import java.util.*
import java.util.regex.Pattern
import java.util.concurrent.TimeUnit
import net.minecraft.core.particles.ParticleTypes as MCParticleTypes
import net.sbo.mod.diana.DianaState
import net.sbo.mod.utils.events.annotations.SboModule

@SboModule
object BurrowDetector {
    private val deathMessageRegex = Regex("""^§c ☠ §7You .+$""")

    internal val burrows = mutableMapOf<String, Burrow>()
    private val internalStateWaypoints = mutableMapOf<String, Waypoint>()
    private var lastDugOutBurrowPos: SboVec = SboVec.ZERO

    private val RECENTLY_REMOVED_DURATION_NS = TimeUnit.SECONDS.toNanos(1)
    private val recentlyRemoved = mutableMapOf<String, Long>()

    private val CHAIN_DURATION_NS = TimeUnit.MINUTES.toNanos(30L)

    private val chainExpirations = ArrayDeque<Long>()

    var pendingUseSpadeTitle: String? = null
    private var useSpadeReason = ""

    // The optimizer rechecks proximity itself when a failed use brings the spot back.
    val restorableSpadeTitle: String?
        get() = if (useSpadeReason == "spot") null else pendingUseSpadeTitle

    val chains: Int
        get() {
            purgeExpiredChains()
            return chainExpirations.size
        }

    private fun purgeExpiredChains() {
        val now = System.nanoTime()

        while (chainExpirations.isNotEmpty() && chainExpirations.first() <= now) {
            chainExpirations.removeFirst()
        }
    }

    internal fun chainExpirations(): List<Long> {
        purgeExpiredChains()
        return chainExpirations.toList()
    }

    internal fun restoreChains(expirations: List<Long>) {
        chainExpirations.addAll(expirations)
    }

    internal fun restoreBurrow(burrow: Burrow) {
        burrows[blockKey(burrow.pos)] = burrow
    }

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
        Register.command("sboclearburrows", "sbocb") {
            WaypointManager.removeAllOfType("world")
            WaypointManager.removeAllOfType("guess")
            WaypointManager.removeAllOfType("arrow")
            WaypointManager.removeAllOfType("subGuess")
            WaypointManager.removeAllOfType("rareMob")
            WaypointManager.removeAllOfType("burrow")
            WaypointManager.removeAllOfType("debug")
            burrows.clear()
            recentlyRemoved.clear()
            ArrowGuessBurrow.allGuesses.clear()
            chainExpirations.clear()
            ChainTracker.clear()
            SpadeGuessOptimizer.reset()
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
            val wayp = Waypoint("Test", pos.x, pos.y, pos.z, type = "debug", ttl = 30)
            wayp.preventInvalidRemoval = true

            WaypointManager.addWaypoint(wayp)
        }

        Register.command("sbodebugburrows") { // TODO: Maybe remove at some point once we're fully sure internal state cannot bug out
            for (known in burrows.values) {
                if (!WaypointManager.waypointExists("burrow", known.pos).first) {
                    val wayp = Waypoint("Internal Known (Debug)", known.pos.x, known.pos.y, known.pos.z, type = "debug", ttl = 30)
                    wayp.preventInvalidRemoval = true

                    WaypointManager.addWaypoint(wayp)
                }
            }

            for (arrow in ArrowGuessBurrow.allGuesses) {
                val curr = arrow.getCurrent()
                if (!WaypointManager.waypointExists("arrow", curr).first) {
                    val wayp = Waypoint("Internal Arrow (Debug)", curr.x, curr.y, curr.z, type = "debug", ttl = 30)
                    wayp.preventInvalidRemoval = true

                    WaypointManager.addWaypoint(wayp)
                }
            }
        }

        Register.onChatMessage(deathMessageRegex) { _, _ ->
            if (!World.isInHub()) return@onChatMessage
            RareMobKillTime.clearTimers()
            refreshBurrows(deathOriginating = true, expectedTimesDug = 1)
        }

        // A handler, not a listener: listeners never see messages the Diana message hider hides, like this one
        Register.onChatMessageCancelable(Pattern.compile("""^§eYou finished the Griffin burrow chain!.*$""")) { _, _ ->
            // BurrowDugEvent only triggers when you get the "You dug out a Griffin Burrow!" message.
            // The chain finished message does not trigger it.
            chainFinish()

            // We need to update lastDugOutBurrowPos manually here since BurrowDugEvent does not set it since it is not triggered.
            lastDugOutBurrowPos = DianaEvents.lastWaypointClicked ?: SboVec.ZERO
            refreshBurrows(deathOriginating = false, expectedTimesDug = 2)

            val anyClose = WaypointManager.getAllGuessesAndBurrows().any { it.distanceToPlayer < Burrows.chainEndTitleDistance }
            if (Burrows.showTitleWhenChainEnds && !anyClose) requestSpade("chain")
            true
        }

        // A handler, not a listener: listeners never see messages the Diana message hider hides, like mob spawns
        Register.onChatMessageCancelable(Pattern.compile("""§eYou (?:just )?dug (?!.*\(\d+/\d+\)$)""")) { message, _ ->
            // BurrowDugEvent only triggers when you get the "You dug out a Griffin Burrow!" message.
            // Mob spawns, feather drops, and Myth the Fish use different chat messages.

            // We need to update lastDugOutBurrowPos manually here since BurrowDugEvent does not set it since it is not triggered.
            lastDugOutBurrowPos = DianaEvents.lastWaypointClicked ?: SboVec.ZERO
            refreshBurrows(
                deathOriginating = false,
                expectedTimesDug = 1,
                burrowType = parseTypeFromChatMsg(message.string)
            )
            true
        }

        Register.onTick {
            updateInternalStateWaypoints()

            pendingUseSpadeTitle?.let {
                if (!canShowUseSpade()) {
                    pendingUseSpadeTitle = null
                    return@let
                }
                Chat.showTitle(it, "", 0, 1, 0)
            }
        }
    }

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
                if (!WaypointManager.waypointExists("burrow", known.pos).first) {
                    candidates.putIfAbsent(blockKey(known.pos), "Internal Known (Debug)" to known.pos)
                }
            }
        }
        val allGuesses = ArrowGuessBurrow.allGuesses
        if (allGuesses.isNotEmpty()) {
            allGuesses.forEach { arrow ->
                val pos = arrow.getCurrent()
                if (!WaypointManager.waypointExists("arrow", pos).first) {
                    candidates.putIfAbsent(blockKey(pos), "Internal Arrow (Debug)" to pos)
                }
            }
        }

        val debugWaypoints = if (candidates.isEmpty()) emptyList() else WaypointManager.getWaypointsOfType("debug")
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
            val waypoint = Waypoint(text, pos.x, pos.y, pos.z, type = "debug", ttl = 0)
            waypoint.preventInvalidRemoval = true
            WaypointManager.addWaypoint(waypoint)
            internalStateWaypoints[key] = waypoint
        }
    }

    private fun blockKey(pos: SboVec): String {
        val block = pos.roundLocationToBlock()
        return "${block.x.toInt()} ${block.y.toInt()} ${block.z.toInt()}"
    }

    private fun chainFinish() {
        purgeExpiredChains()
        // A new chain starts somewhere, even where you've already looked
        SpadeGuessOptimizer.reset(chainFinished = true)

        if (chainExpirations.isNotEmpty()) {
            chainExpirations.removeFirst()
        }
    }

    private fun chainStart() {
        purgeExpiredChains()
        chainExpirations.addLast(System.nanoTime() + CHAIN_DURATION_NS)
    }

    private fun refreshChainTimer() {
        purgeExpiredChains()

        if (chainExpirations.isEmpty()) {
            return
        }

        chainExpirations.removeFirst()
        chainExpirations.addLast(System.nanoTime() + CHAIN_DURATION_NS)
    }

    private fun parseTypeFromChatMsg(message: String): String {
        if ("Griffin Feather" in message || " coins!" in message || "Mythos Fragment" in message || "Braided Griffin Feather" in message || "Myth the Fish" in message) {
            return "Treasure"
        }

        return "Mob" // assume mob if not a known treasure drop
    }

    private fun canShowUseSpade() = Burrows.spadeGuess && DianaState.hasSpade && World.isInHub()

    fun requestSpade(reason: String) {
        if (!canShowUseSpade()) return

        val color = if (reason == "failure") "c" else "e"

        pendingUseSpadeTitle = "§${color}Use Spade!"
        useSpadeReason = reason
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
        ChainTracker.onBurrowDug(event.currentBurrow, event.maxBurrow, DianaEvents.confirmedDigBlock(System.nanoTime()))
        when {
            event.currentBurrow == 1 -> chainStart()

            event.currentBurrow != event.maxBurrow -> refreshChainTimer()

            // last burrow: do nothing
            // chainFinish() is already handled by chat
        }
        // Until the chain is finished the spade points at its next burrow
        if (event.currentBurrow != event.maxBurrow) SpadeGuessOptimizer.onChainDig()

        if (!Burrows.closeBurrowDetection) return
        lastDugOutBurrowPos = DianaEvents.lastWaypointClicked ?: SboVec.ZERO
        refreshBurrows(deathOriginating = false, expectedTimesDug = 2)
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

            WaypointManager.removeWaypointAt(pos, "burrow")
            WaypointManager.removeWaypointAt(pos, "arrow")
            WaypointManager.removeWaypointAt(pos, "subGuess")
            WaypointManager.removeWaypointAt(pos, "guess")
            WaypointManager.removeWaypointAt(pos, "rareMob")
            WaypointManager.removeWaypointAt(pos, "world")
            WaypointManager.removeWaypointAt(pos, "debug")

            ArrowGuessBurrow.removeSubGuessFromInternalState(pos)
            ArrowGuessBurrow.removeOrMoveFromInternalState(pos)

            return
        }

        burrowDetect(packet, event.burrowParticleType() ?: return)
    }

    private fun burrowDetect(packet: ClientboundLevelParticlesPacket, particleType: String) {
        val pos = SboVec(packet.x, packet.y, packet.z).roundLocationToBlock().down()
        val posString = blockKey(pos)

        if (wasRecentlyRemoved(posString)) return

        val type = when (particleType) {
            // Footsteps spread half a block around the burrow, one on the edge lands on the block next to it: they only
            // add to a burrow a particle in the middle of its block already found
            "FOOTSTEP" -> {
                burrows[posString]?.hasFootstep = true
                return
            }
            "ENCHANT" -> {
                val burrow = burrows.getOrPut(posString) { Burrow(pos) }
                burrow.hasEnchant = true
                confirmFromParticles(burrow)
                registerUnknownBurrow(burrow)
                return
            }
            "EMPTY" -> "Start"
            "MOB" -> "Mob"
            "TREASURE" -> "Treasure"
            else -> return
        }

        registerBurrow(pos, type, "particle")
    }

    private fun registerUnknownBurrow(burrow: Burrow) {
        if (burrow.type != null || burrow.waypoint != null) return

        val existingWaypoint = WaypointManager.getWaypointAt(burrow.pos, "burrow")
        if (existingWaypoint != null) {
            burrow.waypoint = existingWaypoint
            burrow.type = existingWaypoint.text.takeIf { it != "Guess" }
            return
        }

        val waypoint = Waypoint("Guess", burrow.pos.x, burrow.pos.y, burrow.pos.z, type = "burrow")
        burrow.waypoint = waypoint
        WaypointManager.addWaypoint(waypoint, playSound = false)
    }

    private fun registerBurrow(
        pos: SboVec,
        type: String,
        source: String,
        carriedTimesDug: Int? = null
    ) {
        if (!Burrows.closeBurrowDetection) return

        val posString = blockKey(pos)
        val burrow = burrows.getOrPut(posString) {
            Burrow(pos)
        }
        if (source == "particle") confirmFromParticles(burrow)

        if (burrow.type == null || burrow.waypoint?.text == "Guess") {
            burrow.type = type
        }

        ArrowGuessBurrow.removeArrowGuessFromSubGuess(pos)
        ArrowGuessBurrow.removeFromInternalState(pos)
        WaypointManager.removeWaypointAt(pos, "guess")

        val existingTimesDug =
            carriedTimesDug
                ?: burrow.waypoint?.timesDug
                ?: WaypointManager.getWaypointAt(pos, "burrow")?.timesDug
                ?: WaypointManager.getWaypointAt(pos, "arrow")?.timesDug
                ?: WaypointManager.getWaypointAt(pos, "guess")?.timesDug
                ?: WaypointManager.getWaypointAt(pos, "subGuess")?.timesDug
                ?: 0

        val existingBurrowWaypoint = WaypointManager.getWaypointAt(pos, "burrow")
        if (existingBurrowWaypoint != null) {
            val wasUnknownType = existingBurrowWaypoint.text == "Guess"
            if (wasUnknownType) {
                existingBurrowWaypoint.text = type
                burrow.type = type
            }
            existingBurrowWaypoint.timesDug = existingTimesDug
            burrow.waypoint = existingBurrowWaypoint
            if (wasUnknownType && source == "particle") {
                WaypointManager.playBurrowFoundSound()
            }
            return
        }

        val waypoint = Waypoint(
            type,
            pos.x, pos.y, pos.z,
            type = "burrow"
        )

        waypoint.timesDug = existingTimesDug

        burrow.waypoint = waypoint
        WaypointManager.addWaypoint(waypoint, source == "particle")
    }

    private fun refreshBurrows(deathOriginating: Boolean, expectedTimesDug: Int, burrowType: String? = null) {
        val pos = lastDugOutBurrowPos

        val knownWaypoint = WaypointManager.getWaypointAt(pos, "burrow")

        // Try known burrow first, then arrow, then precise
        val dugWaypoint = knownWaypoint ?: WaypointManager.getWaypointAt(pos, "arrow") ?: WaypointManager.getWaypointAt(pos, "guess") ?: WaypointManager.getWaypointAt(pos, "subGuess")

        if (knownWaypoint?.text == "Guess" && burrowType != null) {
            // Particle-confirmed burrows can still have an unknown type when dug.
            // Use the chat-derived type before applying Start/Mob cleanup rules.
            registerBurrow(
                pos = pos,
                type = burrowType,
                source = "chat",
                carriedTimesDug = knownWaypoint.timesDug
            )
        }

        if (null != dugWaypoint) {
            val startBurrow = dugWaypoint.text == "Start"
            val mobBurrow = dugWaypoint.text == "Mob" || burrowType == "Mob"

            // Count if not death originating and not start burrow (will still count if was a guess and not known burrow)
            val shouldCount = !deathOriginating && !startBurrow

            if (shouldCount) {
                dugWaypoint.timesDug++
            }

            if (dugWaypoint.timesDug != expectedTimesDug) {
                // Fix up the times dug from chat message in case it ever desyncs
                dugWaypoint.timesDug = expectedTimesDug
            }

            // Remove if:
            // 1. Not death originating (was called from BurrowDugEvent) and the burrow type is Start (Start burrows only need to be dug once)
            // 2. Not death originating (was called from BurrowDugEvent) and times dug is 2 or more (Treasure/Mob burrow that was fully dug out)
            // 3. Death originating (was called after self player dies) and last dug burrows times dug is 1 or more, and it was a Mob burrow (A mob burrow was dug once and the player died to the mob)
            val death = deathOriginating && dugWaypoint.timesDug >= 1 && mobBurrow
            val removalCondition = !deathOriginating && startBurrow || !deathOriginating && dugWaypoint.timesDug >= 2 || death

            if (removalCondition) {
                if (death) {
                    chainFinish() // dying finishes (fails) a chain
                    Chat.chat("§6[SBO] §eRemoved Mob burrow waypoint since you died.", true)
                }

                markRecentlyRemoved(dugWaypoint.pos)

                if (knownWaypoint != null) {
                    removeFromInternalState(knownWaypoint.pos)
                }

                ArrowGuessBurrow.removeArrowGuessFromSubGuess(dugWaypoint.pos)
                ArrowGuessBurrow.removeFromInternalState(dugWaypoint.pos)

                WaypointManager.removeWaypoint(dugWaypoint)
            }
        }

        // Counted timesDug above already
        ArrowGuessBurrow.flushRemovals()

        if (dugWaypoint != null && (dugWaypoint.type == "guess" || dugWaypoint.type == "arrow" || dugWaypoint.type == "subGuess") && burrowType != null) {
            // The user dug a Guess waypoint before particles updated it into a real burrow type.
            // We promote it into a real burrow and preserve progression state.
            registerBurrow(
                pos = pos,
                type = burrowType,
                source = "chat",
                carriedTimesDug = expectedTimesDug
            )

            markRecentlyRemoved(dugWaypoint.pos)
            WaypointManager.removeWaypoint(dugWaypoint)
        }
    }
}
