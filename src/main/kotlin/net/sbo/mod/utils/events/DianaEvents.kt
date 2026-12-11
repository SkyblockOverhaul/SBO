package net.sbo.mod.utils.events

import net.fabricmc.fabric.api.event.player.AttackBlockCallback
import net.sbo.mod.SBO
import net.sbo.mod.diana.burrows.BurrowDetector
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
    private val SPADE_CLICK_WINDOW_NS = TimeUnit.SECONDS.toNanos(2L)
    private data class SpadeClick(val pos: SboVec, val timeNs: Long)

    var lastBlockClicked: SboVec? = null
        private set
    var lastWaypointClicked: SboVec? = null
        private set
    private var lastBurrowClicked: SboVec? = null
    private var lastSpadeClick: SpadeClick? = null

    internal fun init() {
        registerBurrowDug()
        AttackBlockCallback.EVENT.register { player, _, _, pos, _ ->
            if (player === SBO.mc.player && World.isInHub()) {
                val blockPos = pos.toSboVec()
                ArrowGuessBurrow.recentClickedBlocks.add(blockPos)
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
        processBlockInteraction(pos)
        recordSpadeClick(pos)
    }

    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) {
        lastSpadeClick = null
    }

    private fun recordSpadeClick(pos: SboVec) {
        lastSpadeClick = SpadeClick(pos.center(), System.nanoTime())
    }

    internal fun takeRecentSpadeClick(now: Long): SboVec? {
        val click = lastSpadeClick ?: return null
        lastSpadeClick = null
        return click.pos.takeIf { now - click.timeNs in 0..SPADE_CLICK_WINDOW_NS }
    }

    private fun processBlockInteraction(pos: SboVec) {
        val waypoint = WaypointManager.getWaypointAt(pos, "burrow") ?: WaypointManager.getWaypointAt(pos, "arrow") ?: WaypointManager.getWaypointAt(pos, "guess") ?: WaypointManager.getWaypointAt(pos, "subGuess")
        if (waypoint != null) {
            waypoint.userInteractedWith = true
            lastWaypointClicked = waypoint.pos
        }

        if (BurrowDetector.hasKnownBurrowAt(pos)) {
            lastBurrowClicked = pos
        }
        lastBlockClicked = pos
    }

    private fun registerBurrowDug() {
        Register.onChatMessageCancelable(Pattern.compile("^§eYou (.*?) Griffin [Bb]urrow(.*?) §7\\((.*?)/(.*?)\\)$")) { _, matchResult ->
            val currentBurrow = matchResult.group(3).toIntOrNull() ?: return@onChatMessageCancelable true
            val maxBurrow = matchResult.group(4).toIntOrNull() ?: return@onChatMessageCancelable true
            SBOEvent.emit(BurrowDugEvent(
                currentBurrow,
                maxBurrow
            ))
            true
        }
    }
}
