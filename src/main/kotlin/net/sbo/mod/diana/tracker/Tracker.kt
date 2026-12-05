package net.sbo.mod.diana.tracker

import net.sbo.mod.diana.RareMobKillTime
import net.sbo.mod.diana.achievements.AchievementManager
import net.sbo.mod.diana.achievements.AchievementManager.unlockAchievement
import net.sbo.mod.overlays.DianaLoot
import net.sbo.mod.overlays.DianaMobs
import net.sbo.mod.overlays.DianaStats
import net.sbo.mod.overlays.MagicFind
import net.sbo.mod.settings.categories.Drops
import net.sbo.mod.settings.categories.General
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.settings.categories.Debug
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
import net.sbo.mod.utils.time.TimeUtil
import java.util.regex.Pattern
import net.sbo.mod.overlays.CrownOfAvarice
import net.sbo.mod.utils.TextUtil

/** The Diana tracker: reads the chat, pickup log and sacks and counts into the mayor, session and total tracker. */
object Tracker {
    private val dugOutMessageRegex = Regex("^(.*?) §eYou just dug out(.*?)$")

    private val otherDrops = listOf("ENCHANTED_ANCIENT_CLAW", "ANCIENT_CLAW", "ENCHANTED_GOLD")
    private val sackDrops = listOf("Enchanted Gold", "Ancient Claw", "Enchanted Ancient Claw")
    private const val CLAWS_PER_ENCHANTED = 160
    private const val CLAW_NAME = "Ancient Claw"
    private const val ENCHANTED_CLAW_NAME = "Enchanted Ancient Claw"
    private val isMobOnCooldown: MutableMap<String, Boolean> = mutableMapOf()
    private val isItemOnCooldown: MutableMap<String, Boolean> = mutableMapOf()

    private var allowScavTracking: Boolean = true

    var lastSpawnedMob: String? = null
    var lastSpawnedMobTime: Long = 0L

    internal var lastBurrow: BurrowType = BurrowType.START
        private set

    // "Minos Hunter" intentionally skipped until its tracker entry exists.
    private val shardIds = mapOf(
        "King Minos" to "KING_MINOS_SHARD",
        "Sphinx" to "SPHINX_SHARD",
        "Minotaur" to "MINOTAUR_SHARD",
        "Cretan Bull" to "CRETAN_BULL_SHARD",
        "Harpy" to "HARPY_SHARD",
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
            General.HiddenMessage.DIANA !in General.hideMessages
        }

        Register.onChatMessageCancelable(Pattern.compile("(.*?) §efound a §cPhoenix §epet!(.*?)$")) { _, matchResult ->
            val player = matchResult.group(1).removeFormatting().lowercase()
            if (!player.contains(Player.getName().orEmpty().lowercase())) return@onChatMessageCancelable true
            if (General.phoenixAnnouncer) {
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
            General.HiddenMessage.DIANA !in General.hideMessages
        }

        Register.onChatMessageCancelable(Pattern.compile("(.*?) §eYou dug (.*?)§2(.*?)§e!(.*?)$")) { _, matchResult ->
            lastBurrow = BurrowType.MOB
            val mob = matchResult.group(3)
            if (!isMobOnCooldown.getOrDefault(mob, false)) {
                EventRecord.onMobBurrow()
                trackMobOnSpawnAndSave(mob)
            }
            General.HiddenMessage.DIANA !in General.hideMessages
        }

        Register.onChatMessageCancelable(Pattern.compile("^§6§lRARE DROP! §eYou dug out a (.*?)§e!$")) { _, matchResult ->
            if (!(lastBurrow == BurrowType.MOB && lastSpawnedMob == "Sphinx")) lastBurrow = BurrowType.TREASURE
            when (val drop = matchResult.group(1).drop(2)) {
                "Griffin Feather", "Mythos Fragment" -> {
                    trackItem(drop, 1)
                    return@onChatMessageCancelable General.HiddenMessage.DIANA !in General.hideMessages
                }
                "Braided Griffin Feather" -> RareDrops.onBraidedFeather()
            }
            true
        }

        Register.onChatMessageCancelable(Pattern.compile("^§6§lRARE DROP! (.*?)$")) { _, matchResult ->
            RareDrops.onChatDrop(matchResult.group(1))
            true
        }

        Register.onChatMessageCancelable(
            Pattern.compile("^[A-Z ]*WOW! (.*?) \\w+ a Mythological Dye.*$"),
            noFormatting = true
        ) { _, matchResult ->
            val player = matchResult.group(1).removeFormatting().lowercase().trim()
            if (player.contains(Player.getName()?.lowercase()?.trim().orEmpty())) RareDrops.onMythologicalDye()
            true
        }

        Register.onChatMessageCancelable(
            Pattern.compile(
                "^§b§lCHARM! §7You charmed the §c§2(.*?) §7and received §a(\\d+) §[0-9a-f](.*?) Shards?§7!$"
            )
        ) { _, matchResult ->
            trackShard(matchResult.group(3), matchResult.group(2))
            General.HiddenMessage.CHARM !in General.hideMessages
        }

        Register.onChatMessageCancelable(
            Pattern.compile(
                "^§e§lLOOT SHARE §fYou received §b(\\d+) §[0-9a-f](.*?) §fShards for assisting §b(.*?)§f!$"
            )
        ) { _, matchResult ->
            trackShard(matchResult.group(2), matchResult.group(1))
            true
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

    fun trackWithPickuplog(item: Item) {
        val createdAt = item.creation
        val secondsPassedSinceCreation = TimeUtil.getSecondsPassed(createdAt)

        if (secondsPassedSinceCreation <= 6) {
            trackWithPickuplog(item.itemId)
            return
        }

        if (Debug.debugOnlyMessages) {
            val timeStatus = when {
                TimeUtil.isSynchronized -> "NTP synchronized, uncertainty≈${TimeUtil.synchronizationUncertaintyMillis}ms"
                TimeUtil.synchronizationFailed -> "NTP synchronization FAILED"
                else -> "NTP synchronization pending"
            }

            Chat.chat(
                "SBO(debug): not tracking item with creation older than 6 seconds. " +
                    "secondsPassedSinceCreation=$secondsPassedSinceCreation," +
                    "createdAt=$createdAt," +
                    "time=$timeStatus"
            )
        }
    }

    private fun trackWithPickuplog(itemId: String) {
        when (itemId) {
            "HILT_OF_REVELATIONS" -> DropAnnouncer.onRareDrop("Hilt of Revelations", showMessageOrTitle = Drops.hiltDropMessage,
                trackLootshare = false,
                magicFind = 0,
                actuallyRare = false // makes it show the chat message but not the title
            )
            "CROWN_OF_GREED" -> DropAnnouncer.onRareDrop("Crown of Greed", showMessageOrTitle = true,
                trackLootshare = false,
                magicFind = 0
            )
        }
    }

    fun trackWithPickuplogStackable(item: Item, amount: Int) {
        sleep (1000) {
            if (!dianaMobDiedRecently(3) && !gotLootShareRecently(3)) return@sleep
            if (item.itemId in otherDrops) {
                trackItem(item.itemId, amount)
                return@sleep
            }
        }
    }

    /**
     * Counts the drops of one sack message. Added and removed hold the amount per item name.
     * Auto compact turns 160 Ancient Claws into one Enchanted Ancient Claw inside the sack.
     * The same message then adds the Enchanted Ancient Claws and removes the claws.
     * Those Enchanted Ancient Claws are no drop. The tracked claws turn into them instead.
     * A sell from the sack only removes claws and changes nothing.
     */
    fun trackWithSacksMessage(added: Map<String, Int>, removed: Map<String, Int>) {
        if (!allowSackTracking) return
        val compacted = minOf(added[ENCHANTED_CLAW_NAME] ?: 0, (removed[CLAW_NAME] ?: 0) / CLAWS_PER_ENCHANTED)
        if (compacted > 0) compactClaws(compacted)
        if (!dianaMobDiedRecently(30)) return
        added.forEach { (itemName, amount) ->
            val item = itemName.replace("Ingot", "").trim()
            val dropped = if (item == ENCHANTED_CLAW_NAME) amount - compacted else amount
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
            Counters.compact(it, "ANCIENT_CLAW", "ENCHANTED_ANCIENT_CLAW", CLAWS_PER_ENCHANTED, enchanted)
        }
        saveTrackerData()
        DianaLoot.updateLines()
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
        RareMobs.countSpawn(mob)
        DataManager.save(DataManager::sboData)
        DataManager.save(DataManager::dianaStatsData)
    }

    internal fun trackMob(item: String) {
        if (isMobOnCooldown.getOrDefault(item, false)) return
        isMobOnCooldown[item] = true

        trackItem(item, 1)
        trackItem("TOTAL_MOBS", 1)
        RareMobs.countMob(1)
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
