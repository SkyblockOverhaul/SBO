package net.sbo.mod.diana.guide.menus

import kotlinx.serialization.Serializable
import kotlinx.serialization.serializer
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.guide.ProfileSaved
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.events.TickScheduler.sleep
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.guis.GuiOpenEvent
import net.sbo.mod.utils.game.ItemLookup
import net.sbo.mod.utils.time.TimeUtil

/**
 * One Mythological Creature as the Bestiary shows it.
 *
 * @property magicFind the Magic Find against this mob from its Bestiary tier
 * @property maxMagicFind the Magic Find at the highest tier. Null when the menu does not say the highest tier
 * @property types the mob types like "Mythological" and "Elusive"
 */
@Serializable
internal data class BestiaryMob(
    val tier: Int = 0,
    val magicFind: Double = 0.0,
    val maxMagicFind: Double? = null,
    val types: List<String> = emptyList()
)

@Serializable
internal data class BestiaryState(val mobs: Map<String, BestiaryMob> = emptyMap(), val readAt: Long? = null)

/**
 * Reads the Mythological Creatures page of the Bestiary (/bestiary). Every mob item has its tier in the name like
 * "Sphinx XVIII", its mob types and its bonuses with a "+54 ★ Magic Find" line. A maxed mob says "(MAX!)" and one that
 * is not maxed says "Capped at Tier 20". That gives the Magic Find at the highest tier. The read is saved per profile
 * in .sbo/bestiary.json.
 */
internal object BestiaryReader {
    private const val MENU_ITEMS_DELAY_MS = 500L
    private const val MENU_TITLE = "Mythological Creatur"
    private val TIER = Regex("\\s([IVXLC]+)$")
    private val LEVELED = Regex("^\\[Lv\\d+]")
    private val MAGIC_FIND = Regex("""^\+([0-9][0-9.,]*)\s+\S\s+Magic Find$""")
    private val CAP = Regex("Capped at Tier (\\d+)")
    private const val TYPES = "Mob Types:"
    private const val MAXED = "(MAX!)"
    private val ROMAN = mapOf('I' to 1, 'V' to 5, 'X' to 10, 'L' to 50, 'C' to 100)

    private val saved = ProfileSaved("bestiary.json", serializer<BestiaryState>(), "Bestiary")

    /**
     * Mob name to what the Bestiary showed. Null until the page was read. Leveled variants like "[Lv315] Exalted Sphinx"
     * come from the page of one mob. They have no Bestiary Magic Find of their own and older reads saved them.
     */
    val mobs: Map<String, BestiaryMob>? get() = saved.get()?.mobs?.filterKeys { !LEVELED.containsMatchIn(it) }

    val readAt: Long? get() = saved.get()?.readAt

    /** The items arrive a moment after the menu opens. */
    @SboEvent
    fun onMenuOpen(event: GuiOpenEvent) {
        val screen = event.screen as? AbstractContainerScreen<*> ?: return
        if (!screen.title.string.removeFormatting().contains(MENU_TITLE)) return
        sleep(MENU_ITEMS_DELAY_MS) { read(screen) }
    }

    private fun read(screen: AbstractContainerScreen<*>) {
        val own = mc.player?.inventory
        val found = screen.menu.slots.filter { it.container !== own && !it.item.isEmpty }.mapNotNull { slot ->
            val lore = ItemLookup(slot.item).cleanLoreList.map(String::trim)
            val types = lore.firstOrNull { it.startsWith(TYPES) } ?: return@mapNotNull null
            val name = slot.item.hoverName.string.removeFormatting().trim()
            if (LEVELED.containsMatchIn(name)) return@mapNotNull null
            val tier = TIER.find(name)?.groupValues?.get(1)?.let(::roman) ?: 0
            val magicFind = lore.firstNotNullOfOrNull { MAGIC_FIND.find(it)?.groupValues?.get(1) }
                ?.replace(",", "")?.toDoubleOrNull() ?: 0.0
            val cap = lore.firstNotNullOfOrNull { CAP.find(it)?.groupValues?.get(1)?.toIntOrNull() }
            val max = when {
                lore.any { it.contains(MAXED) } -> magicFind
                cap != null && tier > 0 -> magicFind / tier * cap
                else -> null
            }
            TIER.replace(name, "").trim() to BestiaryMob(tier, magicFind, max, typesOf(types))
        }.toMap()
        if (found.isEmpty()) return
        val before = saved.get() ?: BestiaryState()
        saved.set(before.copy(mobs = before.mobs + found, readAt = TimeUtil.currentTimeMillis()))
    }

    /** "Mob Types: ✿ Mythological, ✦ Humanoid" without the symbols. */
    private fun typesOf(line: String): List<String> = line.removePrefix(TYPES).split(",")
        .map { part -> part.trim().dropWhile { !it.isLetter() }.trim() }
        .filter { it.isNotEmpty() }

    private fun roman(text: String): Int {
        var total = 0
        text.forEachIndexed { i, c ->
            val value = ROMAN.getValue(c)
            val next = text.getOrNull(i + 1)?.let { ROMAN.getValue(it) } ?: 0
            total += if (value < next) -value else value
        }
        return total
    }
}
