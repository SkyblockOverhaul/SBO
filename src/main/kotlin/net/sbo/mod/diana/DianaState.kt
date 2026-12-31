package net.sbo.mod.diana

import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import java.util.EnumSet
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.tracker.Tracker
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.TickScheduler.sleep
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.entity.DianaMobDeathEvent
import net.sbo.mod.utils.events.impl.guis.GuiOpenEvent
import net.sbo.mod.utils.game.InventoryUtils.playerHasItem
import net.sbo.mod.utils.game.isDianaSpade
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.math.SboVec.Companion.toSboVec
import net.sbo.mod.utils.waypoint.WaypointManager.removeNearbyRareMobWaypointAt
import net.sbo.mod.utils.events.annotations.SboModule

/** Diana state while hunting: the spade in the inventory, lootshares, recent mob deaths and sack tracking. */
@SboModule
object DianaState {
    private var lastLootShare: Long = 0L
    var allowSackTracking: Boolean = true
    var hasSpade: Boolean = false
    private var lastDianaMobDeath: Long = 0L
    private val trackedLootshares = EnumSet.noneOf(RareMob::class.java)

    private fun onLootShare() {
        lastLootShare = System.nanoTime()
    }

    private fun notifyUserOfLs(mob: RareMob) {
        if (Trackers.assumeAllLS) {
            Chat.chat("§6[SBO] §eRegistered Lootshare ${mob.display}!", true)
        }
    }

    fun init() {
        Register.onChatMessageCancelable(Pattern.compile("^§e§lLOOT SHARE §fYou received .*? for assisting .*?!?$")) { _, _ ->
            onLootShare()
            true
        }

        Register.onTick(20) { // maybe better way to register this
            hasSpade = playerHasItem { it.isDianaSpade() }
        }

        /*Register.command("sbotestlschimdrop") {
            handleDianaMobDeath("Minos Inquisitor", 30.0f)
            RareDrops.onChatDrop("Enchanted Book (Chimera 1) §b(+§b566 ✯ Magic Find)")
        }

        Register.command("sbotestdrops") {
            RareDrops.onChatDrop("Daedalus Stick §b(+§b483 ✯ Magic Find)")
            RareDrops.onChatDrop("Minos Relic §b(+§b483 ✯ Magic Find)")
            RareDrops.onChatDrop("Crown of Greed")
            RareDrops.onChatDrop("Myth the Fish")
            RareDrops.onChatDrop("Daedalus Stick")
            RareDrops.onChatDrop("Shimmering Wool §b(+§b483 ✯ Magic Find)")
        }

        Register.command("sbotestbraideddrop") {
            RareDrops.onBraidedFeather()
        }

        Register.command("sbotestchimdrop") {
            RareDrops.onChatDrop("Enchanted Book (Chimera 1) §b(+§b566 ✯ Magic Find)")
        }*/
    }

    @SboEvent
    fun onDianaMobDeath(event: DianaMobDeathEvent) {
        if (LootshareDisplay.onMobDeath(event.name, event.entity)) onLootShare()
        handleDianaMobDeath(event.name, event.entity.distanceTo(mc.player!!), event.entity.blockPosition().toSboVec())
    }

    private fun handleDianaMobDeath(name: String, dist: Float, pos: SboVec) {
        val nearby = dist <= 30
        val last = Tracker.lastSpawnedMobName
        val lsOverride = Trackers.assumeAllLS && nearby && (last == null || !name.contains(last)) // we need to check if dying mob is not spawned by user by comparing to last spawned mob to avoid counting self-mob as lootshare
        // Preserve the original death-message match priority for names containing multiple mobs.
        val mob = when {
            RareMob.INQ.display in name -> RareMob.INQ
            RareMob.KING.display in name -> RareMob.KING
            RareMob.SPHINX.display in name -> RareMob.SPHINX
            RareMob.MANTICORE.display in name -> RareMob.MANTICORE
            else -> null
        }
        if (mob != null) {
            RareMobKillTime.onMobDeath(mob, nearby)
            removeNearbyRareMobWaypointAt(pos)
            if (lsOverride) onLootShare()
            if (gotLootShareRecently() && trackedLootshares.add(mob)) {
                notifyUserOfLs(mob)
                Tracker.trackLootshare(mob)
                sleep(2000) { trackedLootshares.remove(mob) }
            }
        }

        if (nearby) {
            allowSackTracking = true
            lastDianaMobDeath = System.nanoTime()
        }
    }

    @SboEvent
    fun onGuiOpen(event: GuiOpenEvent) {
        sleep(200) {
            if (event.screen.title.string == "Sack of Sacks") allowSackTracking = false
        }
    }

    /**
     * Checks if the player has received loot share recently.
     * @param timeframe The timeframe in seconds to check against. Default is 2 seconds.
     */
    fun gotLootShareRecently(timeframe: Long = 2): Boolean = getSecondsPassedSinceNano(lastLootShare) <= timeframe

    fun dianaMobDiedRecently(seconds: Long = 2): Boolean = getSecondsPassedSinceNano(lastDianaMobDeath) <= seconds

    private fun getSecondsPassedSinceNano(timestamp: Long): Long = (System.nanoTime() - timestamp) / TimeUnit.SECONDS.toNanos(1L)
}
