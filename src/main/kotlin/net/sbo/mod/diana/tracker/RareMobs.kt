package net.sbo.mod.diana.tracker

import net.sbo.mod.diana.CommonMob
import net.sbo.mod.diana.DianaMob
import net.sbo.mod.diana.RareMob
import net.sbo.mod.diana.RareMobKillTime
import java.util.EnumMap
import net.sbo.mod.diana.DianaMobDetect
import net.sbo.mod.diana.achievements.AchievementManager.unlockAchievement
import net.sbo.mod.diana.guide.menus.KnownPet
import net.sbo.mod.diana.guide.menus.PetReader
import net.sbo.mod.settings.categories.Drops
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.DataManager.dianaStatsData
import net.sbo.mod.utils.data.DataManager.dianaTrackerTotalData
import net.sbo.mod.utils.data.configs.diana.DianaStatsData
import kotlin.reflect.KMutableProperty1
import net.sbo.mod.utils.time.TimeUtil

/** Mob spawns: the since counters and b2b streaks of the rare mobs. */
internal object RareMobs {
    private class SpawnStats(
        val sinceName: String,
        val mobsSince: KMutableProperty1<DianaStatsData, Int>,
        val lastDate: KMutableProperty1<DianaStatsData, Long>,
        val b2b: KMutableProperty1<DianaStatsData, Boolean>,
        val b2bAch: Int,
        val b2b2bAch: Int,
        val requiresMythicGriffin: Boolean,
        /** Counts the spawn for the mob's drops. */
        val countForDrops: DianaStatsData.() -> Unit,
    ) {
        /**
         * Only a Griffin below the needed rarity stops the mob. An unknown pet or any other pet counts as able to spawn
         * it. Autopet rules swap to pets like a Golden Dragon in combat and back to the Griffin on the next dig. The pet
         * SBO saw last at a spawn is then often not the Griffin that Hypixel counted.
         */
        fun canSpawnWith(pet: KnownPet): Boolean = pet.type != "GRIFFIN" ||
            pet.tier == "MYTHIC" || !requiresMythicGriffin && pet.tier == "LEGENDARY"
    }

    private val rareMobs = EnumMap(mapOf(
        RareMob.KING to SpawnStats(
            "a King", DianaStatsData::mobsSinceKing, DianaStatsData::lastKingDate, DianaStatsData::b2bKing,
            b2bAch = 87, b2b2bAch = 117, requiresMythicGriffin = true,
        ) {
            kingSinceWool += 1
            if (kingSinceWool >= 2) b2bWool = false
        },
        RareMob.MANTICORE to SpawnStats(
            "a Manticore", DianaStatsData::mobsSinceManti, DianaStatsData::lastMantiDate, DianaStatsData::b2bManti,
            b2bAch = 109, b2b2bAch = 110, requiresMythicGriffin = true,
        ) {
            mantiSinceCore += 1
            mantiSinceStinger += 1
            if (mantiSinceCore >= 2) b2bCore = false
            if (mantiSinceStinger >= 2) b2bStinger = false
        },
        RareMob.INQ to SpawnStats(
            "a Minos Inquisitor", DianaStatsData::mobsSinceInq, DianaStatsData::lastInqDate, DianaStatsData::b2bInq,
            b2bAch = 6, b2b2bAch = 7, requiresMythicGriffin = false,
        ) {
            inqsSinceChim += 1
            if (inqsSinceChim >= 2) b2bChim = false
        },
        RareMob.SPHINX to SpawnStats(
            "a Sphinx", DianaStatsData::mobsSinceSphinx, DianaStatsData::lastSphinxDate, DianaStatsData::b2bSphinx,
            b2bAch = 107, b2b2bAch = 108, requiresMythicGriffin = false,
        ) {
            sphinxSinceFood += 1
            if (sphinxSinceFood >= 2) b2bFood = false
            sphinxSinceLooting += 1
            if (sphinxSinceLooting >= 2) b2bLooting = false
        },
    ))

    fun countSpawn(mob: DianaMob, fromCocoon: Boolean) {
        if (mob is RareMob && !fromCocoon) RareMobKillTime.onMobSpawn(mob)
        val pet = PetReader.summonedPet()?.pet
        when (mob) {
            is RareMob -> onRareSpawn(mob, rareMobs.getValue(mob), fromCocoon, pet)
            is CommonMob -> {
                when (mob) {
                    CommonMob.MINOS_CHAMPION -> dianaStatsData.champsSinceRelic += 1
                    CommonMob.MINOTAUR -> {
                        dianaStatsData.minotaursSinceStick += 1
                        if (dianaStatsData.minotaursSinceStick >= 2) dianaStatsData.b2bStick = false
                    }
                    CommonMob.GAIA_CONSTRUCT, CommonMob.HARPY, CommonMob.CRETAN_BULL,
                    CommonMob.STRANDED_NYMPH, CommonMob.SIAMESE_LYNXES, CommonMob.MINOS_HUNTER -> Unit
                }
                Tracker.trackMob(mob, pet)
            }
        }
    }

    /** Count toward every rare-mob streak when the pet is unknown. */
    fun countMob(stats: DianaStatsData) = countMatchingMobs(stats) { _, _ -> true }

    /** An observed rare spawn always counts toward its own streak. */
    fun countMob(stats: DianaStatsData, pet: KnownPet, spawnedMob: DianaMob? = null) =
        countMatchingMobs(stats) { mob, rare -> mob == spawnedMob || rare.canSpawnWith(pet) }

    private inline fun countMatchingMobs(stats: DianaStatsData, matches: (RareMob, SpawnStats) -> Boolean) {
        for ((mob, rare) in rareMobs) {
            if (!matches(mob, rare)) continue
            val mobsSince = rare.mobsSince.get(stats) + 1
            rare.mobsSince.set(stats, mobsSince)
            if (mobsSince >= 2) rare.b2b.set(stats, false)
        }
    }

    private fun onRareSpawn(mob: RareMob, rare: SpawnStats, fromCocoon: Boolean, pet: KnownPet?) {
        val previousCount = Counters.totalCount(mob.itemId)
        DianaMobDetect.onRareSpawn(mob, fromCocoon)
        Tracker.trackMob(mob, pet)
        rare.countForDrops(dianaStatsData)

        val mobsSince = rare.mobsSince.value
        if (Drops.sendSinceMessage) {
            val lastDate = rare.lastDate.value
            val time = if (lastDate != 0L) " and §c${TimeUtil.formatTime(dianaTrackerTotalData.items.TIME - lastDate)} §e" else " "
            Chat.chat("§6[SBO] §eTook §c$mobsSince §eMobs${time}to get ${rare.sinceName}!")
        }
        rare.lastDate.value = dianaTrackerTotalData.items.TIME

        announceB2b(mob.label, mobsSince, previousCount, rare.b2b, rare.b2bAch, rare.b2b2bAch)
        rare.mobsSince.value = 0
    }

    /** Returns whether the current result continues a streak. The lifetime count excludes the current result. */
    fun announceB2b(
        name: String,
        since: Int,
        previousCount: Int,
        b2b: KMutableProperty1<DianaStatsData, Boolean>,
        b2bAch: Int?,
        b2b2bAch: Int?,
    ): Boolean {
        if (previousCount < 1 || since >= 2) b2b.value = false
        if (since != 1 || previousCount < 1) return false

        // Older versions could set the flag on the very first result.
        if (b2b.value && previousCount >= 2) {
            Chat.chat("§6[SBO] §cb2b2b $name!")
            b2b2bAch?.let { unlockAchievement(it) }
        } else {
            Chat.chat("§6[SBO] §cb2b $name!")
            b2bAch?.let { unlockAchievement(it) }
            b2b.value = true
        }
        return true
    }
}
