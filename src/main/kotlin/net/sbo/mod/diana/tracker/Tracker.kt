package net.sbo.mod.diana.tracker

import net.sbo.mod.diana.highlight.ExtraHighlight
import net.sbo.mod.diana.RareMobKillTime
import net.sbo.mod.diana.achievements.AchievementManager
import net.sbo.mod.diana.achievements.AchievementManager.unlockAchievement
import net.sbo.mod.diana.guide.menus.KnownPet
import net.sbo.mod.overlays.DianaLoot
import net.sbo.mod.overlays.DianaMobs
import net.sbo.mod.overlays.DianaStats
import net.sbo.mod.overlays.MagicFind
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.diana.DianaState.allowSackTracking
import net.sbo.mod.diana.DianaState.dianaMobDiedRecently
import net.sbo.mod.diana.DianaState.gotLootShareRecently
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.data.DataManager.dianaStatsData
import net.sbo.mod.utils.data.ProfileData
import net.sbo.mod.utils.events.TickScheduler.sleep
import net.sbo.mod.utils.Player
import net.sbo.mod.partyfinder.EventRecord
import net.sbo.mod.utils.SboTimerManager
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.Item
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.DataManager.dianaTrackerMayorData
import net.sbo.mod.utils.data.DataManager.dianaTrackerSessionData
import net.sbo.mod.utils.data.DataManager.dianaTrackerTotalData
import net.sbo.mod.utils.data.DataManager.saveTrackerData
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.GameCloseEvent
import net.sbo.mod.utils.game.World.isInSkyblock
import net.sbo.mod.utils.http.Http
import java.util.regex.Pattern
import net.sbo.mod.overlays.CrownOfAvarice
import net.sbo.mod.utils.TextUtil
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.settings.categories.ChatSettings
import net.sbo.mod.settings.categories.ChatSettings.BurrowLootMessage
import net.sbo.mod.settings.categories.ChatSettings.BurrowMessage
import net.sbo.mod.settings.categories.Drops

/** The Diana tracker: reads the chat, pickup log and sacks and counts into the mayor, session and total tracker. */
@SboModule
object Tracker {
    private val dugOutMessageRegex = Regex("^(.*?) §eYou just dug out(.*?)$")
    internal val rareDropMessage: Pattern = Pattern.compile("^§6§lRARE DROP! (.*?)$")

    private val otherDrops = listOf("ENCHANTED_ANCIENT_CLAW", "ANCIENT_CLAW", "ENCHANTED_GOLD")
    private val sackDrops = listOf("Enchanted Gold", Claws.CLAW_NAME, Claws.ENCHANTED_NAME)
    private val isMobOnCooldown: MutableMap<String, Boolean> = mutableMapOf()
    private val isItemOnCooldown: MutableMap<String, Boolean> = mutableMapOf()

    private var allowScavTracking: Boolean = true

    var lastSpawnedMob: String? = null
    var lastSpawnedMobTime: Long = 0L

    internal var lastBurrow: BurrowType = BurrowType.START
        private set

    private val shardIds = mapOf(
        "King Minos" to "KING_MINOS_SHARD",
        "Sphinx" to "SPHINX_SHARD",
        "Minotaur" to "MINOTAUR_SHARD",
        "Cretan Bull" to "CRETAN_BULL_SHARD",
        "Harpy" to "HARPY_SHARD",
        "Minos Hunter" to "MINOS_HUNTER_SHARD",
    )

    internal fun isItemOnCooldown(itemId: String) = isItemOnCooldown.getOrDefault(itemId, false)

    fun init() {
        Commands.register()

        // Only a compare of two years, the overlays switch to the new event right when the election ends instead of on the next drop
        Register.onTick(20) {
            if (isInSkyblock()) MayorReset.check()
        }

        Register.onChatMessageCancelable(
            Pattern.compile("^§6§lWow! §eYou dug out §6(.*?) coins§e!$")
        ) { _, matchResult ->
            lastBurrow = BurrowType.TREASURE
            allowScavTracking = false
            sleep(1000) {
                allowScavTracking = true
            }
            val coins = matchResult.group(1).replace(",", "").toIntOrNull() ?: 0
            if (coins > 0 && !CrownOfAvarice.consumesCoins()) trackItem("COINS", coins)
            !ChatSettings.hides(BurrowLootMessage.COINS)
        }

        Register.onChatMessageCancelable(Pattern.compile("(.*?) §efound a §cPhoenix §epet!(.*?)$")) { _, matchResult ->
            val player = matchResult.group(1).removeFormatting().lowercase()
            if (!player.contains(Player.getName().orEmpty().lowercase())) return@onChatMessageCancelable true
            if (ChatSettings.phoenixAnnouncer) {
                Chat.chat("§6[SBO] §cGG §eFound a §cPhoenix §epet!")
                Chat.showTitle("§c§lPhoenix Pet!", "", 0, 25, 35)
            }
            sleep(1000) {
                if (isInSkyblock() && dianaMobDiedRecently(3)) unlockAchievement(77) // phoenix pet
            }
            true
        }

        Register.onChatMessageCancelable(Pattern.compile("^§eYou (.*?) Griffin [Bb]urrow(.*?)$")) { _, matchResult ->
            if (matchResult.group(2).removeFormatting().contains("(1/")) lastBurrow = BurrowType.START // The first one is always Start
            trackItem("TOTAL_BURROWS", 1)
            if (Trackers.fourEyedFish && !CrownOfAvarice.consumesCoins()) {
                val fishCoins = if (lastBurrow != BurrowType.START) 4000 else 2000
                trackItem("FISH_COINS", fishCoins)
                trackItem("COINS", fishCoins)
            }
            !ChatSettings.hides(BurrowMessage.BURROW_DUG)
        }

        Register.onChatMessageCancelable(Pattern.compile("(.*?) §eYou dug (.*?)§2(.*?)§e!(.*?)$")) { _, matchResult ->
            lastBurrow = BurrowType.MOB
            val mob = matchResult.group(3)
            if (!isMobOnCooldown.getOrDefault(mob, false)) {
                EventRecord.onMobBurrow()
                trackMobOnSpawnAndSave(mob)
            }
            !ChatSettings.hides(BurrowMessage.MOB_DUG)
        }

        Register.onChatMessageCancelable(Pattern.compile("^§6§lRARE DROP! §eYou dug out a (.*?)§e!$")) { _, matchResult ->
            if (!(lastBurrow == BurrowType.MOB && lastSpawnedMob == "Sphinx")) lastBurrow = BurrowType.TREASURE
            when (val drop = matchResult.group(1).drop(2)) {
                "Griffin Feather", "Mythos Fragment" -> {
                    trackItem(drop, 1)
                    return@onChatMessageCancelable !ChatSettings.hides(if (drop == "Griffin Feather") BurrowLootMessage.GRIFFIN_FEATHER else BurrowLootMessage.MYTHOS_FRAGMENT)
                }
                "Braided Griffin Feather" -> RareDrops.onBraidedFeather()
            }
            true
        }

        Register.onChatMessageCancelable(rareDropMessage) { _, matchResult ->
            val drop = matchResult.group(1)
            if ("You dug out" in drop) {
                RareDrops.onChatDrop(drop)
            } else {
                val receivedAt = System.nanoTime()
                ArchfiendHelmet.resolve(drop) { amount -> RareDrops.onChatDrop(drop, amount, receivedAt) }
            }
            true
        }

        Register.onChatMessageCancelable(ArchfiendHelmet.dyeDrop, noFormatting = true) { _, matchResult ->
            val dye = matchResult.group(2)
            if (ArchfiendHelmet.isDyeOf(matchResult.group(1), Player.getName())) {
                ArchfiendHelmet.resolve(dye) { amount ->
                    if (amount != 1) DropAnnouncer.playDropSounds(amount)
                    if (dye == ArchfiendHelmet.DYE) RareDrops.onMythologicalDye(amount)
                }
            }
            true
        }

        Register.onChatMessageCancelable(
            Pattern.compile(
                "^§b§lCHARM! §7You charmed the §c§2(.*?) §7and received §a(\\d+) §[0-9a-f](.*?) Shards?§7!$"
            )
        ) { _, matchResult ->
            trackShard(matchResult.group(3), matchResult.group(2))
            ChatSettings.HiddenMessage.CHARM !in ChatSettings.hideMessages
        }

        Register.onChatMessageCancelable(
            Pattern.compile(
                "^§e§lLOOT SHARE §fYou received §b(\\d+) §[0-9a-f](.*?) §fShards for assisting §b(.*?)§f!$"
            )
        ) { _, matchResult ->
            trackShard(matchResult.group(2), matchResult.group(1))
            true
        }

        Register.onChatMessage(Claws.supercraftMessage, noFormatting = true) { _, matchResult ->
            Claws.supercraftAmount(matchResult.value)?.let { onClawsSupercrafted(it) }
        }

        Register.onChatMessage(dugOutMessageRegex) { _, matchResult ->
            if (matchResult.groupValues[2].contains("Myth the Fish")) RareDrops.onMythTheFish()
        }
    }

    // Reset before the Cloud Sync upload on close and before DataManager's low priority close listener performs its blocking save.
    @SboEvent(SboEvent.Priority.HIGH)
    fun onGameClose(event: GameCloseEvent) {
        if (Trackers.resetSessionOnGameRestart) {
            DianaLoot.resetSession()
            // The sessions of the other SkyBlock profiles start over as well
            ProfileData.clearOthers(ProfileData.SESSION)
        }
    }

    fun trackWithPickuplogStackable(item: Item, amount: Int) {
        sleep (1000) {
            if (!dianaMobDiedRecently(3) && !gotLootShareRecently(3)) return@sleep
            if (item.itemId !in otherDrops) return@sleep
            val dropped = if (item.itemId == "ENCHANTED_ANCIENT_CLAW") amount - Claws.supercrafted.take(amount) else amount
            if (dropped > 0) trackItem(item.itemId, dropped)
        }
    }

    /**
     * Counts the drops of one sack message. Added and removed hold the amount per item name.
     * Auto compact turns 160 Ancient Claws into one Enchanted Ancient Claw inside the sack.
     * The same message then adds the Enchanted Ancient Claws and removes the claws.
     * A sell from the sack only removes claws and changes nothing.
     * Enchanted Ancient Claws from a supercraft were already turned by its chat message.
     */
    fun trackWithSacksMessage(added: Map<String, Int>, removed: Map<String, Int>) {
        if (!allowSackTracking) return
        val addedEnchanted = added[Claws.ENCHANTED_NAME] ?: 0
        val claws = Claws.splitSack(addedEnchanted, removed[Claws.CLAW_NAME] ?: 0, Claws.supercrafted.take(addedEnchanted))
        if (claws.compacted > 0) compactClaws(claws.compacted)
        if (!dianaMobDiedRecently(30)) return
        added.forEach { (itemName, amount) ->
            val item = itemName.replace("Ingot", "").trim()
            val dropped = if (item == Claws.ENCHANTED_NAME) claws.dropped else amount
            if (item in sackDrops && dropped > 0) trackItem(item, dropped)
        }
    }

    /**
     * Turns tracked claws into Enchanted Ancient Claws in the mayor, session and total tracker.
     * Compacting often takes claws that were in the sack before the tracker counted them.
     * So each tracker only turns as many as its own claws allow, and its value stays the same.
     * This runs without a recent Diana mob since compacting can come at any time.
     */
    private fun compactClaws(enchanted: Int) {
        listOf(dianaTrackerMayorData, dianaTrackerSessionData, dianaTrackerTotalData).forEach {
            Counters.compact(it, "ANCIENT_CLAW", "ENCHANTED_ANCIENT_CLAW", Claws.PER_ENCHANTED, enchanted)
        }
        saveTrackerData()
        DianaLoot.updateLines()
    }

    /**
     * A supercraft turns the tracked claws into Enchanted Ancient Claws right away.
     * The crafted claws then show up in a sack message or the pickup log. Those are skipped there.
     */
    private fun onClawsSupercrafted(amount: Int) {
        if (amount <= 0) return
        compactClaws(amount)
        Claws.supercrafted.add(amount)
    }

    fun trackScavengerCoins(amount: Long) {
        if (amount <= 0) return
        if (!dianaMobDiedRecently(4)) return
        if (amount > 150000 || !allowScavTracking || CrownOfAvarice.consumesCoins()) return
        trackItem("SCAVENGER_COINS", amount.toInt())
        trackItem("COINS", amount.toInt())
    }

    private fun trackShard(shard: String, amount: String) {
        shardIds[shard.removeFormatting()]?.let { trackItem(it, amount.toIntOrNull() ?: 0) }
    }

    fun trackMobOnSpawnAndSave(mob: String, fromCocoon: Boolean = false) {
        lastSpawnedMob = mob
        lastSpawnedMobTime = System.nanoTime()
        RareMobKillTime.onMobSpawn(mob, fromCocoon)
        RareMobs.countSpawn(mob, fromCocoon)
        DataManager.save(DataManager::sboData)
        DataManager.save(DataManager::dianaStatsData)
        ExtraHighlight.onMobDug(mob, fromCocoon)
    }

    internal fun trackMob(item: String, pet: KnownPet?) {
        if (isMobOnCooldown.getOrDefault(item, false)) return
        isMobOnCooldown[item] = true

        trackItem(item, 1)
        trackItem("TOTAL_MOBS", 1)
        if (pet == null) RareMobs.countMob(dianaStatsData)
        else RareMobs.countMob(dianaStatsData, pet, spawnedMob = item)
        DataManager.save(DataManager::dianaStatsData)

        sleep(500) {
            isMobOnCooldown[item] = false
        }
    }

    fun trackItem(item: String, amount: Int, enforceCooldown: Boolean = true) {
        val itemId = item.toItemId()

        if (isItemOnCooldown(itemId) && enforceCooldown) return
        isItemOnCooldown[itemId] = true

        MayorReset.check()
        val itemName = TextUtil.toUpperSnakeCase(item)
        when (itemName) {
            "TOTAL_BURROWS" -> {
                Counters.countBurrow(dianaStatsData, amount, isItemOnCooldown("BRAIDED_GRIFFIN_FEATHER"))
                DataManager.save(DataManager::dianaStatsData)
            }
            "BRAIDED_GRIFFIN_FEATHER" -> {
                val took = Counters.countBraided(dianaStatsData, isItemOnCooldown("TOTAL_BURROWS"))
                DataManager.save(DataManager::dianaStatsData)
                if (Drops.sendSinceMessage) Chat.chat("§6[SBO] §eTook §c$took §eBurrows to get a Braided Griffin Feather!")
            }
            "MINOS_INQUISITOR_LS" -> dianaStatsData.inqsSinceLsChim += 1
            "KING_MINOS_LS" -> dianaStatsData.kingSinceLsWool += 1
            "MANTICORE_LS" -> {
                dianaStatsData.mantiSinceLsCore += 1
                dianaStatsData.mantiSinceLsStinger += 1
            }
            "SPHINX_LS" -> {
                dianaStatsData.sphinxSinceLsFood += 1
                dianaStatsData.sphinxSinceLsLooting += 1
            }
        }

        Counters.add(dianaTrackerMayorData, itemName, amount)
        dianaTrackerMayorData.lastTrackedAt = Http.serverTimeMillis()
        Counters.add(dianaTrackerSessionData, itemName, amount)
        Counters.add(dianaTrackerTotalData, itemName, amount)
        saveTrackerData()
        DianaStats.updateLines()
        MagicFind.updateLines()
        DianaMobs.updateLines()
        DianaLoot.updateLines()
        SboTimerManager.updateAllActivity()
        EventRecord.onTracked(if (itemName == "TOTAL_BURROWS") amount else 0)
        AchievementManager.trackAchievementsItem(dianaTrackerMayorData)
        AchievementManager.trackSince()

        sleep(500) {
            isItemOnCooldown[itemId] = false
        }
    }

    enum class BurrowType {
        START, MOB, TREASURE
    }
}
