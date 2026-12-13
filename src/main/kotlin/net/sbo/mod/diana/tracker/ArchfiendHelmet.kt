package net.sbo.mod.diana.tracker

import net.sbo.mod.SBO.mc
import net.sbo.mod.overlays.ArchfiendTracker
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.ProfileData
import net.sbo.mod.utils.data.SboFolder
import net.sbo.mod.utils.data.TrackerLock
import net.sbo.mod.utils.data.configs.diana.DianaItemsData
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.TickScheduler.sleep
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.game.ItemLookup
import net.sbo.mod.utils.game.ItemPrices
import net.sbo.mod.utils.http.Http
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
    /** The broadcast of a dye drop: who got it and which dye. */
    internal val dyeDrop: Pattern = Pattern.compile("^[A-Z ]*WOW! (.*?) \\w+ an? (.+? Dye)!")
    /** What the helmet did to a dye comes right after its broadcast and does not name it. */
    private val dyeMessage = Pattern.compile("^(?:Miraculously|Tragically), this item was (DOUBLED|DELETED) by their High Class Archfiend Helmet!")

    private val dyePlayer = Regex("^(?:\\[[^]]*]\\s*)*(\\w+)")

    private val book = Regex("^Enchanted Book \\((.+)\\)$")
    private val enchantLevel = Regex("^(.+?) ([IVX]+|\\d+)$")
    private val romanValues = mapOf('I' to 1, 'V' to 5, 'X' to 10)

    /** Whose trackers are loaded. */
    private data class TrackerOwner(val account: String, val profile: String, val alpha: Boolean)

    private fun trackerOwner() = TrackerOwner(SboFolder.uuid, ProfileData.current, DataManager.alphaActive)

    private val waiting = WaitingDrops(::trackerOwner)
    private var lastStack: ItemStack? = null
    private var lastWorn: Long? = null
    private var lastWornBy: TrackerOwner? = null

    var isWorn = false
        private set

    /**
     * The helmet's slot holds a new stack whenever the server changes it, so its item is only read then.
     *
     * The groups of a message are read before [WaitingDrops.finish]: the matcher is reused for every message, and the
     * drop message SBO sends there resets it.
     */
    fun init() {
        Register.onTick {
            val stack = mc.player?.inventory?.getItem(HELMET_SLOT)
            if (stack !== lastStack) {
                lastStack = stack
                isWorn = stack != null && !stack.isEmpty && ItemLookup(stack).sbId == HELMET_ID
            }
            if (isWorn) {
                lastWorn = System.nanoTime()
                lastWornBy = trackerOwner()
            }
        }
        Register.onTick(20) { priceWaitingDrops() }

        Register.onChatMessageCancelable(message, noFormatting = true) { _, match ->
            val doubled = match.group(1) == "DOUBLED"
            val item = match.group(2)
            val amount = match.group(3)?.replace(",", "")?.toIntOrNull() ?: 1
            val drop = waiting.finish(if (doubled) 2 else 0) { item in it }
            if (drop == null || waiting.isCurrent(drop)) track(item, amount, doubled)
            true
        }

        Register.onChatMessageCancelable(dyeMessage, noFormatting = true) { _, match ->
            val doubled = match.group(1) == "DOUBLED"
            waiting.finish(if (doubled) 2 else 0) { it.endsWith(" Dye") }?.let { if (waiting.isCurrent(it)) track(it.name, 1, doubled) }
            true
        }
    }

    internal const val DYE = "Mythological Dye"

    /** Whether the player a dye broadcast names, with ranks like "[MVP+] Alice", is the one with [name]. */
    internal fun isDyeOf(player: String, name: String?): Boolean {
        val own = name?.trim()
        return !own.isNullOrEmpty() && dyePlayer.find(player.removeFormatting().trim())?.groupValues?.get(1).equals(own, ignoreCase = true)
    }

    /**
     * Whether the prices of all items are needed: while the helmet is worn, and for drops that still wait for their
     * price. Never with the tracker off, the drops of that time get their coins once it is turned on.
     */
    fun needsPrices(): Boolean =
        Trackers.archfiendTracker != Trackers.TrackerMode.OFF && (isWorn || trackedItems().any(::hasUnpriced))

    /**
     * Calls [onResult] with how many of a drop the player got: 2 when the helmet doubled it, 0 when it deleted it.
     * Right away with 1 when the helmet is not worn, never when another profile is loaded by then.
     *
     * Only for mob drops and dyes, the helmet does not change what comes out of a burrow. Dyes that are no Diana drops
     * wait here too, for the helmet's own tracker.
     * @param drop the drop message, has the item name in it
     */
    fun resolve(drop: String, onResult: (amount: Int) -> Unit) {
        val worn = lastWorn
        if (!isWorn && (worn == null || System.nanoTime() - worn > SWAP_NANOS || lastWornBy != trackerOwner())) {
            onResult(1)
            return
        }
        val waitingDrop = waiting.add(drop.removeFormatting(), onResult)
        sleep(WAIT_MS) { waiting.timeOut(waitingDrop) }
    }

    /**
     * Counts what the helmet did to any drop for its tracker, at the price the item has right now: bazaar, AH or NPC,
     * whichever is highest, see [ItemPrices.getItemPrice]. While that price is not loaded yet, the drop waits for it.
     * Like for every drop, an event that ended goes to the past events first.
     */
    private fun track(item: String, amount: Int, doubled: Boolean) {
        MayorReset.check()
        val coins = coinsOf(item, amount)
        TrackerLock.change {
            listOf(DataManager.dianaTrackerMayorData, DataManager.dianaTrackerSessionData, DataManager.dianaTrackerTotalData).forEach {
                count(it.items, item, amount, doubled, coins)
            }
            DataManager.dianaTrackerMayorData.lastTrackedAt = Http.serverTimeMillis()
        }
        DataManager.saveTrackerData()
        ArchfiendTracker.updateLines()
    }

    /** What [amount] of an item are worth, null while the data for it is not loaded. */
    private fun coinsOf(item: String, amount: Int): Long? {
        if (needsItemList(item) && !ItemPrices.itemListLoaded) return null
        val id = itemId(item)
        return if (ItemPrices.isPriceLoaded(id)) ItemPrices.getItemPrice(id, amount) else null
    }

    /** Adds one drop to a tracker. Without [coins] its amount is kept there until [priceUnpriced] knows them. */
    internal fun count(items: DianaItemsData, item: String, amount: Int, doubled: Boolean, coins: Long?) {
        if (doubled) {
            items.ARCHFIEND_DOUBLED++
            items.ARCHFIEND_DOUBLED_ITEMS.merge(item, 1, Int::plus)
        } else {
            items.ARCHFIEND_DELETED++
            items.ARCHFIEND_DELETED_ITEMS.merge(item, 1, Int::plus)
        }
        if (coins != null) addCoins(items, item, doubled, coins)
        else (if (doubled) items.ARCHFIEND_DOUBLED_UNPRICED else items.ARCHFIEND_DELETED_UNPRICED).merge(item, amount, Int::plus)
    }

    private fun addCoins(items: DianaItemsData, item: String, doubled: Boolean, coins: Long) {
        if (doubled) {
            items.ARCHFIEND_GAINED += coins
            items.ARCHFIEND_GAINED_ITEMS.merge(item, coins, Long::plus)
        } else {
            items.ARCHFIEND_LOST += coins
            items.ARCHFIEND_LOST_ITEMS.merge(item, coins, Long::plus)
        }
    }

    private fun hasUnpriced(items: DianaItemsData) =
        items.ARCHFIEND_DOUBLED_UNPRICED.isNotEmpty() || items.ARCHFIEND_DELETED_UNPRICED.isNotEmpty()

    /** The loaded trackers and past events. An event can end while one of its drops still waits for a price. */
    private fun trackedItems(): List<DianaItemsData> =
        listOf(DataManager.dianaTrackerMayorData, DataManager.dianaTrackerSessionData, DataManager.dianaTrackerTotalData).map { it.items } +
            DataManager.pastDianaEventsData.events.map { it.items }

    /**
     * Adds the coins of drops from before the prices were loaded. They wait inside their tracker, so they stay with
     * their event, session and profile, go away with a reset, and wait there too while another profile is loaded.
     */
    private fun priceWaitingDrops() {
        val waiting = trackedItems().filter(::hasUnpriced)
        if (waiting.isEmpty()) return
        val changed = TrackerLock.change { waiting.count { priceUnpriced(it, ::coinsOf) } }
        if (changed == 0) return
        DataManager.saveTrackerData()
        DataManager.save(DataManager::pastDianaEventsData)
        ArchfiendTracker.updateLines()
    }

    /** True when [coinsOf] knew the coins of any waiting drop. */
    internal fun priceUnpriced(items: DianaItemsData, coinsOf: (item: String, amount: Int) -> Long?): Boolean {
        fun price(unpriced: MutableMap<String, Int>, doubled: Boolean): Boolean = unpriced.entries.removeIf { (item, amount) ->
            val coins = coinsOf(item, amount) ?: return@removeIf false
            addCoins(items, item, doubled, coins)
            true
        }
        val doubled = price(items.ARCHFIEND_DOUBLED_UNPRICED, true)
        return price(items.ARCHFIEND_DELETED_UNPRICED, false) || doubled
    }

    /** How the tracker shows an item of the helmet's message, a book by its enchant. */
    internal fun displayName(item: String): String = book.find(item)?.groupValues?.get(1) ?: item

    /**
     * The id [ItemPrices] knows an item of the helmet's message by. Diana drops, shards and dyes by their name, books
     * by their enchant, everything else by Hypixel's item list. Shards and dyes are X_SHARD and X_DYE here, [ItemPrices]
     * finds the id the API has for them, like SHARD_X and DYE_X.
     */
    internal fun itemId(item: String): String {
        val enchant = book.find(item)?.groupValues?.get(1)
        val guess = item.replace("'", "").toItemId()
        return when {
            enchant == "Chimera I" || enchant == "Chimera 1" -> "CHIMERA"
            enchant == "Looting VII" || enchant == "Looting 7" -> "LOOTING_7"
            enchant != null -> bookId(enchant) ?: guess
            item == "Enchanted Gold Ingot" -> "ENCHANTED_GOLD"
            item.endsWith(" Shard") || item.endsWith(" Dye") -> guess
            else -> ItemPrices.idByName(item) ?: guess
        }
    }

    /** Whether [itemId] looks the name up in Hypixel's item list. */
    private fun needsItemList(item: String): Boolean =
        item != "Enchanted Gold Ingot" && !item.endsWith(" Shard") && !item.endsWith(" Dye") && !book.matches(item)

    /** "Ultimate Wise V" is ENCHANTMENT_ULTIMATE_WISE_5. Some ultimates leave Ultimate out of their name, like Chimera. */
    private fun bookId(enchant: String): String? {
        val match = enchantLevel.find(enchant) ?: return null
        val name = match.groupValues[1].replace("'", "").toItemId()
        val level = match.groupValues[2].let { it.toIntOrNull() ?: romanToInt(it) }
        val plain = "ENCHANTMENT_${name}_$level"
        val ultimate = "ENCHANTMENT_ULTIMATE_${name}_$level"
        return if (!ItemPrices.bazaarHas(plain) && ItemPrices.bazaarHas(ultimate)) ultimate else plain
    }

    private fun romanToInt(roman: String): Int {
        var total = 0
        roman.forEachIndexed { i, c ->
            val value = romanValues.getValue(c)
            val next = roman.getOrNull(i + 1)?.let { romanValues.getValue(it) } ?: 0
            total += if (value < next) -value else value
        }
        return total
    }
}
