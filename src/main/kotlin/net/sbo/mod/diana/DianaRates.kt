package net.sbo.mod.diana

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.reflect.full.memberProperties
import net.sbo.mod.diana.tracker.Counters
import net.sbo.mod.utils.SboTimerManager
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.data.configs.diana.DianaItemsData
import net.sbo.mod.utils.data.configs.diana.DianaMobsData
import net.sbo.mod.utils.data.configs.diana.kills
import net.sbo.mod.utils.data.configs.diana.lootshareKills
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

    internal fun dropPercent(items: DianaItemsData, mobs: DianaMobsData, itemId: String, mob: DianaMob): String {
        // Expanded lootshare rows also carry the suffixed item ID.
        val kills = if (mob is RareMob && itemId.endsWith("_LS")) mobs.lootshareKills(mob) else mobs.kills(mob)
        return calcPercentOne(getItemCount(items, itemId), kills)
    }

    private fun getItemCount(items: DianaItemsData, propertyName: String): Int =
        Counters.items[propertyName]?.get(items)
            ?: ITEM_PROPERTIES[propertyName]?.get(items) as? Int
            ?: 0

    private fun getMobCount(mobs: DianaMobsData, propertyName: String): Int =
        Counters.mobs[propertyName]?.get(mobs)
            ?: MOB_PROPERTIES[propertyName]?.get(mobs) as? Int
            ?: 0

    private val MOB_PROPERTIES by lazy { DianaMobsData::class.memberProperties.associateBy { it.name } }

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
