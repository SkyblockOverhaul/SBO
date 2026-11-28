package net.sbo.mod.diana.guide.menus

import kotlinx.serialization.Serializable
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.ItemStack
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.diana.guide.GuideData
import net.sbo.mod.diana.guide.ProfileSaved
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.events.TickScheduler.sleep
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.guis.GuiOpenEvent
import net.sbo.mod.utils.game.ItemLookup

/**
 * What the stats menus showed about Magic Find on one profile.
 *
 * @property sources source name to Magic Find. Null until a Magic Find page was opened
 * @property complete true when [sources] came from the Flat Bonuses page with every source and not only the biggest ones
 */
@Serializable
internal data class MagicFindState(
    val total: Double? = null,
    val sources: Map<String, Double>? = null,
    val complete: Boolean = false,
    val readAt: Long? = null
)

/**
 * Reads the Magic Find of the player from the Hypixel stats menus while they are open.
 *
 * "Stats & Equipment" (/stats) has the total in Miscellaneous Stats. "Stats ➜ Magic Find" has the total and the biggest
 * flat sources. "Magic Find ➜ Flat Bonuses" has every source: one item per source with a "Value: +X★" line and
 * categories that list their sources as "+X★ Name" lines.
 *
 * The read is saved per profile in .sbo/magic-find.json. The guide sources that only count some of the time like a
 * Century Cake are left out of the file and its total, they may be gone after a restart.
 */
internal object StatsMenuReader {
    private const val MENU_ITEMS_DELAY_MS = 500L
    private val TOTAL = Regex("Magic Find ([0-9][0-9.,]*)$")
    private val ADDS_UP = Regex("^Adds up to: \\+([0-9][0-9.,]*)")
    private val VALUE = Regex("^Value: \\+([0-9][0-9.,]*)")
    private val SOURCE = Regex("^\\+([0-9][0-9.,]*)\\S*\\s+(.+)$")

    private val saved = ProfileSaved("magic-find.json", MagicFindState.serializer(), "Magic Find")

    private val state: MagicFindState get() = saved.get() ?: MagicFindState()

    val total: Double? get() = state.total

    /** Source name to Magic Find. Null until a Magic Find page was opened. */
    val sources: Map<String, Double>? get() = state.sources

    /** True when [sources] came from the Flat Bonuses page with every source and not only the biggest ones. */
    val complete: Boolean get() = state.complete

    val readAt: Long? get() = state.readAt

    /** The items arrive a moment after the menu opens. */
    @SboEvent
    fun onMenuOpen(event: GuiOpenEvent) {
        val screen = event.screen as? AbstractContainerScreen<*> ?: return
        val title = screen.title.string.removeFormatting()
        val page = when {
            title.startsWith("Stats & Equipment") -> Page.EQUIPMENT
            title.contains("Flat Bonuses") -> Page.FLAT_BONUSES
            title.startsWith("Stats") && title.endsWith("Magic Find") -> Page.MAGIC_FIND
            else -> return
        }
        sleep(MENU_ITEMS_DELAY_MS) { read(screen, page) }
    }

    private enum class Page { EQUIPMENT, MAGIC_FIND, FLAT_BONUSES }

    private fun read(screen: AbstractContainerScreen<*>, page: Page) {
        val own = mc.player?.inventory
        val items = screen.menu.slots.filter { it.container !== own && !it.item.isEmpty }.map { it.item }
        if (items.isEmpty()) return
        val before = state
        val next = when (page) {
            Page.EQUIPMENT -> items.flatMap(::lore).firstNotNullOfOrNull { TOTAL.find(it)?.groupValues?.get(1) }
                ?.let { before.copy(total = number(it)) } ?: before
            Page.MAGIC_FIND -> readMagicFind(before, items)
            Page.FLAT_BONUSES -> readFlatBonuses(before, items)
        }.copy(readAt = System.currentTimeMillis())
        save(next)
    }

    /** The sources that only count some of the time are left out of the file and its total. */
    private fun save(next: MagicFindState) {
        val sometimes = next.sources.orEmpty().filterKeys(::sometimes)
        val lasting = next.copy(
            sources = next.sources?.filterKeys { it !in sometimes },
            total = next.total?.let { it - sometimes.values.sum() }
        )
        saved.set(next, lasting)
    }

    /** Whether a /stats source name is a guide source that only counts some of the time. */
    private fun sometimes(name: String): Boolean = GuideData.guide.magicFind.sources.any { source ->
        source.sometimes && source.stats?.split("|")?.any { part ->
            if (source.exact) name.equals(part, ignoreCase = true) else name.contains(part, ignoreCase = true)
        } == true
    }

    /** The Flat Bonuses item lists only the biggest sources, the rest is hidden behind "And 7 more...". */
    private fun readMagicFind(before: MagicFindState, items: List<ItemStack>): MagicFindState {
        val lore = items.flatMap(::lore)
        val total = lore.firstNotNullOfOrNull { ADDS_UP.find(it)?.groupValues?.get(1) }?.let(::number) ?: before.total
        if (before.complete) return before.copy(total = total)
        return before.copy(total = total, sources = lore.mapNotNull(::source).toMap())
    }

    /**
     * One item per source when Group By Category is off. The category is the last line above the value like
     * "Attribute" or "Community Shop". It is kept in the key as "Name · Category" because two sources can both be
     * called "Magic Find".
     */
    private fun readFlatBonuses(before: MagicFindState, items: List<ItemStack>): MagicFindState {
        val found = HashMap<String, Double>()
        items.forEach { stack ->
            val lore = lore(stack)
            val valueAt = lore.indexOfFirst { VALUE.containsMatchIn(it) }.takeIf { it >= 0 } ?: return@forEach
            val value = VALUE.find(lore[valueAt])?.groupValues?.get(1) ?: return@forEach
            val parts = lore.mapNotNull(::source)
            if (parts.isNotEmpty()) {
                found += parts
                return@forEach
            }
            val category = lore.take(valueAt).lastOrNull { it.isNotEmpty() }
            val name = name(stack.hoverName.string)
            found[if (category != null && category != name) "$name · $category" else name] = number(value)
        }
        if (found.isEmpty()) return before
        return before.copy(sources = found, complete = true, total = found.values.sum())
    }

    private fun source(line: String): Pair<String, Double>? =
        SOURCE.find(line)?.let { name(it.groupValues[2]) to number(it.groupValues[1]) }

    private fun lore(stack: ItemStack): List<String> = ItemLookup(stack).cleanLoreList.map { it.trim() }

    /** Without the symbols in front like "★ " or "⚚ " and without color codes. */
    private fun name(text: String): String = text.removeFormatting().trim().dropWhile { !it.isLetterOrDigit() }.trim()

    private fun number(text: String): Double = text.replace(",", "").toDoubleOrNull() ?: 0.0
}
