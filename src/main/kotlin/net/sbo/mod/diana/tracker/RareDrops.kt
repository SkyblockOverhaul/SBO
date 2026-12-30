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
import net.sbo.mod.utils.data.configs.sound.SoundSettingsData
import net.sbo.mod.utils.clips.Clips
import net.sbo.mod.settings.categories.Drops.MedalDrop
import kotlin.reflect.KMutableProperty1
import kotlin.reflect.KProperty1
import net.sbo.mod.diana.DianaRates

/** The drops from the RARE DROP messages and digging, with their since counters, b2b streaks and clips. */
internal object RareDrops {
    /** The drops of the rare mobs that also count lootshares. */
    class RareDrop(
        val name: String,
        /** Found in the drop message. */
        val match: Regex,
        val customKey: String,
        val sinceText: String,
        val mob: RareMob,
        val since: KMutableProperty1<DianaStatsData, Int>,
        val lsSince: KMutableProperty1<DianaStatsData, Int>,
        val b2b: KMutableProperty1<DianaStatsData, Boolean>,
        val lsB2b: KMutableProperty1<DianaStatsData, Boolean>,
        val sound: KProperty1<SoundSettingsData, String>,
        val volume: KProperty1<SoundSettingsData, Float>,
        val clip: () -> Unit,
        val b2bAch: Int? = null,
        val b2b2bAch: Int? = null,
        val lsB2bAch: Int? = null,
        val lsB2b2bAch: Int? = null,
    ) {
        val itemId = name.toItemId()
        val droppedBy = when (mob) {
            RareMob.INQ -> "Inquisitors"
            RareMob.MANTICORE -> "Manticores"
            else -> mob.display
        }
    }

    val rareDrops = listOf(
        RareDrop("Shimmering Wool", Regex("Shimmering Wool"), "wool", "Shimmering Wool", RareMob.KING,
            DianaStatsData::kingSinceWool, DianaStatsData::kingSinceLsWool, DianaStatsData::b2bWool, DianaStatsData::b2bWoolLs,
            SoundSettingsData::woolSound, SoundSettingsData::woolVolume, { Clips.onDrop(MedalDrop.SHIMMERING_WOOL) }, b2bAch = 81, lsB2bAch = 82),
        RareDrop("Manti-core", Regex("Manti-core"), "core", "Manti-core", RareMob.MANTICORE,
            DianaStatsData::mantiSinceCore, DianaStatsData::mantiSinceLsCore, DianaStatsData::b2bCore, DianaStatsData::b2bCoreLs,
            SoundSettingsData::coreSound, SoundSettingsData::coreVolume, { Clips.onDrop(MedalDrop.MANTI_CORE) }, b2bAch = 94, lsB2bAch = 95),
        RareDrop("Fateful Stinger", Regex("Fateful Stinger"), "stinger", "Fateful Stinger", RareMob.MANTICORE,
            DianaStatsData::mantiSinceStinger, DianaStatsData::mantiSinceLsStinger, DianaStatsData::b2bStinger, DianaStatsData::b2bStingerLs,
            SoundSettingsData::stingerSound, SoundSettingsData::stingerVolume, { Clips.onDrop(MedalDrop.FATEFUL_STINGER) }),
        RareDrop("Chimera", Regex("Enchanted Book.*Chimera"), "chimera", "a Chimera", RareMob.INQ,
            DianaStatsData::inqsSinceChim, DianaStatsData::inqsSinceLsChim, DianaStatsData::b2bChim, DianaStatsData::b2bChimLs,
            SoundSettingsData::chimSound, SoundSettingsData::chimVolume, { Clips.onDrop(MedalDrop.CHIMERA) }, b2bAch = 1, b2b2bAch = 2, lsB2bAch = 66, lsB2b2bAch = 67),
        RareDrop("Brain Food", Regex("Brain Food"), "brain food", "Brain Food", RareMob.SPHINX,
            DianaStatsData::sphinxSinceFood, DianaStatsData::sphinxSinceLsFood, DianaStatsData::b2bFood, DianaStatsData::b2bFoodLs,
            SoundSettingsData::bfSound, SoundSettingsData::bfVolume, { Clips.onDrop(MedalDrop.BRAIN_FOOD) }, b2bAch = 97, b2b2bAch = 98, lsB2bAch = 99, lsB2b2bAch = 100),
        RareDrop("Looting 7", Regex("""Enchanted Book.*Looting (7|VII)\b"""), "looting", "a Looting 7", RareMob.SPHINX,
            DianaStatsData::sphinxSinceLooting, DianaStatsData::sphinxSinceLsLooting, DianaStatsData::b2bLooting, DianaStatsData::b2bLootingLs,
            SoundSettingsData::lootingSound, SoundSettingsData::lootingVolume, { Clips.onDrop(MedalDrop.LOOTING_7) }),
    )

    /** Drops that only get tracked, a clip and the misc drop sound. */
    private val miscDrops: List<Pair<String, () -> Unit>> = listOf(
        "Washed-up Souvenir" to { Clips.onDrop(MedalDrop.WASHED_UP_SOUVENIR) },
        "Dwarf Turtle Shelmet" to { Clips.onDrop(MedalDrop.DWARF_TURTLE_SHELMET) },
        "Crochet Tiger Plushie" to { Clips.onDrop(MedalDrop.CROCHET_TIGER_PLUSHIE) },
        "Antique Remedies" to { Clips.onDrop(MedalDrop.ANTIQUE_REMEDIES) },
        "Cretan Urn" to { Clips.onDrop(MedalDrop.CRETAN_URN) },
    )

    /** The other drops SBO announces from a "RARE DROP!" message. */
    private val otherAnnouncedDrops = listOf("Daedalus Stick", "Minos Relic", "Crown of Greed", "Hilt of Revelations")

    /**
     * The drop from a "RARE DROP!" message.
     * @param amount how many of it, the [ArchfiendHelmet] doubles drops. 0 when it deleted the drop
     */
    fun onChatDrop(drop: String, amount: Int = 1, receivedAt: Long = System.nanoTime()) {
        if (amount == 0) {
            DropAnnouncer.playDropSounds(amount)
            onDeletedDrop(drop)
            return
        }
        val isLootShare = gotLootShareRecently()
        val magicFind = DianaRates.getMagicFind(drop)
        val rareDrop = rareDrops.firstOrNull { rare -> rare.match.containsMatchIn(drop) }
        val miscDrop = miscDrops.firstOrNull { drop.contains(it.first) }

        if ("You dug out" !in drop) {
            val source = rareDrop?.mob ?: RareMob.KING.takeIf { "Crown of Greed" in drop }
            if (source != null) DianaMobDetect.cocoons.dropped(source, receivedAt)
        }

        when {
            rareDrop != null -> onMobRareDrop(rareDrop, magicFind, isLootShare, amount)

            drop.contains("Enchanted Book") -> {
                if (amount == 2) DropAnnouncer.playDropSounds(amount)
                return // a book other than Chimera and Looting 7
            }

            drop.contains("Daedalus Stick") -> {
                val previousCount = Counters.totalCount("DAEDALUS_STICK")
                DropAnnouncer.playSound(SoundSettingsData::stickSound, SoundSettingsData::stickVolume, amount)
                Clips.onDrop(MedalDrop.DAEDALUS_STICK)
                val customMsg = DropAnnouncer.onRareDrop(
                    "Daedalus Stick", showMessageOrTitle = true, magicFind = magicFind, amount = amount, isLootShare = isLootShare
                ) ?: return

                if (Drops.sendSinceMessage) Chat.chat("§6[SBO] §eTook §c${dianaStatsData.minotaursSinceStick} §eMinotaurs to get a Daedalus Stick!")
                RareMobs.announceB2b("Daedalus Stick", dianaStatsData.minotaursSinceStick, previousCount, DianaStatsData::b2bStick, b2bAch = 3, b2b2bAch = 4)
                dianaStatsData.minotaursSinceStick = 0

                DropAnnouncer.announceDrop("Daedalus Stick", customMsg, magicFind, amount = dianaTrackerMayorData.items.DAEDALUS_STICK, dropped = amount)
            }

            drop.contains("Minos Relic") -> {
                val previousCount = Counters.totalCount("MINOS_RELIC")
                Clips.onDrop(MedalDrop.MINOS_RELIC)
                DropAnnouncer.playSound(SoundSettingsData::relicSound, SoundSettingsData::relicVolume, amount)
                val customMsg = DropAnnouncer.onRareDrop(
                    "Minos Relic", showMessageOrTitle = true, magicFind = magicFind, amount = amount, isLootShare = isLootShare
                ) ?: return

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

                DropAnnouncer.announceDrop("Minos Relic", customMsg, magicFind, amount = dianaTrackerMayorData.items.MINOS_RELIC, dropped = amount)
            }

            miscDrop != null -> {
                miscDrop.second()
                DropAnnouncer.onRareDrop(miscDrop.first, showMessageOrTitle = false, magicFind = magicFind, amount = amount)
                DropAnnouncer.playSound(SoundSettingsData::miscDropSound, SoundSettingsData::miscDropVolume, amount)
            }

            drop.contains("Crown of Greed") -> DropAnnouncer.onRareDrop("Crown of Greed", showMessageOrTitle = true, magicFind = magicFind, amount = amount)

            // sound played by onRareDrop for hilt
            drop.contains("Hilt of Revelations") -> DropAnnouncer.onRareDrop("Hilt of Revelations", showMessageOrTitle = Drops.hiltDropMessage, magicFind = magicFind, amount = amount, actuallyRare = false)
            amount == 2 -> DropAnnouncer.playDropSounds(amount)
        }
        DataManager.save(DataManager::sboData)
        DataManager.save(DataManager::dianaStatsData)
    }

    /** A drop the Archfiend Helmet deleted counts nowhere, so the since counters go on and nothing goes to the party. */
    private fun onDeletedDrop(drop: String) {
        val name = rareDrops.firstOrNull { it.match.containsMatchIn(drop) }?.name ?: otherAnnouncedDrops.firstOrNull { it in drop } ?: return
        if (name == "Hilt of Revelations" && !Drops.hiltDropMessage) return
        DropAnnouncer.onDeletedDrop(name, DianaRates.getMagicFind(drop))
    }

    /** Wool, Manti-core, Fateful Stinger, Chimera, Brain Food and Looting 7: since message and b2b, separately for lootshares. */
    private fun onMobRareDrop(drop: RareDrop, magicFind: Int, isLootShare: Boolean, amount: Int) {
        val previousCount = Counters.totalCount(if (isLootShare) drop.itemId + "_LS" else drop.itemId)
        drop.clip()
        DropAnnouncer.playSound(drop.sound, drop.volume, amount)
        val customMsg = DropAnnouncer.onRareDrop(drop.name, showMessageOrTitle = true,
            isLootShare = isLootShare,
            magicFind = magicFind,
            amount = amount,
            // lootsharing from own inquisitor is possible, which allows to drop 2 chimeras from a single inquisitor of yours, so we need to not early return if isItemOnCooldown
            enforceCooldown = drop.name != "Chimera"
        ) ?: return

        val lsAmount = Counters.mayorCount(drop.itemId + "_LS") ?: 0
        DropAnnouncer.announceDrop(drop.name, customMsg, magicFind, amount = (Counters.mayorCount(drop.itemId) ?: 0) + lsAmount, lsAmount = lsAmount, dropped = amount)

        if (!isLootShare) {
            if (Drops.sendSinceMessage) Chat.chat("§6[SBO] §eTook §c${drop.since.value} §e${drop.droppedBy} to get ${drop.sinceText}!")
            val continuesStreak = RareMobs.announceB2b(drop.name, drop.since.value, previousCount, drop.b2b, drop.b2bAch, drop.b2b2bAch)
            if (drop.name == "Chimera" && continuesStreak && dianaStatsData.b2bInq) unlockAchievement(75) // b2b chim from b2b inq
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
        Clips.onDrop(MedalDrop.BRAIDED_GRIFFIN_FEATHER)
        DropAnnouncer.onRareDrop("Braided Griffin Feather", showMessageOrTitle = true, magicFind = 0) ?: return
        DropAnnouncer.playSound(SoundSettingsData::braidedFeatherSound, SoundSettingsData::braidedFeatherVolume)
        DropAnnouncer.announceLootToParty("Braided Griffin Feather", "Braided Griffin Feather", amount = dianaTrackerMayorData.items.BRAIDED_GRIFFIN_FEATHER)
    }

    fun onMythologicalDye(amount: Int) {
        if (amount == 0) {
            DropAnnouncer.onDeletedDrop("Mythological Dye", magicFind = 0)
            return
        }
        Clips.onDrop(MedalDrop.MYTHOLOGICAL_DYE)
        DropAnnouncer.onRareDrop("Mythological Dye", showMessageOrTitle = true, magicFind = 0, amount = amount)
    }

    fun onMythTheFish() {
        Clips.onDrop(MedalDrop.MYTH_THE_FISH)
        DropAnnouncer.onRareDrop("Myth the Fish", showMessageOrTitle = true, magicFind = 0)
        DropAnnouncer.announceLootToParty("Myth the Fish", "Myth the Fish", amount = dianaTrackerMayorData.items.MYTH_THE_FISH)

        if (Tracker.lastSpawnedMob == "Sphinx" && Tracker.lastBurrow == Tracker.BurrowType.MOB) unlockAchievement(119)
    }
}
