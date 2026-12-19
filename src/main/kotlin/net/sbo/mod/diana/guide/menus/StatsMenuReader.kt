package net.sbo.mod.diana.guide.menus

import kotlinx.serialization.Serializable
import kotlinx.serialization.serializer
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.ItemStack
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.achievements.AchievementManager
import net.sbo.mod.diana.guide.GuideData
import net.sbo.mod.diana.guide.MfSource
import net.sbo.mod.diana.guide.ProfileSaved
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.events.TickScheduler.sleep
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.guis.GuiOpenEvent
import net.sbo.mod.utils.game.ItemLookup
import net.sbo.mod.utils.time.TimeUtil

/**
 * What the stats menus showed about one stat on one profile.
 *
 * @property sources source name to value. Null until a page of the stat was opened
 * @property complete true when [sources] came from the Flat Bonuses page with every source and not only the biggest ones
 */
@Serializable
internal data class StatState(
    val total: Double? = null,
    val sources: Map<String, Double>? = null,
    val complete: Boolean = false,
    val readAt: Long? = null
)

/**
 * What the stats menus showed about one stat like "Magic Find" or "Tracking". It is saved per profile in .sbo. The guide
 * sources that only count some of the time like a Century Cake or a mayor perk are left out of the file and its total,
 * they may be gone after a restart.
 *
 * @param stat the stat name as the menus write it
 * @param guideSources the guide sources of the stat. The ones with [MfSource.sometimes] are not saved
 */
internal class StatRead(val stat: String, fileName: String, private val guideSources: () -> List<MfSource>) {
    private val saved = ProfileSaved(fileName, serializer<StatState>(), stat)

    private val state: StatState get() = saved.get() ?: StatState()

    val total: Double? get() = state.total

    /** Source name to value. Null until a page of the stat was opened. */
    val sources: Map<String, Double>? get() = state.sources

    /** True when [sources] came from the Flat Bonuses page with every source and not only the biggest ones. */
    val complete: Boolean get() = state.complete

    val readAt: Long? get() = state.readAt

    /**
     * Applies [change] and saves it. Only a [full] read of the Flat Bonuses page with every source sets [readAt], a
     * total or the biggest sources alone do not count as read.
     */
    internal fun update(full: Boolean = false, change: (StatState) -> StatState) {
        val before = state
        val next = change(before).copy(readAt = if (full) TimeUtil.currentTimeMillis() else before.readAt)
        val sometimes = next.sources.orEmpty().filterKeys(::sometimes)
        val lasting = next.copy(
            sources = next.sources?.filterKeys { it !in sometimes },
            total = next.total?.let { it - sometimes.values.sum() }
        )
        saved.set(next, lasting)
    }

    /** Whether a /stats source name is a guide source that only counts some of the time. */
    private fun sometimes(name: String): Boolean = guideSources().any { source ->
        source.sometimes && source.stats?.split("|")?.any { part ->
            if (source.exact) name.equals(part, ignoreCase = true) else name.contains(part, ignoreCase = true)
        } == true
    }
}

/**
 * Reads Magic Find and Tracking from the Hypixel stats menus while they are open.
 *
 * "Stats & Equipment" (/stats) has the totals in Miscellaneous Stats. "Stats ➜ Magic Find" has the total and the biggest
 * flat sources. "Magic Find ➜ Flat Bonuses" has every source: one item per source with a "Value: +X★" line and
 * categories that list their sources as "+X★ Name" lines. Tracking has the same pages with its own name.
 */
internal object StatsMenuReader {
    private const val MENU_ITEMS_DELAY_MS = 500L
    private const val EQUIPMENT = "Stats & Equipment"
    private const val FLAT_BONUSES = "Flat Bonuses"
    private val VALUE = Regex("^Value: \\+([0-9][0-9.,]*)")
    private val ADDS_UP = Regex("^Adds up to: \\+([0-9][0-9.,]*)")
    private val SOURCE = Regex("""^\+([0-9][0-9.,]*)\S*\s+(.+)$""")

    val magicFind = StatRead("Magic Find", "magic-find.json") { GuideData.guide.magicFind.sources }
    val tracking = StatRead("Tracking", "tracking.json") { GuideData.guide.tracking.sources }

    private val stats = listOf(magicFind, tracking)

    /** The items arrive a moment after the menu opens. */
    @SboEvent
    fun onMenuOpen(event: GuiOpenEvent) {
        val screen = event.screen as? AbstractContainerScreen<*> ?: return
        val title = screen.title.string.removeFormatting()
        when {
            title.startsWith(EQUIPMENT) -> sleep(MENU_ITEMS_DELAY_MS) { read(screen) { items -> stats.forEach { readTotal(it, items) } } }
            else -> {
                val stat = stats.firstOrNull { title.contains(it.stat) } ?: return
                val flat = title.startsWith(stat.stat) && title.contains(FLAT_BONUSES)
                val overview = title.startsWith("Stats") && title.endsWith(stat.stat)
                if (!flat && !overview) return
                sleep(MENU_ITEMS_DELAY_MS) { read(screen) { items -> if (flat) readFlatBonuses(stat, items) else readOverview(stat, items) } }
            }
        }
    }

    private fun read(screen: AbstractContainerScreen<*>, use: (List<ItemStack>) -> Unit) {
        val own = mc.player?.inventory
        val items = screen.menu.slots.filter { it.container !== own && !it.item.isEmpty }.map { it.item }
        if (items.isNotEmpty()) use(items)
    }

    /** "Magic Find 101.5" in the lore of Miscellaneous Stats. */
    @Suppress("RegexInFunction") // The pattern holds the stat name, so it cannot be compiled once.
    private fun readTotal(stat: StatRead, items: List<ItemStack>) {
        val total = Regex("${Regex.escape(stat.stat)} ([0-9][0-9.,]*)$")
        val value = items.flatMap(::lore).firstNotNullOfOrNull { total.find(it)?.groupValues?.get(1) } ?: return
        stat.update { it.copy(total = number(value)) }
    }

    /** The Flat Bonuses item lists only the biggest sources, the rest is hidden behind "And 7 more...". */
    private fun readOverview(stat: StatRead, items: List<ItemStack>) {
        val lore = items.flatMap(::lore)
        stat.update { before ->
            val total = lore.firstNotNullOfOrNull { ADDS_UP.find(it)?.groupValues?.get(1) }?.let(::number) ?: before.total
            if (before.complete) before.copy(total = total) else before.copy(total = total, sources = lore.mapNotNull(::source).toMap())
        }
    }

    /**
     * One item per source when Group By Category is off. The category is the last line above the value like
     * "Attribute" or "Community Shop". It is kept in the key as "Name · Category" because two sources can both be
     * called "Magic Find".
     */
    private fun readFlatBonuses(stat: StatRead, items: List<ItemStack>) {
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
        if (found.isEmpty()) return
        checkDivineGift(stat === magicFind, found, AchievementManager::unlockAchievement)
        stat.update(full = true) { it.copy(sources = found, complete = true, total = found.values.sum()) }
    }

    private fun source(line: String): Pair<String, Double>? =
        SOURCE.find(line)?.let { name(it.groupValues[2]) to number(it.groupValues[1]) }

    private fun lore(stack: ItemStack): List<String> = ItemLookup(stack).cleanLoreList.map { it.trim() }

    /** Without the symbols in front like "★ " or "⚚ " and without color codes. */
    private fun name(text: String): String = text.removeFormatting().trim().dropWhile { !it.isLetterOrDigit() }.trim()

    private fun number(text: String): Double = text.replace(",", "").toDoubleOrNull() ?: 0.0
}

internal fun checkDivineGift(magicFind: Boolean, sources: Map<String, Double>, unlock: (Int) -> Unit) {
    if (magicFind && sources.any { (name, value) ->
            name.substringBefore(" · ").equals("Divine Gift", ignoreCase = true) && value == 5.0
        }) { // If we have 5 mf from divine gift
        unlock(AchievementManager.DIVINE_GIFT_V) // Give the divine gift achievement
    }
}
