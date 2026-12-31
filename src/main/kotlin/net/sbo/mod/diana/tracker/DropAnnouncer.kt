package net.sbo.mod.diana.tracker

import net.sbo.mod.diana.achievements.AchievementManager.trackMagicFind
import net.sbo.mod.diana.achievements.AchievementManager.unlockAchievement
import net.sbo.mod.settings.categories.Drops
import net.sbo.mod.diana.DianaState.gotLootShareRecently
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.settings.categories.General
import net.sbo.mod.settings.categories.General.DoubleSoundOrder
import net.sbo.mod.utils.CustomSound
import net.sbo.mod.utils.SoundHandler
import net.sbo.mod.utils.SoundSequence
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.DataManager.dianaTrackerMayorData
import net.sbo.mod.utils.data.configs.diana.DianaStatsData
import net.sbo.mod.utils.data.configs.sound.SoundSetting
import net.sbo.mod.utils.data.configs.sound.SoundSettingsData
import net.sbo.mod.utils.clips.Clips
import net.sbo.mod.settings.categories.Drops.MedalDrop
import net.sbo.mod.diana.DropMessages
import net.sbo.mod.utils.TextUtil
import net.sbo.mod.utils.game.ItemPrices

/** Announces a drop in chat, as title and to the party, and tracks it. */
internal object DropAnnouncer {
    private val lootShareBlocklist = setOf(MedalDrop.MYTH_THE_FISH.name, MedalDrop.BRAIDED_GRIFFIN_FEATHER.name)

    private val dropColors = mapOf(
        "MANTI_CORE" to "§c", "SHIMMERING_WOOL" to "§c", "MYTHOLOGICAL_DYE" to "§c", "MYTH_THE_FISH" to "§c",
        "CHIMERA" to "§d", "FATEFUL_STINGER" to "§d", "LOOTING_7" to "§d",
        "BRAIN_FOOD" to "§5", "MINOS_RELIC" to "§5", "BRAIDED_GRIFFIN_FEATHER" to "§5",
        "DAEDALUS_STICK" to "§6", "MYTHOS_FRAGMENT" to "§6",
        "CROWN_OF_GREED" to "§6", // TODO: Add Seperate LS tracker for LS Crown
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

    fun playDropSounds(amount: Int, sound: SoundSetting? = null) {
        val settings = DataManager.soundSettingsData
        dropSounds(amount, sound?.read(settings), settings, General.archfiendDoubleSoundOrder)?.let(SoundHandler::playSounds)
    }

    /** [amount] is the helmet multiplier, independent of the stack size in the JACKPOT message. */
    internal fun dropSounds(amount: Int, item: CustomSound?, settings: SoundSettingsData, order: DoubleSoundOrder): SoundSequence? {
        fun CustomSound.audible() = name.isNotEmpty() && volume > 0f
        val normal = item?.takeIf { it.audible() }
        if (amount == 0) {
            val deleted = SoundSetting.deleted.read(settings)
            return if (deleted.audible()) SoundSequence(deleted) else null
        }
        val doubled = if (amount == 2) SoundSetting.doubled.read(settings).takeIf { it.audible() } else null
        if (doubled == null) return normal?.let { SoundSequence(it) }
        if (normal == null) return SoundSequence(doubled)
        return when (order) {
            DoubleSoundOrder.BEFORE -> SoundSequence(doubled, normal)
            DoubleSoundOrder.REPLACE -> SoundSequence(doubled, normal, fallbackOnly = true)
            DoubleSoundOrder.AFTER -> SoundSequence(normal, doubled)
        }
    }

    /**
     * Tracks the drop first and then announces it. The messages read the counters, so they only include this drop in that order.
     * @return the custom drop message for the party announce, null when the drop is on cooldown and was not counted
     */
    fun onRareDrop(
        type: MedalDrop,
        magicFind: Int,
        amount: Int = 1,
        isLootShare: Boolean = gotLootShareRecently()
    ): Pair<Boolean, String>? {
        val item = type.label
        val itemId = type.name
        val drop = RareDrops.rareDrops.firstOrNull { it.type == type }
        val ls = isLootShare && itemId !in lootShareBlocklist
        val trackedId = if (drop != null && ls) itemId + "_LS" else itemId

        // A player can lootshare their own inquisitor and receive a second Chimera.
        val enforceCooldown = type != MedalDrop.CHIMERA
        val onCooldown = enforceCooldown && Tracker.isItemOnCooldown(trackedId)
        val isCoG = type == MedalDrop.CROWN_OF_GREED
        val crownOrHilt = isCoG || type == MedalDrop.HILT_OF_REVELATIONS

        // Most clips use the count before tracking. Crown and hilt only clip counted drops.
        if (!crownOrHilt) Clips.onDrop(type)
        if (onCooldown && (crownOrHilt || type == MedalDrop.BRAIDED_GRIFFIN_FEATHER)) {
            if (amount == 2) playDropSounds(amount)
            return null
        }
        if (type != MedalDrop.MYTHOLOGICAL_DYE && type != MedalDrop.MYTH_THE_FISH) {
            playDropSounds(amount, SoundSetting.drops[type] ?: SoundSetting.misc)
        }
        if (onCooldown) return null

        if (!ls) {
            highestMagicFind[itemId]?.let { if (magicFind > it.value) it.value = magicFind }
            trackMagicFind(magicFind)
        }
        Tracker.trackItem(trackedId, amount, enforceCooldown)
        val customMsg = drop?.let { DropMessages.checkCustomDropMessage(it, magicFind, ls) } ?: false to ""

        val mfPrefix = mfText(magicFind)
        if (crownOrHilt) Clips.onDrop(type)
        if (isCoG) {
            announceLootToParty(item, "$item${amountText(amount)}$mfPrefix", amount = dianaTrackerMayorData.items.CROWN_OF_GREED, dropped = amount)
        }

        val color = dropColors[itemId]
        val hidePrice = ItemPrices.getItemPrice(itemId, amount) == 0L
        val price = "§6${ItemPrices.getItemPriceFormatted(itemId, amount)} coins"

        val lsText = if (ls) " (LS)" else ""

        // -1: not counted in the message, or no separate lootshare count
        val realLsCount = if (color != null) Counters.mayorCount("${itemId}_LS") ?: -1 else -1
        val realCount = if (color != null) Counters.mayorCount(itemId) ?: -1 else -1

        val count = when {
            realCount == -1 -> ""
            realLsCount != -1 && ls -> " Total #${realCount + realLsCount} LS #$realLsCount"
            realLsCount != -1 -> " #${realCount + realLsCount}"
            else -> " #$realCount"
        }
        val announced = isAnnounced(itemId)
        val showMessage = announced && RareDrops.showsMessage(type)

        if (Drops.lootAnnouncerChat && showMessage) {
            if (customMsg.first) {
                Chat.chat(customMsg.second)
            } else {
                Chat.chat("§6[SBO] §lRARE DROP! §r${color ?: "§f"}$item${amountText(amount)}§b$mfPrefix§d$lsText§e$count${if (hidePrice) "" else "§6 (+$price)"}")
            }
        }

        if (Drops.lootAnnouncerScreen && showMessage && type != MedalDrop.HILT_OF_REVELATIONS && (!isCoG || Drops.announceCrownOfGreed)) {
            Chat.showTitle("${color ?: "§f"}§l$item${amountText(amount)}$lsText!", if (hidePrice) null else price, 0, 25, 35)
        }

        if (ls) {
            if (announced) Chat.chat("§6[SBO] §cLootshared a $item!")
            when (itemId) {
                "DAEDALUS_STICK" -> unlockAchievement(15)
                "CHIMERA" -> unlockAchievement(13)
            }
        }

        return customMsg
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
