package net.sbo.mod.diana.achievements

import net.sbo.mod.diana.CommonMob
import net.sbo.mod.diana.DianaMob
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.CustomData
import net.sbo.mod.diana.RareMob
import net.sbo.mod.diana.tracker.ArchfiendHelmet
import net.sbo.mod.SBO.logger
import net.sbo.mod.SBO.mc
import net.sbo.mod.guis.ConfirmGui
import net.sbo.mod.overlays.ArchfiendTracker
import net.sbo.mod.overlays.CrownOfAvarice
import net.sbo.mod.overlays.DianaLoot.totalProfit
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.HypixelModApi.isOnHypixel
import net.sbo.mod.utils.data.DataManager.dianaStatsData
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.configs.diana.DianaTrackerMayorData
import net.sbo.mod.utils.data.AchievementStats
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.DataManager.achievementsData
import net.sbo.mod.utils.data.DataManager.dianaTrackerMayorData
import net.sbo.mod.utils.data.DataManager.pastDianaEventsData
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.entity.EntityHitEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import net.sbo.mod.utils.events.impl.guis.GuiOpenEvent
import net.sbo.mod.utils.game.ItemLookup
import net.sbo.mod.utils.game.ItemPrices
import net.sbo.mod.utils.game.isCrownOfAvarice
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import net.sbo.mod.diana.DianaState
import net.sbo.mod.diana.guide.GearScan
import net.sbo.mod.utils.events.TickScheduler
import net.sbo.mod.utils.game.InventoryUtils
import net.sbo.mod.utils.events.annotations.SboModule

@SboModule
object AchievementManager {
    private val kingSoulRegex = Regex("^§aYou added a §2Empyrean King Minos §7Lv1750 §asoul to your §9Summoning Ring§a!$")

    internal val achievements = mutableMapOf<Int, Achievement>()
    var achievementsUnlockedTotal = 0
    var achievementsUnlockedEvent = 0
    private val achievementQueue = ConcurrentLinkedQueue<Int>()
    private val isProcessingQueue = AtomicBoolean(false)
    private val coroutineScope = CoroutineScope(Dispatchers.Default)

    fun init() {
        Register.command("sboresetachievements", "sbolockachievements") {
            ConfirmGui.confirmReset("Reset all achievements?", "Every achievement you unlocked is locked again. This can't be undone.") {
                achievementsData.totalAchievements.clear()
                achievementsData.currentEventAchievements.clear()
                achievementsData.lastEventYear = -1

                DataManager.save(DataManager::achievementsData)
                Chat.chat("§6[SBO] §eAchievements reset")
            }
        }

        Register.command("sbobacktrackachievements") {
            backTrackAchievements()
        }
        addAllAchievements()

        kingSoul()
        Register.onTick(60) {
            // Existing totals and new drops can qualify once the price lists finish loading.
            trackArchfiend()
        }

        // Every three seconds
        Register.onTick(60) { trackCrownOfAvarice() }
    }

    private fun addAchievement(id: Int, name: String, description: String, rarity: AchievementRarity, previousId: Int? = null, hidden: Boolean = false, repeatable: Boolean = true, chatOnly: Boolean = false) {
        require(!achievements.containsKey(id)) {
            "Duplicate achievement ID detected: $id. Achievement with this ID already exists: ${achievements[id]?.name}"
        }
        val achievement = Achievement(id, name, description, rarity, previousId, hidden, repeatable, chatOnly)
        achievements[id] = achievement
        achievement.loadState()
    }

    private fun getAchievement(id: Int): Achievement? = achievements[id]

    fun unlockAchievement(id: Int) {
        val achievement = getAchievement(id) ?: return

        if (achievement.canBeUnlocked()) {
            achievementQueue.add(id)
            processQueue()
        }
    }

    private fun processQueue() {
        if (isProcessingQueue.compareAndSet(false, true)) {
            coroutineScope.launch {
                try {
                    while (achievementQueue.isNotEmpty()) {
                        val id = achievementQueue.poll()
                        val achievement = getAchievement(id)

                        if (achievement != null && achievement.canBeUnlocked()) {
                            if (achievement.previousId != null &&
                                !getAchievement(achievement.previousId)?.isUnlocked()!!
                            ) {
                                achievementQueue.add(achievement.previousId)
                                achievementQueue.add(id)
                            } else {
                                achievement.unlock()
                                delay(1L.seconds)
                            }
                        }
                    }
                } finally {
                    isProcessingQueue.set(false)
                    if (achievementQueue.isNotEmpty()) {
                        processQueue()
                    }
                }
            }
        }
    }

    private fun backTrackAchievements() { // todo: needs rework because of new data structure
        Chat.chat("§6[SBO] §eBacktracking Achievements...")
        pastDianaEventsData.events.forEach { eventData ->
            trackAchievementsItem(eventData)
        }
        trackSince()
    }

    @SboEvent
    fun onEntityHit(event: EntityHitEvent) {
        if (event.entity !is Player) return
        val isRareMob = RareMob.entries.any { event.entity.name.string.contains(it.display, ignoreCase = true) } && event.entity.uuid.version() != 4
        if (!isRareMob) return
        val item = event.player.mainHandItem
        val lookup = ItemLookup(item)
        if (lookup.displayName.contains("Shears", ignoreCase = true) && RareMob.KING.display in event.entity.name.string) unlockAchievement(92)
        if (lookup.displayName.contains("Core", ignoreCase = true) && RareMob.MANTICORE.display in event.entity.name.string) unlockAchievement(93)
    }


    internal fun trackAchievementsItem(tracker: DianaTrackerMayorData) {
        if (!isOnHypixel) return
        val itemsData = tracker.items
        val mobsData = tracker.mobs
        val time = itemsData.TIME
        val totalBurrows = itemsData.TOTAL_BURROWS
        val totalChimera = itemsData.CHIMERA + itemsData.CHIMERA_LS
        val totalWools = itemsData.SHIMMERING_WOOL + itemsData.SHIMMERING_WOOL_LS
        val totalBrainFood = itemsData.BRAIN_FOOD + itemsData.BRAIN_FOOD_LS
        val totalCores = itemsData.MANTI_CORE + itemsData.MANTI_CORE_LS
        val daedalusStickCount = itemsData.DAEDALUS_STICK
        val chimeraLsCount = itemsData.CHIMERA_LS

        val totalRelics = itemsData.MINOS_RELIC //+ itemsData.MINOS_RELIC_LS
        val totalDyes = itemsData.MYTHOLOGICAL_DYE
        val totalStinger = itemsData.FATEFUL_STINGER + itemsData.FATEFUL_STINGER_LS
        val totalCrowns = itemsData.CROWN_OF_GREED
        val totalBraided = itemsData.BRAIDED_GRIFFIN_FEATHER
        val totalFish = itemsData.MYTH_THE_FISH
        val hasEverything = listOf(
            totalChimera,
            totalWools,
            totalBrainFood,
            totalCores,
            daedalusStickCount,
            totalRelics,
            totalDyes,
            totalStinger,
            totalCrowns,
            totalBraided,
            totalFish
        ).all { it >= 1 }

        if (hasEverything) unlockAchievement(128)

        when {
            totalBurrows >= 25000 -> unlockAchievement(22)
            totalBurrows >= 20000 -> unlockAchievement(21)
            totalBurrows >= 15000 -> unlockAchievement(20)
            totalBurrows >= 10000 -> unlockAchievement(19)
            totalBurrows >= 5000 -> unlockAchievement(18)
        }

        when {
            time >= 86400000L * 3 -> unlockAchievement(27)
            time >= 86400000L * 2 -> unlockAchievement(26)
            time >= 86400000L -> unlockAchievement(25)
            time >= 3600000L * 10 -> unlockAchievement(24)
            time >= 3600000L -> unlockAchievement(23)
        }

        if (itemsData.MINOS_RELIC >= 1) unlockAchievement(16)
        if (itemsData.MINOS_RELIC >= 9) unlockAchievement(136)

        when {
            daedalusStickCount >= 7 -> unlockAchievement(8)
            daedalusStickCount >= 1 -> unlockAchievement(14)
        }

        when {
            totalChimera >= 128 -> unlockAchievement(127)
            totalChimera >= 64 -> unlockAchievement(125)
            totalChimera >= 32 -> unlockAchievement(11)
            totalChimera >= 16 -> unlockAchievement(9)
            totalChimera >= 1 -> unlockAchievement(12)
        }

        when {
            chimeraLsCount >= 32 -> unlockAchievement(126)
            chimeraLsCount >= 16 -> unlockAchievement(10)
            chimeraLsCount >= 1 -> unlockAchievement(13)
        }

        if (time >= 18000000L) { // 5 hours
            val burrows = tracker.items.TOTAL_BURROWS.toDouble()
            val burrowsPerHour = (burrows / (time.toDouble() / 3600000.0)).toInt()
            when {
                burrowsPerHour >= 1000 -> unlockAchievement(72)
                burrowsPerHour >= 900 -> unlockAchievement(71)
                burrowsPerHour >= 800 -> unlockAchievement(70)
                burrowsPerHour >= 650 -> unlockAchievement(69)
                burrowsPerHour >= 500 -> unlockAchievement(68)
            }
        }

        if (daedalusStickCount >= 1 && totalChimera >= 2) unlockAchievement(73)
        if (daedalusStickCount >= 1 && itemsData.MINOS_RELIC >= 2) unlockAchievement(74)
        if (daedalusStickCount >= 1 && itemsData.MANTI_CORE + itemsData.MANTI_CORE_LS >= 2) unlockAchievement(78)

        when {
            totalWools >= 3 -> unlockAchievement(79)
            totalWools >= 1 -> unlockAchievement(83)
        }

        if (itemsData.SHIMMERING_WOOL_LS >= 1) unlockAchievement(111)
        if (totalCrowns >= 10) unlockAchievement(131)

        if (itemsData.MANTI_CORE_LS >= 1) unlockAchievement(114)
        if (totalCores >= 1) unlockAchievement(113)
        if (totalCores >= 3 ) unlockAchievement(129)
        if (totalStinger >= 1) unlockAchievement(130)

        if (totalBrainFood >= 5) unlockAchievement(85)

        if (itemsData.MYTHOLOGICAL_DYE >= 1) unlockAchievement(86)

        if (mobsData.KING_MINOS >= 1) unlockAchievement(116)
        if (mobsData.SPHINX >= 1) unlockAchievement(115)
        if (mobsData.MANTICORE >= 1) unlockAchievement(112)

        val eventProfit = totalProfit(dianaTrackerMayorData) + CrownOfAvarice.getProfit(dianaTrackerMayorData).toLong()
        if (eventProfit >= 1_000_000_000L) unlockAchievement(84)

        if (totalBraided >= 1) unlockAchievement(134)
        if (totalBraided >= 2) unlockAchievement(135)
    }

    fun trackSince() {
        if (!isOnHypixel) return

        when {
            dianaStatsData.mobsSinceInq >= 750 -> unlockAchievement(33)
            dianaStatsData.mobsSinceInq >= 500 -> unlockAchievement(32)
            dianaStatsData.mobsSinceInq >= 250 -> unlockAchievement(31)
        }

        when {
            dianaStatsData.inqsSinceChim >= 100 -> unlockAchievement(37)
            dianaStatsData.inqsSinceChim >= 60 -> unlockAchievement(36)
            dianaStatsData.inqsSinceChim >= 30 -> unlockAchievement(35)
            dianaStatsData.inqsSinceChim >= 15 -> unlockAchievement(34)
        }

        if (dianaStatsData.minotaursSinceStick >= 200) unlockAchievement(29)

        when {
            dianaStatsData.champsSinceRelic >= 1500 -> unlockAchievement(65)
            dianaStatsData.champsSinceRelic >= 500 -> unlockAchievement(30)
        }
    }

    fun trackMagicFind(magicFind: Int) {
        if (!isOnHypixel) return
        if (magicFind == 0) return

        when {
            magicFind >= 240 -> unlockAchievement(42)
            magicFind >= 210 -> unlockAchievement(41)
            magicFind >= 180 -> unlockAchievement(40)
            magicFind >= 150 -> unlockAchievement(39)
        }
    }

    @SboEvent
    fun trackBeKills(event: GuiOpenEvent) {
        TickScheduler.sleep(500) {
            val screen = event.screen
            if (screen !is AbstractContainerScreen<*>) return@sleep
            if (!event.screen.title.string.contains("Mythological Creatur", ignoreCase = true)) return@sleep
            val slots = screen.menu.slots

            trackBestiaryKills { InventoryUtils.getKillsFromLore(slots[it.slot].item) }
        }
    }

    internal data class BestiaryAchievement(val mob: DianaMob, val id: Int, val requiredKills: Int, val slot: Int)

    internal val bestiaryAchievements = listOf(
        BestiaryAchievement(CommonMob.GAIA_CONSTRUCT, 50, 750, 11),
        BestiaryAchievement(RareMob.INQ, 45, 500, 19),
        BestiaryAchievement(CommonMob.MINOTAUR, 46, 500, 20),
        BestiaryAchievement(CommonMob.MINOS_CHAMPION, 47, 500, 15),
        BestiaryAchievement(CommonMob.MINOS_HUNTER, 48, 1000, 16),
        BestiaryAchievement(CommonMob.SIAMESE_LYNXES, 49, 1000, 21),
        BestiaryAchievement(CommonMob.STRANDED_NYMPH, 101, 1000, 23),
        BestiaryAchievement(CommonMob.CRETAN_BULL, 102, 1000, 10),
        BestiaryAchievement(CommonMob.HARPY, 103, 750, 12),
        BestiaryAchievement(RareMob.SPHINX, 104, 500, 22),
        BestiaryAchievement(RareMob.MANTICORE, 105, 50, 14),
        BestiaryAchievement(RareMob.KING, 106, 50, 13)
    )

    private inline fun trackBestiaryKills(kills: (BestiaryAchievement) -> Int) {
        var allMaxed = true
        for (entry in bestiaryAchievements) {
            if (kills(entry) >= entry.requiredKills) unlockAchievement(entry.id)
            else allMaxed = false
        }
        if (allMaxed) unlockAchievement(51)
    }

    @SboEvent
    fun trackCarnivalPerks(event: GuiOpenEvent) {
        TickScheduler.sleep(200) {
            val screen = event.screen
            if (screen !is AbstractContainerScreen<*>) return@sleep
            if (!event.screen.title.string.contains("Mythological Ritual", ignoreCase = true)) return@sleep
            val slots = screen.menu.slots

            val dmgSlot = slots[11]
            val coinsSlot = slots[12]
            val mfSlot = slots[14]
            val trackingSlot = slots[15]

            if ("Storied Stinger V" in dmgSlot.item.hoverName.removeFormatting() && "Deadly Greed V" in coinsSlot.item.hoverName.removeFormatting() && "Diana's Favor III" in mfSlot.item.hoverName.removeFormatting() && "Elusive Hunter II" in trackingSlot.item.hoverName.removeFormatting()) { // does not guarantee its maxed since it shows next tier instead of current if it's not maxed, but we still need the check so that we don't trigger achievement for maxing unrelated perks
                for (upgrade in listOf(dmgSlot, coinsSlot, mfSlot, trackingSlot)) {
                    val lookup = ItemLookup(upgrade.item)
                    var hasUnlocked = false
                    for (loreLine in lookup.loreList) {
                        if ("UNLOCKED" in loreLine.removeFormatting()) {
                            hasUnlocked = true
                            break
                        }
                    }
                    if (!hasUnlocked) {
                        return@sleep // not maxed
                    }
                }

                // if we reach here all should be maxed
                unlockAchievement(120)
            }
        }
    }

    private fun needsArchfiendCheck(): Boolean {
        val total = DataManager.archfiendHelmetData.total
        if (total.doubled.isEmpty() && total.deleted.isEmpty()) return false
        val unlocked = achievementsData.totalAchievements
        return unlocked.getOrDefault(137, 0) == 0 || unlocked.getOrDefault(138, 0) == 0
    }

    internal fun archfiendAchievement(profit: Long): Int? = when {
        profit >= 1_000_000_000L -> 137
        profit <= -1_000_000_000L -> 138
        else -> null
    }

    internal fun trackArchfiend() {
        if (!isOnHypixel || !ArchfiendHelmet.needsPrices() || !needsArchfiendCheck() || !ItemPrices.archfiendPricesReady()) return
        archfiendAchievement(ArchfiendTracker.totalProfit())?.let(::unlockAchievement)
    }

    private fun trackCrownOfAvarice() {
        if (!World.isInHub() || !DianaState.hasSpade) return
        val helmet = mc.player?.inventory?.getItem(39) ?: return
        if (helmet.isEmpty) return
        val lookup = ItemLookup(helmet)
        if (!lookup.isCrownOfAvarice()) return
        unlockAchievement(121)
        val loreLines = lookup.cleanLoreList
        val mf = loreLines.firstNotNullOfOrNull { GearScan.LORE_MAGIC_FIND.find(it.trim())?.groupValues?.get(1) }?.toDoubleOrNull()
        when {
            mf == null -> notifyCrownOfAvariceUnexpectedLore(loreLines)
            mf >= 10 -> unlockAchievement(124)
            mf >= 9 -> unlockAchievement(123)
            mf >= 8 -> unlockAchievement(122)
        }
        val coaCoins = DataManager.dianaTrackerTotalData.items.COA_COINS
        if (coaCoins >= 3_000_000_000L) unlockAchievement(132)
    }

    private fun notifyCrownOfAvariceUnexpectedLore(loreLines: List<String>) {
        // Clicking the message will make the error not show up again. The chat message helps to notice when Hypixel changes the lore, instead of silently going to logs only.
        Chat.chat("§6[SBO] §cFailed to determine how much Magic Find your CoA gives for the 1B CoA achievement. Logs will have more information.", true)
        logger.warn("Failed to determine how much Magic Find users CoA gives for the 1B CoA achievement - CoA lore lines:")
        loreLines.forEach { logger.warn(it) }
    }

    fun trackWithCheckPlayer(playerInfo: AchievementStats) {
        if (playerInfo.eman9) unlockAchievement(56)

        when {
            playerInfo.mythosKills >= 150000 -> unlockAchievement(61)
            playerInfo.mythosKills >= 100000 -> unlockAchievement(60)
            playerInfo.mythosKills >= 50000 -> unlockAchievement(59)
            playerInfo.mythosKills >= 25000 -> unlockAchievement(58)
            playerInfo.mythosKills >= 10000 -> unlockAchievement(57)
        }

        when {
            playerInfo.killLeaderboard <= 10 -> unlockAchievement(64)
            playerInfo.killLeaderboard <= 50 -> unlockAchievement(63)
            playerInfo.killLeaderboard <= 100 -> unlockAchievement(62)
        }

        val bestiary = playerInfo.mythosBestiary
        trackBestiaryKills { bestiary[it.mob.bestiaryId] ?: 0 }

        if (playerInfo.dianaCarnivalMaxed) unlockAchievement(120)
    }

    @SboEvent
    fun checkDaxeEnchants(event: WorldChangeEvent) {
        TickScheduler.sleep(2000) {
            var chimV = false
            var lootingV = false
            val player = mc.player ?: return@sleep

            for (slot in 0..8) {
                val stack: ItemStack = player.inventory.getItem(slot)
                if (stack.isEmpty) continue

                val displayName: String = stack.hoverName.string.lowercase()
                if ("daedalus" !in displayName) continue

                val customData: CustomData = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY)
                val nbt: CompoundTag = customData.copyTag()

                val enchants: CompoundTag = nbt.getCompoundOrEmpty("enchantments")
                if (enchants.isEmpty) continue

                if (enchants.getIntOr("ultimate_chimera", 0) == 5) chimV = true
                // Hypixel moved Looting to looting_new up to VII (old V is new VII), unconverted items keep the old one
                if (enchants.getIntOr("looting_new", 0) >= 7 || enchants.getIntOr("looting", 0) >= 5) lootingV = true
            }

            if (chimV) unlockAchievement(52)
            if (lootingV) unlockAchievement(53)
            if (chimV && lootingV) unlockAchievement(55)
        }
    }

    private fun kingSoul() {
        Register.onChatMessage(kingSoulRegex) { _, matchResult ->
            if (RareMob.KING.display in matchResult.groupValues[0]) unlockAchievement(118)
        }
    }

    private fun addAllAchievements() {
        // Last added achievement id: 142

        // inquisitor
        addAchievement(1, "Back-to-Back Chimera", "Get 2 Chimera in a row", AchievementRarity.MYTHIC)
        addAchievement(2, "b2b2b Chimera", "Get 3 Chimera in a row", AchievementRarity.DIVINE)
        addAchievement(66, "Back-to-Back LS Chimera", "Get 2 Lootshare Chimera in a row", AchievementRarity.DIVINE)
        addAchievement(67, "b2b2b LS Chimera", "Get 3 Lootshare Chimera in a row", AchievementRarity.IMPOSSIBLE, 66)
        addAchievement(6, "Inquisitor Double Trouble", "Get 2 Inquisitors in a row", AchievementRarity.EPIC)
        addAchievement(7, "b2b2b Inquisitor", "Get 3 Inquisitors in a row", AchievementRarity.DIVINE)
        addAchievement(75, "Back-to-Back Goat", "Get b2b chimera from b2b inquisitor", AchievementRarity.IMPOSSIBLE, hidden = true)

        addAchievement(12, "First Chimera", "Get your first Chimera", AchievementRarity.EPIC, repeatable = false)
        addAchievement(9, "Chimera V", "Get 16 chimera in one event", AchievementRarity.MYTHIC, 12)
        addAchievement(11, "Chimera VI", "Get 32 Chimera in one event", AchievementRarity.DIVINE, 9)
        addAchievement(125, "Chimera VII", "Get 64 Chimera in one event", AchievementRarity.CELESTIAL, 11)
        addAchievement(127, "Chimera VIII", "Get 128 Chimera in one event", AchievementRarity.IMPOSSIBLE, 125)
        addAchievement(13, "First lootshare Chimera", "Lootshare your first Chimera", AchievementRarity.LEGENDARY)
        addAchievement(10, "Tf?", "Get 16 lootshare Chimera in one event", AchievementRarity.DIVINE, 13)
        addAchievement(126, "Wtf?", "Get 32 lootshare Chimera in one event", AchievementRarity.CELESTIAL, 10)

        // Minotaur
        addAchievement(14, "First Stick", "Get your first Stick", AchievementRarity.UNCOMMON, repeatable = false)
        addAchievement(8, "Can i make a ladder now?", "Get 7 Sticks in one event", AchievementRarity.EPIC, 14)
        addAchievement(3, "Back-to-Back Stick", "Get 2 Sticks in a row", AchievementRarity.DIVINE)
        addAchievement(15, "1/1250", "Lootshare a Stick (1/1250)", AchievementRarity.IMPOSSIBLE, hidden = true)

        // Champion
        addAchievement(16, "First Relic", "Get your first Relic", AchievementRarity.EPIC, repeatable = false)
        addAchievement(17, "1/3333", "Lootshare a Relic (1/3333)", AchievementRarity.IMPOSSIBLE, hidden = true)
        addAchievement(5, "Back-to-Back Relic", "Get 2 Relics in a row", AchievementRarity.IMPOSSIBLE)
        addAchievement(136, "Hephaestus Relic", "Get 9 Relics in an event", AchievementRarity.CELESTIAL)

        // Sphinx
        addAchievement(115, "What do i click?", "Get your first Sphinx", AchievementRarity.UNCOMMON, repeatable = false)
        addAchievement(107, "Back-to-Back Sphinx", "Get 2 Sphinx in a row", AchievementRarity.EPIC)
        addAchievement(108, "b2b2b Sphinx", "Get 3 Sphinx in a row", AchievementRarity.MYTHIC, 107)
        addAchievement(97, "Back-to-Back Brain Food", "Get 2 Brain Food in a row", AchievementRarity.LEGENDARY)
        addAchievement(98, "b2b2b Brain Food", "Get 3 Brain Food in a row", AchievementRarity.IMPOSSIBLE)
        addAchievement(99, "b2b ls Brain Food", "Lootshare 2 Brain Food in a row", AchievementRarity.MYTHIC)
        addAchievement(100, "b2b2b ls Brain Food", "Lootshare 3 Brain Food in a row", AchievementRarity.CELESTIAL)
        addAchievement(85, "Might get some braincells back", "Get 5 brain food in one event", AchievementRarity.LEGENDARY)

        // Manticore
        addAchievement(112, "Here, Kitty Kitty… OH NO.", "Spawn your first Manticore", AchievementRarity.EPIC, repeatable = false)
        addAchievement(109, "b2b Manticore", "Spawn 2 Manticores in a row", AchievementRarity.DIVINE)
        addAchievement(110, "b2b2b Manticore", "Spawn 3 Manticores in a row", AchievementRarity.CELESTIAL)
        addAchievement(113, "First core", "Drop your first Manti-core", AchievementRarity.MYTHIC)
        addAchievement(94, "Back-to-Back core", "Drop 2 Manti-cores in a row", AchievementRarity.CELESTIAL)
        addAchievement(129, "Oh baby a triple!", "Get 3 manti-cores in 1 event", AchievementRarity.CELESTIAL)
        addAchievement(114, "First Lootshare core", "Lootshare your first Manti-core", AchievementRarity.LEGENDARY)
        addAchievement(95, "Back-to-Back Lootshare core", "Lootshare 2 Manti-cores in a row", AchievementRarity.IMPOSSIBLE)
        addAchievement(130, "I can turn into a bee now", "Drop 1 Stinger", AchievementRarity.EPIC)

        // King Minos
        addAchievement(116, "Why do i hear boss music?", "get your first King Minos", AchievementRarity.LEGENDARY, repeatable = false)
        addAchievement(87, "b2b King Minos", "Get 2 King Minos in a row", AchievementRarity.CELESTIAL)
        addAchievement(117, "b2b2b King Minos", "Get 3 King Minos in a row", AchievementRarity.IMPOSSIBLE)
        addAchievement(83, "First Wool", "Get your first Wool", AchievementRarity.MYTHIC)
        addAchievement(81, "Back-to-Back Wool", "Get 2 Wools in a row", AchievementRarity.IMPOSSIBLE)
        addAchievement(111, "First Lootshare Wool", "Lootshare your first Wool", AchievementRarity.DIVINE)
        addAchievement(82, "Back-to-Back Lootshare Wool", "Lootshare 2 Wools in a row", AchievementRarity.IMPOSSIBLE)
        addAchievement(131, "Very greedy I see", "Get 10 Crown of Greeds in 1 event", AchievementRarity.LEGENDARY)
//        addAchievement(88, "Let your party cope!", "Die to your Minos King", AchievementRarity.RARE) // TODO

        // Gaia Construct
        addAchievement(142, "It was runic I swear 🤓", "Die to a Runic Gaia Construct", AchievementRarity.EPIC)

        // Burrows
        addAchievement(18, "Where the grind begins", "Get 5k burrows in one event", AchievementRarity.COMMON)
        addAchievement(19, "Touch some grass", "Get 10k burrows in one event", AchievementRarity.UNCOMMON, 18)
        addAchievement(20, "Please go outside", "Get 15k burrows in one event", AchievementRarity.EPIC, 19)
        addAchievement(21, "Digging your own grave", "Get 20k burrows in one event", AchievementRarity.LEGENDARY, 20)
        addAchievement(22, "Are you mentally stable?", "Get 25k burrows in one event", AchievementRarity.MYTHIC, 21)

        // Playtime
        addAchievement(23, "So this is Diana?", "1 hour of playtime in one event", AchievementRarity.COMMON)
        addAchievement(24, "Is this really fun?", "10 hours of playtime in one event", AchievementRarity.UNCOMMON, 23)
        addAchievement(25, "No shower for me", "1 day of playtime in one event", AchievementRarity.RARE, 24)
        addAchievement(26, "Are you okay?", "2 days of playtime in one event", AchievementRarity.EPIC, 25)
        addAchievement(27, "Sleep is downtime!", "3 days of playtime in one event", AchievementRarity.LEGENDARY, 26)

        // Since
        addAchievement(29, "lf Stick", "200 Minotaur since Stick", AchievementRarity.COMMON)
        addAchievement(30, "lf Relic", "500 Champions since Relic", AchievementRarity.UNCOMMON)
        addAchievement(65, "Where is my Relic?", "1500 champions since Relic", AchievementRarity.MYTHIC, 30)

        addAchievement(31, "lf Inquisitor", "250 mobs since Inquisitor", AchievementRarity.COMMON)
        addAchievement(32, "You have legi Griffin right?", "500 mobs since Inquisitor", AchievementRarity.RARE, 31)
        addAchievement(33, "Why do you still play?", "750 mobs since Inquisitor", AchievementRarity.LEGENDARY, 32)

        addAchievement(34, "lf Chimera", "15 Inquisitors since Chimera", AchievementRarity.COMMON)
        addAchievement(35, "So where is my Chimera?", "30 inquisitors since Chimera", AchievementRarity.EPIC, 34)
        addAchievement(36, "I am done", "60 Inquisitors since Chimera", AchievementRarity.LEGENDARY, 35)
        addAchievement(37, "No more Diana", "100 Inquisitors since Chimera", AchievementRarity.DIVINE, 36)

        // Download SBO
        addAchievement(38, "A new chapter begins", "Install SBO to tier up your Skyblock and Diana Experience", AchievementRarity.DIVINE, repeatable = false, chatOnly = true)

        // Magic Find
        addAchievement(39, "Fortune seeker", "Get a Diana drop with 150 Magic Find", AchievementRarity.UNCOMMON)
        addAchievement(40, "Blessed by fortune", "Get a Diana drop with 180 Magic Find", AchievementRarity.EPIC, 39)
        addAchievement(41, "Greed knows no bounds", "Get a Diana drop with 210 Magic Find", AchievementRarity.MYTHIC, 40)
        addAchievement(42, "The principle of luck", "Get a Diana drop with 240 Magic Find", AchievementRarity.DIVINE, 41)
        addAchievement(133, "Divine Gift V", "Obtain Divine Gift V (open /stats to update)", AchievementRarity.LEGENDARY, repeatable = false)

        // Bestiary
        addAchievement(45, "Inquisitor Slayer", "Max the Inquisitor Bestiary", AchievementRarity.EPIC, repeatable = false)
        addAchievement(46, "Minotaur Slayer", "Max the Minotaur Bestiary", AchievementRarity.LEGENDARY, repeatable = false)
        addAchievement(47, "Champion Slayer", "Max the Champion Bestiary", AchievementRarity.EPIC, repeatable = false)
        addAchievement(48, "Hunter Slayer", "Max the Hunter Bestiary", AchievementRarity.EPIC, repeatable = false)
        addAchievement(49, "Lynx Slayer", "Max the Siamese Lynx Bestiary", AchievementRarity.EPIC, repeatable = false)
        addAchievement(50, "Gaia Slayer", "Max the Gaia Bestiary", AchievementRarity.LEGENDARY, repeatable = false)
        addAchievement(101, "Nymph Slayer", "Max the Nymph Bestiary", AchievementRarity.EPIC, repeatable = false)
        addAchievement(102, "Cretan Bull Slayer", "Max the Cretan Bull Bestiary", AchievementRarity.EPIC, repeatable = false)
        addAchievement(103, "Harpy Slayer", "Max the Harpy Bestiary", AchievementRarity.EPIC, repeatable = false)
        addAchievement(104, "Sphinx Slayer", "Max the Sphinx Bestiary", AchievementRarity.LEGENDARY, repeatable = false)
        addAchievement(105, "Manticore Slayer", "Max the Manticore Bestiary", AchievementRarity.MYTHIC, repeatable = false)
        addAchievement(106, "King Minos Slayer", "Max the King Minos Bestiary", AchievementRarity.MYTHIC, repeatable = false)
        addAchievement(51, "Time to get on the leaderboard", "Max all Diana Bestiaries", AchievementRarity.MYTHIC, hidden = true, repeatable = false)

        // Daedalus Blade
        addAchievement(52, "Daedalus Mastery: Chimera V", "Chimera V on Daedalus Blade", AchievementRarity.LEGENDARY, repeatable = false)
        addAchievement(53, "Daedalus Mastery: Looting VII", "Looting VII on Daedalus Blade", AchievementRarity.LEGENDARY, repeatable = false)
        addAchievement(55, "Looking Clean", "Get both Chimera V and Looting VII on Daedalus Blade", AchievementRarity.MYTHIC, hidden = true, repeatable = false)
        addAchievement(56, "Now you can't complain", "Obtain Enderman Slayer 9", AchievementRarity.EPIC, hidden = true, repeatable = false)

        // Kills
        addAchievement(57, "Oh look maxed Crest", "Kill 10k Diana Mobs", AchievementRarity.RARE, repeatable = false)
        addAchievement(58, "Keep the grind going", "Kill 25k Diana Mobs", AchievementRarity.EPIC, 57, repeatable = false)
        addAchievement(59, "I am not addicted", "Kill 50k Diana Mobs", AchievementRarity.LEGENDARY, 58, repeatable = false)
        addAchievement(60, "100k gang", "Kill 100k Diana Mobs", AchievementRarity.MYTHIC, 59, repeatable = false)
        addAchievement(61, "The grind never stops", "Kill 150k Diana Mobs", AchievementRarity.DIVINE, 60, hidden = true, repeatable = false)

        // Leaderboard
        addAchievement(62, "Mom look i am on the leaderboard", "Top 100 on the kills leaderboard", AchievementRarity.LEGENDARY, repeatable = false)
        addAchievement(63, "So this is what addiction feels like", "Top 50 on the kills leaderboard", AchievementRarity.MYTHIC, 62, repeatable = false)
        addAchievement(64, "Diana is my life", "Top 10 on the kills leaderboard", AchievementRarity.DIVINE, 63, repeatable = false)

        // Burrows per hour
        addAchievement(68, "Dedicated Digger", "Get 500 burrows/hour (5h playtime)", AchievementRarity.UNCOMMON)
        addAchievement(69, "Burrow Enthusiast", "Get 650 burrows/hour (5h playtime)", AchievementRarity.EPIC, 68)
        addAchievement(70, "Shovel Expert", "Get 800 burrows/hour (5h playtime)", AchievementRarity.LEGENDARY, 69)
        addAchievement(71, "Burrow Maniac", "Get 900 burrows/hour (5h playtime)", AchievementRarity.DIVINE, 70)
        addAchievement(72, "Nice macro!", "Get 1000 burrows/hour (5h playtime)", AchievementRarity.IMPOSSIBLE, 71, hidden = true)

        // Braided
        addAchievement(134, "That's not a regular feather?", "Get a braided feather", AchievementRarity.RARE)
        addAchievement(135, "2 feathers? Surely I can fly with this", "Get 2 braided feather in an event", AchievementRarity.MYTHIC)

        // Archfiend Helmet
        addAchievement(137, "Sounds like a W!", "Reach 1b net profit with the Archfiend Helmet", AchievementRarity.DIVINE, repeatable = false)
        addAchievement(138, "Yeah.. Maybe the helmet is not for you", "Reach 1b net loss with the Archfiend Helmet", AchievementRarity.CELESTIAL, repeatable = false)

        // Cocoons
        addAchievement(139, "One more for ya", "Cocoon a rare mob", AchievementRarity.EPIC)
        addAchievement(140, "Surely I'm gonna get that rare drop", "Cocoon the rare mob that hatched from your cocoon", AchievementRarity.CELESTIAL, 139)
        addAchievement(141, "That's what I bought bloodshot for!", "Get a rare drop from a rare mob that hatched from your cocoon", AchievementRarity.DIVINE)

        // Other
        addAchievement(73, "Can I craft a Chimera sword now?", "Get 1 stick & 2 chimeras in 1 event", AchievementRarity.EPIC)
        addAchievement(74, "Can I craft a Relic sword now?", "Get 1 stick & 2 relics in 1 event", AchievementRarity.LEGENDARY)
        addAchievement(78, "Can I craft a Core sword now?", "Get 1 stick & 2 manti-cores in 1 event", AchievementRarity.DIVINE)
        addAchievement(79, "Can I craft a Shimmering bed now?", "Get 3 shimmering wool in 1 event", AchievementRarity.CELESTIAL, 83)

        addAchievement(86, "It could look better", "Get a Mythological Dye", AchievementRarity.EPIC)

        addAchievement(84, "Those coins gotta be heavy?", "Make 1b profit in 1 event", AchievementRarity.LEGENDARY)

//        addAchievement(89, "Ever heard of gr*ss?", "Get top 100 king bestiary", AchievementRarity.LEGENDARY, repeatable = false) // TODO
//        addAchievement(90, "Get a j*b", "Get top 10 king bestiary", AchievementRarity.MYTHIC, repeatable = false) // TODO
//        addAchievement(91, "King of the Hill", "Get top 1 king bestiary", AchievementRarity.IMPOSSIBLE, repeatable = false) // TODO

        addAchievement(128, "Got 'Em All", "Get every diana drop in 1 event", AchievementRarity.CELESTIAL)

        addAchievement(92, "Why am I not getting a wool???", "Hit a king with a shear", AchievementRarity.UNCOMMON, hidden = true, repeatable = false)
        addAchievement(93, "Why are you doing this?", "Hit a Manticore with 'core' in the item name", AchievementRarity.UNCOMMON, hidden = true, repeatable = false)
        addAchievement(118, "No wool? Sell his soul to the devil!", "Get a King's soul", AchievementRarity.EPIC, hidden = true, repeatable = false)

        addAchievement(119, "Knowledge is Power", "Get Myth the Fish from answering Sphinx question correct", AchievementRarity.MYTHIC, hidden = true)
        addAchievement(120, "Max Diana Carnival", "Get all diana carnival perks maxed out", AchievementRarity.LEGENDARY, repeatable = false)

        addAchievement(77, "From the ashes", "Drop a Phoenix pet from a Diana mob", AchievementRarity.IMPOSSIBLE, hidden = true)

        addAchievement(121, "Capitalism on top!", "Get a COA", AchievementRarity.RARE, repeatable = false)
        addAchievement(122, "Inflation speedrun any%", "Get a 10m coins COA", AchievementRarity.EPIC, 121, repeatable = false)
        addAchievement(123, "Already? Damn that was fast!", "Get a 100m coins COA", AchievementRarity.LEGENDARY, 122, repeatable = false)
        addAchievement(124, "All of that just for 1 mf...", "Get a 1b coins COA", AchievementRarity.MYTHIC, 123, repeatable = false)
        addAchievement(132, "Three billion reasons to touch grass", "Earn 3b coins on COAs", AchievementRarity.CELESTIAL, repeatable = false)
    }
}
