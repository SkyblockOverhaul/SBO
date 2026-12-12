package net.sbo.mod.diana.tracker

import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.DianaState
import net.sbo.mod.overlays.ArchfiendTracker
import net.sbo.mod.overlays.DianaLoot
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.TickScheduler.sleep
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.game.ItemLookup
import net.sbo.mod.utils.game.ItemPrices
import net.sbo.mod.utils.game.World
import net.minecraft.world.item.ItemStack
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

/**
 * The High Class Archfiend Helmet doubles or deletes every mob drop while worn. Hypixel sends the drop message first
 * ("RARE DROP! Chimera") and right after it what the helmet did ("JACKPOT! You just DOUBLED a Chimera!"). So with the
 * helmet on a drop waits for that second message, see [resolve].
 *
 * Only drops counted from their message need this. Sacks and the inventory already show what is left of a drop, and a
 * shard message comes after the helmet did its thing: doubled shards are in its amount, deleted ones send none.
 */
@SboModule
object ArchfiendHelmet {
    private const val HELMET_ID = "HIGH_CLASS_ARCHFIEND_HELMET"
    private const val HELMET_SLOT = 39

    /** How long a drop waits for the helmet's message. They come together, so this is only for drops it does not touch. */
    private const val WAIT_MS = 1000L
    /** The helmet can be swapped off before the drop message comes in. */
    private val SWAP_NANOS = TimeUnit.SECONDS.toNanos(2)

    /** The amount is what dropped before the helmet changed it: "DOUBLED a Sphinx Shard x2" gives 4 shards. */
    internal val message: Pattern = Pattern.compile(
        "^(?:JACKPOT|WOMP WOMP)! You(?:r High Class Archfiend Helmet)? just (DOUBLED|DELETED) an? (.+?)(?: x([\\d,]+))?!$"
    )
    // A dye says it in its own broadcast
    private val dyeMessage = Pattern.compile("^(?:Miraculously|Tragically), this item was (DOUBLED|DELETED) by their High Class Archfiend Helmet!")

    private val book = Regex("^Enchanted Book \\((.+)\\)$")

    private class WaitingDrop(val name: String, val onResult: (amount: Int) -> Unit)

    private val waiting = mutableListOf<WaitingDrop>()
    private var lastStack: ItemStack? = null
    private var lastWorn: Long? = null

    var isWorn = false
        private set

    fun init() {
        Register.onTick {
            // The slot holds a new stack whenever the server changes it, so the item is only read then
            val stack = mc.player?.inventory?.getItem(HELMET_SLOT)
            if (stack !== lastStack) {
                lastStack = stack
                isWorn = stack != null && !stack.isEmpty && ItemLookup(stack).sbId == HELMET_ID
            }
            if (isWorn) lastWorn = System.nanoTime()
        }

        Register.onChatMessageCancelable(message, noFormatting = true) { _, match ->
            // Read before finish: the matcher is reused for every message, and the drop message SBO sends there resets it
            val doubled = match.group(1) == "DOUBLED"
            val item = match.group(2)
            val amount = match.group(3)?.replace(",", "")?.toIntOrNull() ?: 1
            finish(doubled) { item in it }
            track(item, amount, doubled)
            true
        }

        Register.onChatMessageCancelable(dyeMessage, noFormatting = true) { _, match ->
            val doubled = match.group(1) == "DOUBLED"
            if (finish(doubled) { it == DYE }) track(DYE, 1, doubled)
            true
        }
    }

    internal const val DYE = "Mythological Dye"

    /**
     * Calls [onResult] with how many of a drop the player got: 2 when the helmet doubled it, 0 when it deleted it.
     * Right away with 1 when the helmet is not worn.
     * @param drop the drop message, has the item name in it
     */
    fun resolve(drop: String, onResult: (amount: Int) -> Unit) {
        val worn = lastWorn
        if (!isWorn && (worn == null || System.nanoTime() - worn > SWAP_NANOS)) {
            onResult(1)
            return
        }
        val waitingDrop = WaitingDrop(drop.removeFormatting(), onResult)
        waiting += waitingDrop
        sleep(WAIT_MS) {
            if (waiting.remove(waitingDrop)) onResult(1)
        }
    }

    /** Ends the wait of the first drop that [matches]. False when none waits. */
    private fun finish(doubled: Boolean, matches: (String) -> Boolean): Boolean {
        val drop = waiting.firstOrNull { matches(it.name) } ?: return false
        waiting.remove(drop)
        drop.onResult(if (doubled) 2 else 0)
        return true
    }

    /** Counts what the helmet did to a Diana drop for its tracker, at the price the item has right now. */
    private fun track(item: String, amount: Int, doubled: Boolean) {
        val id = itemId(item)
        if (!World.isInHub() || !DianaState.hasSpade || !isDianaDrop(id)) return
        val coins = ItemPrices.getItemPrice(id, amount)
        listOf(DataManager.dianaTrackerMayorData, DataManager.dianaTrackerSessionData, DataManager.dianaTrackerTotalData).forEach {
            if (doubled) {
                it.items.ARCHFIEND_DOUBLED++
                it.items.ARCHFIEND_GAINED += coins
                it.items.ARCHFIEND_DOUBLED_ITEMS.merge(item, 1, Int::plus)
                it.items.ARCHFIEND_GAINED_ITEMS.merge(item, coins) { old, new -> old + new }
            } else {
                it.items.ARCHFIEND_DELETED++
                it.items.ARCHFIEND_LOST += coins
                it.items.ARCHFIEND_DELETED_ITEMS.merge(item, 1, Int::plus)
                it.items.ARCHFIEND_LOST_ITEMS.merge(item, coins) { old, new -> old + new }
            }
        }
        DataManager.saveTrackerData()
        ArchfiendTracker.updateLines()
    }

    /** Other Hub mobs drop things as well, like Potatoes. Minos Hunter Shards have no line in [DianaLoot] yet. */
    private fun isDianaDrop(id: String): Boolean = DianaLoot.itemColor(id) != null || id == "MINOS_HUNTER_SHARD"

    /** How the tracker shows an item of the helmet's message, a book by its enchant. */
    internal fun displayName(item: String): String = book.find(item)?.groupValues?.get(1) ?: item

    /** The id [ItemPrices] knows an item of the helmet's message by. */
    internal fun itemId(item: String): String {
        val enchant = book.find(item)?.groupValues?.get(1)
        return when {
            enchant == "Chimera I" || enchant == "Chimera 1" -> "CHIMERA"
            enchant == "Looting VII" || enchant == "Looting 7" -> "LOOTING_7"
            item == "Enchanted Gold Ingot" -> "ENCHANTED_GOLD"
            else -> item.replace("'", "").toItemId()
        }
    }
}
