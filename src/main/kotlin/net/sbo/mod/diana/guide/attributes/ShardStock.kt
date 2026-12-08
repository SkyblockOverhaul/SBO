package net.sbo.mod.diana.guide.attributes

import kotlinx.serialization.Serializable
import kotlinx.serialization.serializer
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.ItemStack
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.diana.guide.GuideAttribute
import net.sbo.mod.diana.guide.GuideData
import net.sbo.mod.diana.guide.ProfileSaved
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.TickEvent
import net.sbo.mod.utils.game.ItemLookup
import net.sbo.mod.utils.time.TimeUtil

/**
 * What the Hunting Box showed on one profile and what was sent to it since.
 *
 * @property box guide attribute key to the shards the Hunting Box showed as Owned
 * @property pages guide attribute key to the Hunting Box page it was on. 0 for a box with one page
 * @property readAt when the Hunting Box was read last. 0 before the first read
 * @property sent shards sent to the Hunting Box since that read like "You sent a Grove Shard to your Hunting Box."
 */
@Serializable
internal data class HuntingBoxState(
    val box: Map<String, Int> = emptyMap(),
    val pages: Map<String, Int> = emptyMap(),
    val readAt: Long = 0,
    val sent: Map<String, Int> = emptyMap()
)

/**
 * The shards the player has and did not syphon yet. They count toward the attribute so the guide does not ask to buy
 * them again. Each shard is counted in exactly one place:
 *
 * - In the Hunting Box (/huntingbox). Its last read is saved per account and SkyBlock profile so a restart keeps it.
 *   While the box is open it is read every few ticks and once more when it closes. A syphon or a shard taken out as an
 *   item shows in the next read.
 * - Sent to the box after that read ("You sent a Grove Shard to your Hunting Box."). Bazaar buys arrive this way too.
 *   A read of the page the shard is on starts this counter at 0 again because the box now shows it.
 * - As an item in the inventory. That is read live, so a shard item that is syphoned or put back is gone from it.
 *
 * Pages come from the title like "(1/3)" or from the page arrows. A read only replaces what was on the same page. When
 * the page can not be told only the shards on it are updated and nothing is taken away.
 */
internal object ShardStock {
    private const val MENU_TITLE = "Hunting Box"
    private const val READ_EVERY_TICKS = 10
    private const val INVENTORY_CACHE_MS = 500L
    private val TITLE_PAGE = Regex("""\((\d+)/(\d+)\)""")
    private val ARROW_PAGE = Regex("[Pp]age (\\d+)")
    private val OWNED = Regex("^Owned: ([0-9,]+) Shards?")
    private val SENT = Regex("^You sent (an?|[0-9,]+) (.+?) Shards? to your Hunting Box")

    private val huntingBox = ProfileSaved("hunting-box.json", serializer<HuntingBoxState>(), "Hunting Box")

    private var openScreen: AbstractContainerScreen<*>? = null
    private var ticks = 0
    private var inventory: Map<String, Int> = emptyMap()
    private var inventoryAt = 0L

    /** When the Hunting Box was read last. Null before the first read on this profile. */
    val readAt: Long? get() = huntingBox.get()?.readAt?.takeIf { it > 0 }

    /** The shards of [key] the player has and did not syphon yet. */
    fun have(key: String): Int {
        val state = huntingBox.get() ?: HuntingBoxState()
        val items = inventoryShards()[key] ?: 0
        return (state.box[key] ?: 0) + (state.sent[key] ?: 0) + items
    }

    /** Where the shards of [key] are like "2 in Hunting Box, 1 in inventory". Empty when there are none. */
    fun where(key: String): String {
        val state = huntingBox.get() ?: HuntingBoxState()
        val box = (state.box[key] ?: 0) + (state.sent[key] ?: 0)
        val items = inventoryShards()[key] ?: 0
        return listOfNotNull(
            box.takeIf { it > 0 }?.let { "$it in Hunting Box" },
            items.takeIf { it > 0 }?.let { "$it in inventory" }
        ).joinToString(", ")
    }

    fun register() {
        Register.onChatMessage(SENT, noFormatting = true) { _, match ->
            val attr = byName(match.groupValues[2]) ?: return@onChatMessage
            val amount = match.groupValues[1].let { if (it.startsWith("a")) 1 else it.replace(",", "").toIntOrNull() } ?: return@onChatMessage
            val before = huntingBox.get() ?: HuntingBoxState()
            huntingBox.set(before.copy(sent = add(before.sent, attr.key, amount)))
            changed()
        }
    }

    /**
     * [amount] shards of [key] were syphoned like with a mass syphon ("You used Syphon on 12 Shards!"). They come from the
     * Hunting Box, so they are taken from the shards sent since the last read first and then from the box. While the box
     * is open its next read shows it anyway.
     */
    fun syphoned(key: String, amount: Int) {
        if (openScreen != null) return
        val state = huntingBox.get() ?: HuntingBoxState()
        val sent = state.sent[key] ?: 0
        val fromSent = minOf(sent, amount)
        val fromBox = minOf(state.box[key] ?: 0, amount - fromSent)
        if (fromSent == 0 && fromBox == 0) return
        huntingBox.set(state.copy(sent = add(state.sent, key, -fromSent), box = add(state.box, key, -fromBox)))
        changed()
    }

    /**
     * Reads the open Hunting Box every few ticks. The first read waits a moment so the items are there. When it closes it
     * is read one last time.
     */
    @SboEvent
    fun onTick(event: TickEvent) {
        val screen = (mc.gui.screen() as? AbstractContainerScreen<*>)
            ?.takeIf { it.title.string.removeFormatting().contains(MENU_TITLE) }
        if (screen !== openScreen) {
            openScreen?.takeIf { ticks >= READ_EVERY_TICKS }?.let(::read)
            openScreen = screen
            ticks = 0
        }
        if (screen != null && ++ticks % READ_EVERY_TICKS == 0) read(screen)
    }

    /** Reads one page of the Hunting Box and saves it when something changed. */
    private fun read(screen: AbstractContainerScreen<*>) {
        val own = mc.player?.inventory
        val items = screen.menu.slots.filter { it.container !== own && !it.item.isEmpty }.map { it.item }
        if (items.isEmpty()) return
        val attributes = GuideData.guide.attributes.flatMap { it.list }
        val found = HashMap<String, Int>()
        items.forEach { stack ->
            val lore = ItemLookup(stack).cleanLoreList.map { it.trim() }
            val owned = lore.firstNotNullOfOrNull { OWNED.find(it) }?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
                ?: return@forEach
            val name = stack.hoverName.string.removeFormatting().trim()
            val attr = attributes.firstOrNull { it.name.equals(name, ignoreCase = true) }
                ?: attributes.firstOrNull { a -> lore.any { it.startsWith("${a.attribute} ", ignoreCase = true) } }
                ?: return@forEach
            found[attr.key] = (found[attr.key] ?: 0) + owned
        }
        val before = huntingBox.get() ?: HuntingBoxState()
        val page = page(screen, items)
        val covered = when {
            page == null -> found.keys
            page == 0 -> before.box.keys + before.sent.keys + found.keys
            else -> before.pages.filterValues { it == page }.keys + found.keys
        }
        val next = HuntingBoxState(
            box = before.box - covered + found.filterValues { it > 0 },
            pages = before.pages - covered + page?.let { p -> found.keys.associateWith { p } }.orEmpty(),
            readAt = TimeUtil.currentTimeMillis(),
            sent = before.sent - covered
        )
        val same = next.box == before.box && next.pages == before.pages && next.sent == before.sent
        if (same && TimeUtil.currentTimeMillis() - before.readAt < 60_000L) return
        huntingBox.set(next)
        if (!same) changed()
    }

    /**
     * The page of the box. 0 when it has only one page. Null when there are page arrows but the page can not be told.
     */
    private fun page(screen: AbstractContainerScreen<*>, items: List<ItemStack>): Int? {
        TITLE_PAGE.find(screen.title.string.removeFormatting())?.let { return it.groupValues[1].toInt() }
        var arrows = false
        items.forEach { stack ->
            val name = stack.hoverName.string.removeFormatting().trim()
            val next = name.equals("Next Page", ignoreCase = true)
            val previous = name.equals("Previous Page", ignoreCase = true)
            if (!next && !previous) return@forEach
            arrows = true
            val target = ItemLookup(stack).cleanLoreList.firstNotNullOfOrNull { ARROW_PAGE.find(it) }?.groupValues?.get(1)?.toIntOrNull()
                ?: return@forEach
            return if (next) target - 1 else target + 1
        }
        return if (arrows) null else 0
    }

    /**
     * Guide attribute key to the shard items in the inventory. A shard is known by its name like "Sylvan Shard" or by
     * the bazaar id. Read at most every half second.
     */
    private fun inventoryShards(): Map<String, Int> {
        val now = TimeUtil.currentTimeMillis()
        if (now - inventoryAt < INVENTORY_CACHE_MS) return inventory
        inventoryAt = now
        val inv = mc.player?.inventory ?: return emptyMap<String, Int>().also { inventory = it }
        val attributes = GuideData.guide.attributes.flatMap { it.list }
        val counts = HashMap<String, Int>()
        for (i in 0 until inv.containerSize) {
            val stack = inv.getItem(i)
            if (stack.isEmpty) continue
            val name = stack.hoverName.string.removeFormatting().trim()
            if (!name.endsWith(" Shard", ignoreCase = true)) continue
            val shard = name.removeSuffix(" Shard").removeSuffix(" shard")
            val id = ItemLookup(stack).sbId
            val attr = attributes.firstOrNull { it.name.equals(shard, ignoreCase = true) || it.bazaar != null && it.bazaar == id }
                ?: continue
            counts[attr.key] = (counts[attr.key] ?: 0) + stack.count
        }
        if (counts != inventory) {
            inventory = counts
            changed()
        }
        return inventory
    }

    private fun byName(name: String): GuideAttribute? =
        GuideData.guide.attributes.flatMap { it.list }.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    private fun add(map: Map<String, Int>, key: String, amount: Int): Map<String, Int> {
        val count = ((map[key] ?: 0) + amount).coerceAtLeast(0)
        return if (count > 0) map + (key to count) else map - key
    }

    private fun changed() = AttributeShopping.stockChanged()
}
