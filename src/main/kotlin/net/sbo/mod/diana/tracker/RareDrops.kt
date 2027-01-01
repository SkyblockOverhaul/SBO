package net.sbo.mod.diana.tracker

import net.sbo.mod.diana.DianaMobDetect
import net.sbo.mod.diana.RareMob
import net.sbo.mod.diana.achievements.AchievementManager.unlockAchievement
import net.sbo.mod.settings.categories.Drops
import net.sbo.mod.diana.DianaState.gotLootShareRecently
import net.sbo.mod.utils.data.DataManager.dianaStatsData
import net.sbo.mod.utils.data.configs.diana.DianaStatsData
import net.sbo.mod.utils.events.TickScheduler.sleep
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.save
import net.sbo.mod.utils.data.DataManager.dianaTrackerMayorData
import net.sbo.mod.settings.categories.Drops.MedalDrop
import kotlin.reflect.KMutableProperty1
import net.sbo.mod.diana.DianaRates
import net.sbo.mod.diana.burrows.BurrowType

/** The drops from the RARE DROP messages and digging, with their since counters, b2b streaks and clips. */
internal object RareDrops {
    /** The drops of the rare mobs that also count lootshares. */
    class RareDrop(
        val type: MedalDrop,
        val customKey: String,
        val mob: RareMob,
        val since: KMutableProperty1<DianaStatsData, Int>,
        val lsSince: KMutableProperty1<DianaStatsData, Int>,
        val b2b: KMutableProperty1<DianaStatsData, Boolean>,
        val lsB2b: KMutableProperty1<DianaStatsData, Boolean>,
        val match: Regex = Regex.fromLiteral(type.label),
        val sinceText: String = type.label,
        val b2bAch: Int? = null,
        val b2b2bAch: Int? = null,
        val lsB2bAch: Int? = null,
        val lsB2b2bAch: Int? = null,
    ) {
        val name = type.label
        val itemId = type.name
        val droppedBy = when (mob) {
            RareMob.INQ -> "Inquisitors"
            RareMob.MANTICORE -> "Manticores"
            else -> mob.display
        }
    }

    val rareDrops = listOf(
        RareDrop(MedalDrop.SHIMMERING_WOOL, "wool", RareMob.KING,
            DianaStatsData::kingSinceWool, DianaStatsData::kingSinceLsWool, DianaStatsData::b2bWool, DianaStatsData::b2bWoolLs,
            b2bAch = 81, lsB2bAch = 82),
        RareDrop(MedalDrop.MANTI_CORE, "core", RareMob.MANTICORE,
            DianaStatsData::mantiSinceCore, DianaStatsData::mantiSinceLsCore, DianaStatsData::b2bCore, DianaStatsData::b2bCoreLs,
            b2bAch = 94, lsB2bAch = 95),
        RareDrop(MedalDrop.FATEFUL_STINGER, "stinger", RareMob.MANTICORE,
            DianaStatsData::mantiSinceStinger, DianaStatsData::mantiSinceLsStinger, DianaStatsData::b2bStinger, DianaStatsData::b2bStingerLs),
        RareDrop(MedalDrop.CHIMERA, "chimera", RareMob.INQ,
            DianaStatsData::inqsSinceChim, DianaStatsData::inqsSinceLsChim, DianaStatsData::b2bChim, DianaStatsData::b2bChimLs,
            match = Regex("Enchanted Book.*Chimera"), sinceText = "a Chimera", b2bAch = 1, b2b2bAch = 2, lsB2bAch = 66, lsB2b2bAch = 67),
        RareDrop(MedalDrop.BRAIN_FOOD, "brain food", RareMob.SPHINX,
            DianaStatsData::sphinxSinceFood, DianaStatsData::sphinxSinceLsFood, DianaStatsData::b2bFood, DianaStatsData::b2bFoodLs,
            b2bAch = 97, b2b2bAch = 98, lsB2bAch = 99, lsB2b2bAch = 100),
        RareDrop(MedalDrop.LOOTING_7, "looting", RareMob.SPHINX,
            DianaStatsData::sphinxSinceLooting, DianaStatsData::sphinxSinceLsLooting, DianaStatsData::b2bLooting, DianaStatsData::b2bLootingLs,
            match = Regex("""Enchanted Book.*Looting (7|VII)\b"""), sinceText = "a Looting 7"),
    )

    /** Drops that only get tracked, a clip and the misc drop sound. */
    private val miscDrops = listOf(
        MedalDrop.WASHED_UP_SOUVENIR, MedalDrop.DWARF_TURTLE_SHELMET, MedalDrop.CROCHET_TIGER_PLUSHIE,
        MedalDrop.ANTIQUE_REMEDIES, MedalDrop.CRETAN_URN,
    )

    fun showsMessage(type: MedalDrop) = type !in miscDrops && (type != MedalDrop.HILT_OF_REVELATIONS || Drops.hiltDropMessage)

    /** Drops identified by their plain item name. */
    private val otherDrops = listOf(
        MedalDrop.DAEDALUS_STICK, MedalDrop.MINOS_RELIC, MedalDrop.CROWN_OF_GREED, MedalDrop.HILT_OF_REVELATIONS,
    ) + miscDrops

    /**
     * The drop from a "RARE DROP!" message.
     * @param amount how many of it, the [ArchfiendHelmet] doubles drops. 0 when it deleted the drop
     */
    fun onChatDrop(drop: String, amount: Int = 1, receivedAt: Long = System.nanoTime()) {
        val rareDrop = rareDrops.firstOrNull { it.match.containsMatchIn(drop) }
        val type = rareDrop?.type ?: otherDrops.firstOrNull { it.label in drop }
        if (amount == 0) {
            DropAnnouncer.playDropSounds(amount)
            if (type != null && showsMessage(type)) {
                DropAnnouncer.onDeletedDrop(type.label, DianaRates.getMagicFind(drop))
            }
            return
        }

        // Untracked drops can still trigger the helmet sound.
        if (type == null || rareDrop == null && "Enchanted Book" in drop) {
            if (amount == 2) DropAnnouncer.playDropSounds(amount)
            return
        }

        if ("You dug out" !in drop) {
            val source = rareDrop?.mob ?: RareMob.KING.takeIf { type == MedalDrop.CROWN_OF_GREED }
            if (source != null) DianaMobDetect.cocoons.dropped(source, receivedAt)
        }

        val isLootShare = gotLootShareRecently()
        val magicFind = DianaRates.getMagicFind(drop)
        when {
            rareDrop != null -> onMobRareDrop(rareDrop, magicFind, isLootShare, amount)
            type == MedalDrop.DAEDALUS_STICK -> {
                val previousCount = Counters.totalCount(type.name)
                val customMsg = DropAnnouncer.onRareDrop(type, magicFind, amount, isLootShare) ?: return

                if (Drops.sendSinceMessage) Chat.chat("§6[SBO] §eTook §c${dianaStatsData.minotaursSinceStick} §eMinotaurs to get a Daedalus Stick!")
                RareMobs.announceB2b(type.label, dianaStatsData.minotaursSinceStick, previousCount, DianaStatsData::b2bStick, b2bAch = 3, b2b2bAch = 4)
                dianaStatsData.minotaursSinceStick = 0

                DropAnnouncer.announceDrop(type.label, customMsg, magicFind, amount = dianaTrackerMayorData.items.DAEDALUS_STICK, dropped = amount)
            }

            type == MedalDrop.MINOS_RELIC -> {
                val previousCount = Counters.totalCount(type.name)
                val customMsg = DropAnnouncer.onRareDrop(type, magicFind, amount, isLootShare) ?: return

                if (Drops.sendSinceMessage) Chat.chat("§6[SBO] §eTook §c${dianaStatsData.champsSinceRelic} §eChampions to get a Minos Relic!")
                if (dianaStatsData.champsSinceRelic == 1 && previousCount > 0) {
                    Chat.chat("§6[SBO] §cb2b Minos Relic!")
                    unlockAchievement(5) // b2b relic
                }
                if (isLootShare) {
                    Chat.chat("§6[SBO] §cLootshared a Minos Relic!")
                    unlockAchievement(17) // relic ls
                }
                dianaStatsData.champsSinceRelic = 0

                DropAnnouncer.announceDrop(type.label, customMsg, magicFind, amount = dianaTrackerMayorData.items.MINOS_RELIC, dropped = amount)
            }

            else -> DropAnnouncer.onRareDrop(type, magicFind, amount, isLootShare)
        }
        DataManager.save(DataManager::sboData)
        DataManager.save(DataManager::dianaStatsData)
    }

    /** Wool, Manti-core, Fateful Stinger, Chimera, Brain Food and Looting 7: since message and b2b, separately for lootshares. */
    private fun onMobRareDrop(drop: RareDrop, magicFind: Int, isLootShare: Boolean, amount: Int) {
        val previousCount = Counters.totalCount(if (isLootShare) drop.itemId + "_LS" else drop.itemId)
        val customMsg = DropAnnouncer.onRareDrop(drop.type, magicFind, amount, isLootShare) ?: return

        val lsAmount = Counters.mayorCount(drop.itemId + "_LS") ?: 0
        DropAnnouncer.announceDrop(drop.name, customMsg, magicFind, amount = (Counters.mayorCount(drop.itemId) ?: 0) + lsAmount, lsAmount = lsAmount, dropped = amount)

        if (!isLootShare) {
            if (Drops.sendSinceMessage) Chat.chat("§6[SBO] §eTook §c${drop.since.value} §e${drop.droppedBy} to get ${drop.sinceText}!")
            val continuesStreak = RareMobs.announceB2b(drop.name, drop.since.value, previousCount, drop.b2b, drop.b2bAch, drop.b2b2bAch)
            if (drop.type == MedalDrop.CHIMERA && continuesStreak && dianaStatsData.b2bInq) unlockAchievement(75) // b2b chim from b2b inq
            drop.since.value = 0
        } else {
            if (Drops.sendSinceMessage) Chat.chat("§6[SBO] §eTook §c${drop.lsSince.value} §e${drop.droppedBy} to lootshare ${drop.sinceText}!")
            sleep(200) {
                RareMobs.announceB2b("Lootshare ${drop.name}", drop.lsSince.value, previousCount, drop.lsB2b, drop.lsB2bAch, drop.lsB2b2bAch)
                drop.lsSince.value = 0
                dianaStatsData.save()
            }
        }
    }

    fun onBraidedFeather() {
        DropAnnouncer.onRareDrop(MedalDrop.BRAIDED_GRIFFIN_FEATHER, magicFind = 0) ?: return

        DropAnnouncer.announceLootToParty("Braided Griffin Feather", "Braided Griffin Feather", amount = dianaTrackerMayorData.items.BRAIDED_GRIFFIN_FEATHER)
    }

    fun onMythologicalDye(amount: Int) {
        if (amount == 0) {
            DropAnnouncer.onDeletedDrop("Mythological Dye", magicFind = 0)
            return
        }
        DropAnnouncer.onRareDrop(MedalDrop.MYTHOLOGICAL_DYE, magicFind = 0, amount = amount)
    }

    fun onMythTheFish() {
        DropAnnouncer.onRareDrop(MedalDrop.MYTH_THE_FISH, magicFind = 0)
        DropAnnouncer.announceLootToParty("Myth the Fish", "Myth the Fish", amount = dianaTrackerMayorData.items.MYTH_THE_FISH)

        if (Tracker.lastSpawnedMob == RareMob.SPHINX && Tracker.lastBurrow == BurrowType.MOB) unlockAchievement(119)
    }
}
