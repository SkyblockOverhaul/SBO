@file:CommonCode

package net.sbo.mod.diana

import net.sbo.mod.utils.events.annotations.CommonCode
import java.util.EnumMap
import java.util.Locale
import kotlin.math.roundToInt

internal enum class ChanceDrop(val label: String) {
    CHIMERA("Chimera"), DAEDALUS_STICK("Stick"), MINOS_RELIC("Relic"), BRAIN_FOOD("Food"),
    LOOTING_7("Looting 7"), SHIMMERING_WOOL("Wool"), MANTI_CORE("Core"), FATEFUL_STINGER("Stinger")
}

internal enum class GriffinRarity(val id: String, vararg chances: Pair<ChanceDrop, Double>) {
    EPIC("epic", ChanceDrop.DAEDALUS_STICK to 0.3, ChanceDrop.MINOS_RELIC to 0.05),
    LEGENDARY(
        "legendary", ChanceDrop.CHIMERA to 2.0, ChanceDrop.DAEDALUS_STICK to 0.35, ChanceDrop.MINOS_RELIC to 0.1,
        ChanceDrop.BRAIN_FOOD to 0.5, ChanceDrop.LOOTING_7 to 0.25
    ),
    MYTHIC(
        "mythic", ChanceDrop.CHIMERA to 2.5, ChanceDrop.DAEDALUS_STICK to 0.4, ChanceDrop.MINOS_RELIC to 0.15,
        ChanceDrop.BRAIN_FOOD to 1.0, ChanceDrop.LOOTING_7 to 0.5, ChanceDrop.SHIMMERING_WOOL to 0.75,
        ChanceDrop.MANTI_CORE to 0.75, ChanceDrop.FATEFUL_STINGER to 1.5
    );

    val basePercent: Map<ChanceDrop, Double> = chances.toMap(EnumMap(ChanceDrop::class.java))

    companion object {
        fun parse(input: String): GriffinRarity? {
            val id = input.lowercase().trim()
            return entries.firstOrNull { it.id == id }
        }
    }
}

internal object DianaDropChances {
    const val LOOTSHARE_DIVISOR = 5.0

    /** Enum order is the display order of the command. Lootshare grants a fifth of the normal chance. */
    fun getChance(mf: Int, rarity: GriffinRarity, lootshare: Boolean = false): Map<ChanceDrop, Double> {
        val multiplier = 1.0 + mf / 100.0
        val factor = if (lootshare) multiplier / LOOTSHARE_DIVISOR else multiplier
        return rarity.basePercent.mapValuesTo(EnumMap(ChanceDrop::class.java)) { (_, chance) -> chance / 100.0 * factor }
    }

    fun formatChances(chance: Double, label: String): String {
        if (chance <= 0.0) return "§eChance: §b0.00% $label"

        val percent = String.format(Locale.ROOT, "%.2f", chance * 100)
        val fraction = " §7(§b1/${(1 / chance).roundToInt()}§7)"
        return "§eChance: §b$percent%$fraction $label"
    }

    fun formatMagicFind(mf: Int): String = "§7[MF:$mf]"
}
