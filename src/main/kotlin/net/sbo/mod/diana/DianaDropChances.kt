@file:CommonCode

package net.sbo.mod.diana

import net.sbo.mod.utils.events.annotations.CommonCode
import java.util.Locale
import kotlin.math.roundToInt

internal object DianaDropChances {
    /** Drop chances in percent without Magic Find, by griffin rarity and drop. */
    private val BASE_CHANCES_PERCENT = mapOf(
        "epic" to mapOf("stick" to 0.3, "relic" to 0.05),
        "legendary" to mapOf("chim" to 2.0, "stick" to 0.35, "relic" to 0.1, "food" to 0.5, "looting" to 0.5),
        "mythic" to mapOf("chim" to 2.5, "stick" to 0.4, "relic" to 0.15, "food" to 1.0, "looting" to 0.5, "wool" to 0.75, "core" to 0.75, "stinger" to 1.5)
    )

    /**
     * The drop chances (0..1) of a griffin of [rarity] with [mf] Magic Find, by drop ("chim", "stick"...).
     *
     * @param lootshare the chances when looting a mob someone else killed, a fifth of the normal ones
     */
    fun getChance(mf: Int, rarity: String, lootshare: Boolean = false): Map<String, Double> {
        val multiplier = 1.0 + mf / 100.0
        val factor = if (lootshare) multiplier / 5.0 else multiplier
        return BASE_CHANCES_PERCENT[rarity.lowercase().trim()].orEmpty().mapValues { (_, chance) -> chance / 100.0 * factor }
    }

    fun formatChances(chance: Double, label: String): String {
        if (chance <= 0.0) return "§eChance: §b0.00% $label"

        val percent = String.format(Locale.ROOT, "%.2f", chance * 100)
        val fraction = " §7(§b1/${(1 / chance).roundToInt()}§7)"
        return "§eChance: §b$percent%$fraction $label"
    }

    fun formatMagicFind(mf: Int): String = "§7[MF:$mf]"
}
