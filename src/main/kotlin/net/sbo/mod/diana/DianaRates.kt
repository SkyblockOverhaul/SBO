package net.sbo.mod.diana

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.reflect.full.memberProperties
import net.sbo.mod.utils.SboTimerManager
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.data.configs.diana.DianaItemsData
import net.sbo.mod.utils.data.configs.diana.DianaMobsData
import net.sbo.mod.utils.data.configs.diana.ITEM_COUNT_GETTERS
import net.sbo.mod.utils.data.configs.diana.ITEM_PROPERTIES
import net.sbo.mod.utils.data.configs.diana.DianaTracker as DianaTrackerDataClass

/** Diana numbers: drop and mob percentages, drop chances, burrows and mobs per hour, Magic Find. */
object DianaRates {
    /**
     * The Magic Find in a drop message without formatting, e.g. "(+566 ✯ Magic Find)". Ignores the symbol, the MF
     * rework (Alpha Network, Nov 2026) shows it as a resource pack glyph.
     */
    private val MF_REGEX = Regex("""\(\+([\d,]+)[^)]*Magic Find\)""")

    /**
     * Calculate percentage of one property to another.
     * If [mobName] is provided, it calculates the percentage of [propertyName] from [items] to [mobName] from [mobs].
     * If [mobName] is null, it calculates the percentage of [propertyName] from [mobs] to total mobs.
     */
    fun calcPercentOneReflectively(items: DianaItemsData, mobs: DianaMobsData, propertyName: String, mobName: String? = null): String {
        return if (mobName != null) {
            calcPercentOne(getItemCount(items, propertyName), getMobCount(mobs, mobName))
        } else {
            calcPercentOne(getMobCount(mobs, propertyName), mobs.TOTAL_MOBS)
        }
    }

    private fun getItemCount(items: DianaItemsData, propertyName: String): Int =
        ITEM_COUNT_GETTERS[propertyName]?.invoke(items)
            ?: ITEM_PROPERTIES[propertyName]?.get(items) as? Int
            ?: 0

    private fun getMobCount(mobs: DianaMobsData, propertyName: String): Int =
        MOB_COUNT_GETTERS[propertyName]?.invoke(mobs)
            ?: MOB_PROPERTIES[propertyName]?.call(mobs) as? Int
            ?: 0

    private val MOB_PROPERTIES by lazy { DianaMobsData::class.memberProperties.associateBy { it.name } }

    private val MOB_COUNT_GETTERS: Map<String, (DianaMobsData) -> Int> = mapOf(
        "KING_MINOS" to { it.KING_MINOS }, "MANTICORE" to { it.MANTICORE },
        "MINOS_INQUISITOR" to { it.MINOS_INQUISITOR }, "SPHINX" to { it.SPHINX },
        "MINOS_CHAMPION" to { it.MINOS_CHAMPION }, "MINOTAUR" to { it.MINOTAUR },
        "GAIA_CONSTRUCT" to { it.GAIA_CONSTRUCT }, "HARPY" to { it.HARPY },
        "CRETAN_BULL" to { it.CRETAN_BULL }, "STRANDED_NYMPH" to { it.STRANDED_NYMPH },
        "SIAMESE_LYNXES" to { it.SIAMESE_LYNXES }, "MINOS_HUNTER" to { it.MINOS_HUNTER },
        "TOTAL_MOBS" to { it.TOTAL_MOBS },
        "MINOS_INQUISITOR_LS" to { it.MINOS_INQUISITOR_LS }, "KING_MINOS_LS" to { it.KING_MINOS_LS },
        "MANTICORE_LS" to { it.MANTICORE_LS }, "SPHINX_LS" to { it.SPHINX_LS }
    )

    fun calcPercentOne(itemCount: Int, mobCount: Int): String {
        val result = if (mobCount <= 0) {
            0.0
        } else {
            itemCount.toDouble() / mobCount * 100
        }

        return PERCENT_FORMAT.format(result)
    }

    private val PERCENT_FORMAT = DecimalFormat("0.00", DecimalFormatSymbols.getInstance(Locale.ROOT)).apply {
        roundingMode = RoundingMode.HALF_UP
    }

    /** The Magic Find of a drop message, 0 if it has none (the mob was killed by someone else). Colors don't matter. */
    fun getMagicFind(mf: String): Int {
        val mfMatch = MF_REGEX.find(mf.removeFormatting()) ?: return 0
        return mfMatch.groupValues[1].replace(",", "").toIntOrNull() ?: 0
    }

    internal fun getBurrowsPerHr(tracker: DianaTrackerDataClass, timer: SboTimerManager.SBOTimer): Double {
        val hours = timer.getHourTime()
        if (hours <= 0.0) return 0.0
        val totalBurrows = tracker.items.TOTAL_BURROWS.toDouble()
        val burrowsPerHr = totalBurrows / hours
        return BigDecimal.valueOf(burrowsPerHr).setScale(2, RoundingMode.HALF_UP).toDouble()
    }

    internal fun getMobsPerHr(tracker: DianaTrackerDataClass, timer: SboTimerManager.SBOTimer): Double {
        val hours = timer.getHourTime()
        if (hours <= 0.0) return 0.0
        val totalMobs = tracker.mobs.TOTAL_MOBS.toDouble()
        val mobsPerHr = totalMobs / hours
        return BigDecimal.valueOf(mobsPerHr).setScale(2, RoundingMode.HALF_UP).toDouble()
    }
}
