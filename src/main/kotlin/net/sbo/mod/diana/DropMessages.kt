package net.sbo.mod.diana

import java.util.Locale
import net.sbo.mod.diana.DianaRates.calcPercentOne
import net.sbo.mod.diana.tracker.RareDrops
import net.sbo.mod.settings.categories.Drops
import net.sbo.mod.utils.TextUtil.joinLines
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.configs.diana.DianaStatsData
import net.sbo.mod.utils.data.configs.diana.DianaTracker
import net.sbo.mod.utils.game.ItemPrices.getItemPriceFormatted

/** The players' own drop and rare mob spawn messages with their placeholders filled in. */
object DropMessages {
    fun checkCustomDropMessage(dropName: String, magicFind: Int, isLootshare: Boolean): Pair<Boolean, String> {
        val drop = RareDrops.rareDrops.firstOrNull { it.customKey.equals(dropName, ignoreCase = true) } ?: return false to ""
        return checkCustomDropMessage(drop, magicFind, isLootshare)
    }

    internal fun checkCustomDropMessage(drop: RareDrops.RareDrop, magicFind: Int, isLootshare: Boolean): Pair<Boolean, String> {
        val message = when (drop.customKey) {
            "chimera" -> Drops.customChimeraMessage
            "core" -> Drops.customManticoreMessage
            "stinger" -> Drops.customFatefulStingerMessage
            "brain food" -> Drops.customBrainFoodMessage
            "looting" -> Drops.customLootingMessage
            "wool" -> Drops.customShimmeringWoolMessage
            else -> return false to ""
        }
        val template = joinLines(message)
        if (template.isEmpty()) return false to ""

        return true to formatDropMessage(
            drop, template, magicFind, isLootshare, getItemPriceFormatted(drop.itemId),
            DataManager.dianaTrackerMayorData, DataManager.dianaStatsData
        )
    }

    internal fun formatDropMessage(
        drop: RareDrops.RareDrop,
        template: String,
        magicFind: Int,
        isLootshare: Boolean,
        price: String,
        tracker: DianaTracker,
        stats: DianaStatsData
    ): String {
        val items = tracker.items
        val mobs = tracker.mobs
        val info = when (drop.itemId) {
            "CHIMERA" -> DropInfo(items.CHIMERA, items.CHIMERA_LS, mobs.MINOS_INQUISITOR)
            "MANTI_CORE" -> DropInfo(items.MANTI_CORE, items.MANTI_CORE_LS, mobs.MANTICORE)
            "FATEFUL_STINGER" -> DropInfo(items.FATEFUL_STINGER, items.FATEFUL_STINGER_LS, mobs.MANTICORE)
            "BRAIN_FOOD" -> DropInfo(items.BRAIN_FOOD, items.BRAIN_FOOD_LS, mobs.SPHINX)
            "LOOTING_7" -> DropInfo(items.LOOTING_7, items.LOOTING_7_LS, mobs.SPHINX)
            "SHIMMERING_WOOL" -> DropInfo(items.SHIMMERING_WOOL, items.SHIMMERING_WOOL_LS, mobs.KING_MINOS)
            else -> error("Unknown rare drop: ${drop.itemId}")
        }
        val since = if (isLootshare) drop.lsSince.get(stats) else drop.since.get(stats)

        return template
            .replace("{amount}", info.totalAmount.toString())
            .replace("{percentage}", "%.2f".format(Locale.ROOT, info.percentage) + "%")
            .replace("{mf}", if (magicFind > 0) "$magicFind" else "")
            .replace("{lstext}", if (isLootshare) " (LS)" else "")
            .replace("{price}", price)
            .replace('&', '§')
            .replace("{since}", since.toString())
            .replace("+ ✯ Magic Find ", "") // prevent nonsense magic find when hypixel doesn't put it into the message (mob killed by someone else)
    }

    private class DropInfo(dropCount: Int, lootshareCount: Int, mobCount: Int) {
        val totalAmount = dropCount + lootshareCount
        val percentage = if (mobCount > 0) dropCount.toDouble() / mobCount * 100 else 0.0
    }

    fun getSpawnMessage(message: String, mob: String): String {
        val mobs = DataManager.dianaTrackerMayorData.mobs
        val dianaStatsData = DataManager.dianaStatsData

        val kingPercent = calcPercentOne(mobs.KING_MINOS, mobs.TOTAL_MOBS)
        val manticorePercent = calcPercentOne(mobs.MANTICORE, mobs.TOTAL_MOBS)
        val inqPercent = calcPercentOne(mobs.MINOS_INQUISITOR, mobs.TOTAL_MOBS)
        val sphinxPercent = calcPercentOne(mobs.SPHINX, mobs.TOTAL_MOBS)

        when (mob.lowercase()) {
            "minos inquisitor", "inq" -> {
                val since = dianaStatsData.mobsSinceInq
                return message.replace("{since}", since.toString()).replace("{chance}", inqPercent)
            }

            "king minos", "king" -> {
                val since = dianaStatsData.mobsSinceKing
                return message.replace("{since}", since.toString()).replace("{chance}", kingPercent)
            }

            "sphinx" -> {
                val since = dianaStatsData.mobsSinceSphinx
                return message.replace("{since}", since.toString()).replace("{chance}", sphinxPercent)
            }

            "manticore", "manti" -> {
                val since = dianaStatsData.mobsSinceManti
                return message.replace("{since}", since.toString()).replace("{chance}", manticorePercent)
            }
            else -> return ""
        }
    }
}
