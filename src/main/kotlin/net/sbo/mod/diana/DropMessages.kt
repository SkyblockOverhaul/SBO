package net.sbo.mod.diana

import java.util.Locale
import net.sbo.mod.diana.DianaRates.calcPercentOne
import net.sbo.mod.diana.tracker.Counters
import net.sbo.mod.diana.tracker.RareDrops
import net.sbo.mod.settings.categories.Drops
import net.sbo.mod.utils.data.configs.diana.DianaMobsData
import net.sbo.mod.utils.data.configs.diana.DianaStatsData
import net.sbo.mod.utils.data.configs.diana.DianaTracker
import net.sbo.mod.utils.TextUtil.joinLines
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.game.ItemPrices.getItemPriceFormatted

/** The players' own drop and rare mob spawn messages with their placeholders filled in. */
object DropMessages {
    /** Names match tracker item IDs. Read settings lazily so edits apply immediately. */
    internal enum class CustomDrop(val lines: () -> Array<String>, val mobCount: (DianaMobsData) -> Int) {
        CHIMERA({ Drops.customChimeraMessage }, DianaMobsData::MINOS_INQUISITOR),
        BRAIN_FOOD({ Drops.customBrainFoodMessage }, DianaMobsData::SPHINX),
        LOOTING_7({ Drops.customLootingMessage }, DianaMobsData::SPHINX),
        SHIMMERING_WOOL({ Drops.customShimmeringWoolMessage }, DianaMobsData::KING_MINOS),
        MANTI_CORE({ Drops.customManticoreMessage }, DianaMobsData::MANTICORE),
        FATEFUL_STINGER({ Drops.customFatefulStingerMessage }, DianaMobsData::MANTICORE),
        DAEDALUS_STICK({ Drops.customDaedalusStickMessage }, DianaMobsData::MINOTAUR),
        MINOS_RELIC({ Drops.customMinosRelicMessage }, DianaMobsData::MINOS_CHAMPION)
    }

    // Local chat runs before tracking, so the caller supplies counts including this drop.
    fun checkCustomDropMessage(
        itemId: String, magicFind: Int, isLootshare: Boolean,
        amountOverride: Int? = null, dropCountOverride: Int? = null
    ): Pair<Boolean, String> {
        val drop = CustomDrop.entries.firstOrNull { it.name == itemId } ?: return false to ""
        val template = joinLines(drop.lines())
        if (template.isEmpty()) return false to ""
        val message = formatDrop(template, drop, magicFind, isLootshare, DataManager.dianaTrackerMayorData,
            DataManager.dianaStatsData, amountOverride, dropCountOverride)
        return true to message
    }

    internal fun formatDrop(
        template: String, drop: CustomDrop, magicFind: Int, isLootshare: Boolean,
        tracker: DianaTracker, stats: DianaStatsData, amountOverride: Int? = null, dropCountOverride: Int? = null
    ): String {
        val itemId = drop.name
        val mobCount = drop.mobCount(tracker.mobs)
        val since = when (drop) {
            CustomDrop.DAEDALUS_STICK -> stats.minotaursSinceStick
            CustomDrop.MINOS_RELIC -> stats.champsSinceRelic
            else -> {
                val tracked = RareDrops.rareDrops.first { it.itemId == itemId }
                (if (isLootshare) tracked.lsSince else tracked.since).get(stats)
            }
        }
        val count = dropCountOverride ?: Counters.items.getValue(itemId).get(tracker.items)
        val total = amountOverride ?: (count + (Counters.items["${itemId}_LS"]?.get(tracker.items) ?: 0))
        val percentage = if (mobCount > 0) count.toDouble() / mobCount * 100 else 0.0
        val message = template
            .replace("{amount}", total.toString())
            .replace("{percentage}", "%.2f".format(Locale.ROOT, percentage) + "%")
            .replace("{mf}", if (magicFind > 0) "$magicFind" else "")
            .replace("{lstext}", if (isLootshare) " (LS)" else "")
            .replace('&', '§')
            .replace("{since}", since.toString())
            .replace("+ ✯ Magic Find ", "")
        return if ("{price}" in message) message.replace("{price}", getItemPriceFormatted(itemId)) else message
    }

    fun getSpawnMessage(message: String, mob: RareMob): String {
        val mobs = DataManager.dianaTrackerMayorData.mobs
        val stats = DataManager.dianaStatsData
        val count = when (mob) {
            RareMob.INQ -> mobs.MINOS_INQUISITOR
            RareMob.KING -> mobs.KING_MINOS
            RareMob.SPHINX -> mobs.SPHINX
            RareMob.MANTICORE -> mobs.MANTICORE
        }
        val since = when (mob) {
            RareMob.INQ -> stats.mobsSinceInq
            RareMob.KING -> stats.mobsSinceKing
            RareMob.SPHINX -> stats.mobsSinceSphinx
            RareMob.MANTICORE -> stats.mobsSinceManti
        }
        return message.replace("{since}", since.toString()).replace("{chance}", calcPercentOne(count, mobs.TOTAL_MOBS))
    }
}
