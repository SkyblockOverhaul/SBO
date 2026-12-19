package net.sbo.mod.utils.events

import net.fabricmc.fabric.api.event.player.AttackBlockCallback
import net.sbo.mod.SBO
import net.sbo.mod.diana.guesses.ArrowGuessBurrow
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.diana.BurrowDugEvent
import net.sbo.mod.utils.events.impl.game.PlayerInteractEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import net.sbo.mod.utils.game.ItemLookup
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.game.isDianaSpade
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.waypoint.WaypointManager
import net.minecraft.world.InteractionResult
import net.sbo.mod.utils.math.SboVec.Companion.toSboVec
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import net.sbo.mod.utils.events.annotations.SboModule

@SboModule
object DianaEvents {
    internal const val CHAIN_FINISH_PREFIX = "§eYou finished the Griffin burrow chain!"
    private val SPADE_CLICK_WINDOW_NS = TimeUnit.SECONDS.toNanos(2L)
    private data class SpadeClick(val pos: SboVec, val timeNs: Long)

    private var lastDigClick: SpadeClick? = null
    private var lastSpadeClick: SpadeClick? = null
    private var lastSpawnWaypointClick: SpadeClick? = null

    // Dig confirmation can arrive after the player has clicked another block without a waypoint.
    internal var lastWaypointClicked: SboVec? = null
        private set

    internal fun init() {
        registerBurrowDug()
        AttackBlockCallback.EVENT.register { player, _, _, pos, _ ->
            if (player === SBO.mc.player && World.isInHub()) {
                val blockPos = pos.toSboVec()
                ArrowGuessBurrow.recentAttackedBlocks.add(blockPos)
                ArrowGuessBurrow.recentArrowOriginCandidates.add(blockPos)
                processBlockInteraction(blockPos)
                val item = player.mainHandItem
                if (!item.isEmpty && ItemLookup(item).isDianaSpade()) recordSpadeClick(blockPos)
            }
            InteractionResult.PASS
        }
    }

    @SboEvent
    fun onPlayerInteract(event: PlayerInteractEvent) {
        val action = event.action
        if (action != "useBlock") return
        if (!World.isInHub()) return
        val item = event.player.mainHandItem
        if (item.isEmpty) return
        val lookup = ItemLookup(item)
        if (!lookup.isDianaSpade()) return
        if (event.pos ==  null) return

        val pos = event.pos.toSboVec()
        ArrowGuessBurrow.recentArrowOriginCandidates.add(pos)
        processBlockInteraction(pos)
        recordSpadeClick(pos)
    }

    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) {
        clearDigClick()
    }

    internal fun clearDigClick() {
        lastWaypointClicked = null
        lastSpadeClick = null
        lastDigClick = null
        lastSpawnWaypointClick = null
    }

    private fun recordSpadeClick(pos: SboVec) {
        val now = System.nanoTime()
        val click = SpadeClick(pos, now)
        lastSpadeClick = click
        lastDigClick = click
    }

    internal fun takeRareSpawnDigPosition(now: Long): SboVec? {
        val waypointClick = lastSpawnWaypointClick
        val spadeClick = lastSpadeClick
        lastSpawnWaypointClick = null
        lastSpadeClick = null
        return (waypointClick.recentBlock(now) ?: spadeClick.recentBlock(now))?.center()
    }

    // Confirmations can arrive after another spade click on the grass in front of the burrow.
    internal fun confirmedDigBlock(now: Long): SboVec? =
        lastWaypointClicked?.roundLocationToBlock() ?: lastDigClick.recentBlock(now)

    private fun SpadeClick?.recentBlock(now: Long): SboVec? =
        this?.takeIf { now - it.timeNs in 0..SPADE_CLICK_WINDOW_NS }?.pos

    private fun processBlockInteraction(pos: SboVec) {
        val waypoint = WaypointManager.getWaypointAt(pos, "burrow") ?: WaypointManager.getWaypointAt(pos, "arrow") ?: WaypointManager.getWaypointAt(pos, "guess") ?: WaypointManager.getWaypointAt(pos, "subGuess")
        if (waypoint != null) {
            waypoint.userInteractedWith = true
            lastWaypointClicked = waypoint.pos
            lastSpawnWaypointClick = SpadeClick(pos, System.nanoTime())
        }
    }

    private fun registerBurrowDug() {
        Register.onChatMessageCancelable(Pattern.compile("^§eYou (.*?) Griffin [Bb]urrow(.*?) §7\\((.*?)/(.*?)\\)$")) { _, matchResult ->
            val currentBurrow = matchResult.group(3).toIntOrNull() ?: return@onChatMessageCancelable true
            val maxBurrow = matchResult.group(4).toIntOrNull() ?: return@onChatMessageCancelable true
            SBOEvent.emit(BurrowDugEvent(
                currentBurrow,
                maxBurrow,
                matchResult.group().startsWith(CHAIN_FINISH_PREFIX)
            ))
            true
        }
    }
}
