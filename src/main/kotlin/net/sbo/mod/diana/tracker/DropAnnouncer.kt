package net.sbo.mod.diana.tracker

import net.sbo.mod.diana.achievements.AchievementManager.trackMagicFind
import net.sbo.mod.diana.achievements.AchievementManager.unlockAchievement
import net.sbo.mod.settings.categories.Drops
import net.sbo.mod.diana.DianaState.gotLootShareRecently
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.SoundHandler.playCustomSound
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.DataManager.dianaTrackerMayorData
import net.sbo.mod.utils.data.configs.diana.DianaStatsData
import net.sbo.mod.utils.data.configs.sound.SoundSettingsData
import net.sbo.mod.utils.clips.Clips
import net.sbo.mod.settings.categories.Drops.MedalDrop
import kotlin.reflect.KProperty1
import net.sbo.mod.diana.DropMessages
import net.sbo.mod.utils.TextUtil
import net.sbo.mod.utils.game.ItemPrices

/** Announces a drop in chat, as title and to the party, and tracks it. */
internal object DropAnnouncer {
    private val lootShareBlocklist = setOf("MYTH_THE_FISH", "BRAIDED_GRIFFIN_FEATHER")

    private val dropColors = mapOf(
        "MANTI_CORE" to "§c", "SHIMMERING_WOOL" to "§c", "MYTHOLOGICAL_DYE" to "§c", "MYTH_THE_FISH" to "§c",
        "CHIMERA" to "§d", "FATEFUL_STINGER" to "§d", "LOOTING_7" to "§d",
        "BRAIN_FOOD" to "§5", "MINOS_RELIC" to "§5", "BRAIDED_GRIFFIN_FEATHER" to "§5",
        "DAEDALUS_STICK" to "§6", "MYTHOS_FRAGMENT" to "§6",
        "CROWN_OF_GREED" to "§6", // TODO: Add Seperate LS tracker for LS Crown and clarify if LS or not in the message + party announce
        "HILT_OF_REVELATIONS" to "§9",
    )

    private val highestMagicFind = mapOf(
        "DAEDALUS_STICK" to DianaStatsData::highestStickMagicFind,
        "CHIMERA" to DianaStatsData::highestChimMagicFind,
        "MANTI_CORE" to DianaStatsData::highestCoreMagicFind,
        "SHIMMERING_WOOL" to DianaStatsData::highestWoolMagicFind,
        "FATEFUL_STINGER" to DianaStatsData::highestStingerMagicFind,
        "BRAIN_FOOD" to DianaStatsData::highestFoodMagicFind,
        "LOOTING_7" to DianaStatsData::highestLootingMagicFind,
        "MINOS_RELIC" to DianaStatsData::highestRelicMagicFind,
    )

    /** False if the drop is deselected in [Drops.announcedDrops]. Drops without an entry are always announced. */
    private fun isAnnounced(itemId: String) =
        Drops.AnnounceDrop.entries.firstOrNull { it.name == itemId }?.let { it in Drops.announcedDrops } != false

    /** " x2" for a drop the Archfiend Helmet doubled. */
    private fun amountText(dropped: Int) = if (dropped > 1) " x$dropped" else ""

    private fun mfText(magicFind: Int) = if (magicFind > 0) " (+$magicFind ✯ Magic Find)" else ""

    fun playSound(sound: KProperty1<SoundSettingsData, String>, volume: KProperty1<SoundSettingsData, Float>) =
        playCustomSound(sound.get(DataManager.soundSettingsData), volume = volume.get(DataManager.soundSettingsData))

    fun onRareDrop(item: String, showMessageOrTitle: Boolean, trackLootshare: Boolean, magicFind: Int, amount: Int = 1, actuallyRare: Boolean = true, enforceCooldown: Boolean = true) {
        val itemId = item.toItemId()
        val ls = gotLootShareRecently() && itemId !in lootShareBlocklist
        val trackedId = if (trackLootshare && ls) itemId + "_LS" else itemId

        if (Tracker.isItemOnCooldown(trackedId) && enforceCooldown) return

        val mfPrefix = mfText(magicFind)
        val isCoG = itemId == "CROWN_OF_GREED"

        if (isCoG || itemId == "HILT_OF_REVELATIONS") {
            playSound(SoundSettingsData::miscDropSound, SoundSettingsData::miscDropVolume)

            if (isCoG) {
                Clips.onDrop(MedalDrop.CROWN_OF_GREED)
                // CoG is no longer a treasure and instead dropped by Minos King; worth announcing
                announceLootToParty("Crown of Greed", "Crown of Greed${amountText(amount)}$mfPrefix", amount = dianaTrackerMayorData.items.CROWN_OF_GREED + amount, dropped = amount) // we didn't call trackItem yet, so add it
            } else {
                Clips.onDrop(MedalDrop.HILT_OF_REVELATIONS)
            }
        }

        val color = dropColors[itemId]
        val hidePrice = ItemPrices.getItemPrice(itemId, amount) == 0L
        val price = "§6${ItemPrices.getItemPriceFormatted(itemId, amount)} coins"

        val lsText = if (ls) " (LS)" else ""

        // -1: not counted in the message, or no separate lootshare count
        val rawLsCount = if (color != null) Counters.mayorCount("${itemId}_LS") ?: -1 else -1
        val realLsCount = if (rawLsCount != -1) rawLsCount + if (ls) amount else 0 else -1 // we didn't call trackItem yet, avoids being #0

        val rawCount = if (color != null) Counters.mayorCount(itemId) ?: -1 else -1
        val realCount = if (rawCount != -1) rawCount + if (!ls || rawLsCount == -1) amount else 0 else -1 // we didn't call trackItem yet, avoids being #0

        val count = when {
            realCount == -1 -> ""
            realLsCount != -1 && ls -> " Total #${realCount + realLsCount} LS #$realLsCount"
            realLsCount != -1 -> " #${realCount + realLsCount}"
            else -> " #$realCount"
        }
        val totalCount = if (realLsCount != -1) realCount + realLsCount else realCount
        val announced = isAnnounced(itemId)

        if (Drops.lootAnnouncerChat && showMessageOrTitle && announced) {
            val customKey = RareDrops.rareDrops.firstOrNull { it.itemId == itemId }?.customKey
            val customMsg = customKey?.let { DropMessages.checkCustomDropMessage(it, magicFind, ls, totalCount) } ?: false to ""

            if (customMsg.first) {
                Chat.chat(customMsg.second)
            } else {
                Chat.chat("§6[SBO] §lRARE DROP! §r${color ?: "§f"}$item${amountText(amount)}§b$mfPrefix§d$lsText§e$count${if (hidePrice) "" else "§6 (+$price)"}")
            }
        }

        if (Drops.lootAnnouncerScreen && showMessageOrTitle && announced && actuallyRare && (!isCoG || Drops.announceCrownOfGreed)) {
            Chat.showTitle("${color ?: "§f"}§l$item${amountText(amount)}$lsText!", if (hidePrice) null else price, 0, 25, 35)
        }

        if (ls) {
            if (announced) Chat.chat("§6[SBO] §cLootshared a $item!")
            when (itemId) {
                "DAEDALUS_STICK" -> unlockAchievement(15)
                "CHIMERA" -> unlockAchievement(13)
            }
        } else {
            highestMagicFind[itemId]?.let { if (magicFind > it.value) it.value = magicFind }
            trackMagicFind(magicFind)
        }

        Tracker.trackItem(trackedId, amount, enforceCooldown)
    }

    /** Tells only the player about a drop the Archfiend Helmet deleted. */
    fun onDeletedDrop(item: String, magicFind: Int) {
        val itemId = item.toItemId()
        if (!Drops.lootAnnouncerChat || !isAnnounced(itemId)) return
        val price = ItemPrices.getItemPrice(itemId)
        val priceText = if (price == 0L) "" else "§c (-${ItemPrices.getItemPriceFormatted(itemId)} coins)"
        Chat.chat("§6[SBO] §c§lDELETED! §r${dropColors[itemId] ?: "§f"}$item§b${mfText(magicFind)}$priceText")
    }

    /** The party message for a drop, the custom drop message instead if there is one. */
    fun announceDrop(name: String, customMsg: Pair<Boolean, String>, magicFind: Int, amount: Int, lsAmount: Int = -1, dropped: Int = 1) {
        if (customMsg.first) {
            announceLootToParty(name, customMsg.second, true)
        } else {
            announceLootToParty(name, name + amountText(dropped) + mfText(magicFind), amount = amount, lsAmount = lsAmount, dropped = dropped)
        }
    }

    fun announceLootToParty(item: String, customMsg: String? = null, replaceDropMessage: Boolean = false, amount: Int = -1, lsAmount: Int = -1, dropped: Int = 1) {
        if (!Drops.lootAnnouncerParty) return
        if (!isAnnounced(item.replace("_LS", "").toItemId())) return
        var msg = customMsg?.removeFormatting() ?: TextUtil.toTitleCase(item.replace("_LS", "").replace("_", " "))

        if (!replaceDropMessage) {
            val itemId = item.toItemId()
            val price = ItemPrices.getItemPriceFormatted(itemId, dropped)
            val priceStr = if (price != "0") " (+$price coins)" else ""
            val ls = gotLootShareRecently() && itemId !in lootShareBlocklist

            if (ls) msg += " (LS)"
            if (amount != -1) {
                msg += if (ls && lsAmount != -1) " Total #$amount LS #$lsAmount" else " #$amount"
            }
            msg = "[SBO] RARE DROP! $msg$priceStr"
        }

        Chat.pc(msg)
    }
}
