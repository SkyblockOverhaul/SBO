package net.sbo.mod.general

import net.sbo.mod.SBO
import net.sbo.mod.diana.DianaStats
import net.sbo.mod.overlays.DianaLoot
import net.sbo.mod.partyfinder.PartyFinderManager
import net.sbo.mod.partyfinder.StatReporter
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.settings.categories.ChatSettings
import net.sbo.mod.diana.DianaRates.calcPercentOne
import net.sbo.mod.utils.data.DataManager.dianaStatsData
import net.sbo.mod.utils.math.NumberUtil.formatNumber
import net.sbo.mod.utils.time.TimeUtil.formatTime
import net.sbo.mod.utils.TextUtil.getPlayerName
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.SboTimerManager
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.DataManager.dianaTrackerMayorData
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.game.ServerStats
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.*
import net.sbo.mod.diana.DianaRates
import net.sbo.mod.diana.RareMob
import net.sbo.mod.utils.TextUtil
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.time.TimeUtil

@SboModule
object PartyCommands {
    // How to add a new party command:
    //   PartyCommand(listOf("!alias"), { settings.dianaPartyCommands }) { "Response" }
    //   PartyCommand(listOf("!alias1", "!alias2"), { settings.someSetting }) {
    //       val count = dianaTrackerMayor.items.SOME_ITEM
    //       "Your message: $count"
    //   }
    // For count+percent: use fmt("Label", count, "ITEM_KEY", "MOB_KEY")

    private val commandRegex = Regex("^§9[^§]+ §[0-9a-fk-or]> (.*?)§[0-9a-fk-or]*: ?(.*)$")
    private val commandSeparator = Regex("\\s+")

    val settings = ChatSettings

    private val carrot = listOf(
        "As I see it, Carrot",
        "It is Carrot",
        "It is decidedly Carrot",
        "Most likely Carrot",
        "Outlook Carrot",
        "Signs point to Carrot",
        "Without a Carrot",
        "Yes - Carrot",
        "Carrot - definitely",
        "You may rely on Carrot",
        "Ask Carrot later",
        "Carrot predict now",
        "Concentrate and ask Carrot ",
        "Don't count on it - Carrot 2024",
        "My reply is Carrot",
        "My sources say Carrot",
        "Outlook not so Carrot",
        "Very Carrot"
    )

    fun init() {
        registerPartyChatListeners()
        partyCommands()
    }

    private fun partyCommands() {
        Register.command("sbopartycommands", "sbopcom") {
            help()
        }
    }

    private val helpCommands = listOf(
        "!chim", "!chimls", "!stick", "!relic", "!dye", "!feathers",
        "!shelmet", "!remedies", "!plushie", "!claws", "!crown", "!souvenir", "!myth",
        "!kingshard", "!sphinxshard", "!minotaurshard", "!cretanshard", "!harpyshard",
        "!profit", "!playtime", "!mobs", "!burrows", "!mf",
        "!stats <playername>",
        "!since (chim, chimls, relic, stick, inq, king, manti, core, corels, stinger, stingerls, wool, woolls, sphinx, food, foodls, looting, lootingls)"
    )

    private fun help() {
        Chat.chat("§6[SBO] §eDiana party commands:")
        helpCommands.forEach {
            Chat.chat("§7> §a$it")
        }
    }

    private data class PartyCommand(
        val aliases: List<String>,
        val isEnabled: () -> Boolean,
        val execute: () -> String
    )

    private val dianaCommands = listOf(
        PartyCommand(listOf("!chim", "!chimera", "!chims", "!chimeras", "!book", "!books"), { settings.dianaPartyCommands }) {
            fmt("Chimera", dianaTrackerMayorData.items.CHIMERA, dianaTrackerMayorData.mobs.MINOS_INQUISITOR) + " +${dianaTrackerMayorData.items.CHIMERA_LS} LS"
        },
        PartyCommand(listOf("!inqsls", "!inquisitorls", "!inquisls", "!lsinq", "!lsinqs", "!lsinquisitor", "!lsinquis"), { settings.dianaPartyCommands }) {
            "Inquisitor LS: ${dianaTrackerMayorData.mobs.MINOS_INQUISITOR_LS}"
        },
        PartyCommand(listOf("!inq", "!inqs", "!inquisitor", "!inquis"), { settings.dianaPartyCommands }) {
            fmt("Inquisitor", dianaTrackerMayorData.mobs.MINOS_INQUISITOR, dianaTrackerMayorData.mobs.TOTAL_MOBS)
        },
        PartyCommand(listOf("!kingls", "!kingsls"), { settings.dianaPartyCommands }) {
            "King LS: ${dianaTrackerMayorData.mobs.KING_MINOS_LS}"
        },
        PartyCommand(listOf("!king", "!kings"), { settings.dianaPartyCommands }) {
            fmt("King", dianaTrackerMayorData.mobs.KING_MINOS, dianaTrackerMayorData.mobs.TOTAL_MOBS)
        },
        PartyCommand(listOf("!sphinxls", "!sphinxsls"), { settings.dianaPartyCommands }) {
            "Sphinx LS: ${dianaTrackerMayorData.mobs.SPHINX_LS}"
        },
        PartyCommand(listOf("!sphinx", "!sphinxs"), { settings.dianaPartyCommands }) {
            fmt("Sphinx", dianaTrackerMayorData.mobs.SPHINX, dianaTrackerMayorData.mobs.TOTAL_MOBS)
        },
        PartyCommand(listOf("!mantils", "!mantisls"), { settings.dianaPartyCommands }) {
            "Manticore LS: ${dianaTrackerMayorData.mobs.MANTICORE_LS}"
        },
        PartyCommand(listOf("!manti", "!mantis"), { settings.dianaPartyCommands }) {
            fmt("Manticore", dianaTrackerMayorData.mobs.MANTICORE, dianaTrackerMayorData.mobs.TOTAL_MOBS)
        },
        PartyCommand(listOf("!dye", "!dyes"), { settings.dianaPartyCommands }) {
            fmt("Dye", dianaTrackerMayorData.items.MYTHOLOGICAL_DYE, dianaTrackerMayorData.mobs.TOTAL_MOBS)
        },
        PartyCommand(listOf("!burrows", "!burrow"), { settings.dianaPartyCommands }) {
            val burrows = dianaTrackerMayorData.items.TOTAL_BURROWS
            val perHr = DianaRates.getBurrowsPerHr(dianaTrackerMayorData, SboTimerManager.timerMayor)
            val partyFinder = StatReporter.partyFinderText?.let { " | Verified: $it" }.orEmpty()
            "Burrows: ${formatNumber(burrows, withCommas = true)} ($perHr/h)$partyFinder"
        },
        PartyCommand(listOf("!relic", "!relics"), { settings.dianaPartyCommands }) {
            fmt("Relics", dianaTrackerMayorData.items.MINOS_RELIC, dianaTrackerMayorData.mobs.MINOS_CHAMPION)
        },
        PartyCommand(listOf("!chimls", "!chimerals", "!bookls", "!lschim", "!lsbook", "!lootsharechim", "!lschimera"), { settings.dianaPartyCommands }) {
            fmt("Chimera LS", dianaTrackerMayorData.items.CHIMERA_LS, dianaTrackerMayorData.mobs.MINOS_INQUISITOR_LS)
        },
        PartyCommand(listOf("!core", "!manticore"), { settings.dianaPartyCommands }) {
            fmt("Cores", dianaTrackerMayorData.items.MANTI_CORE, dianaTrackerMayorData.mobs.MANTICORE)
        },
        PartyCommand(listOf("!corels", "!manticorels", "!lscore", "!lsmanticore"), { settings.dianaPartyCommands }) {
            fmt("Core LS", dianaTrackerMayorData.items.MANTI_CORE_LS, dianaTrackerMayorData.mobs.MANTICORE_LS)
        },
        PartyCommand(listOf("!stinger", "!fatefulstinger"), { settings.dianaPartyCommands }) {
            fmt("Stingers", dianaTrackerMayorData.items.FATEFUL_STINGER, dianaTrackerMayorData.mobs.MANTICORE)
        },
        PartyCommand(listOf("!stingerls", "!fatefulstingerls", "!lsstinger", "!lsfatefulstinger"), { settings.dianaPartyCommands }) {
            fmt("Stinger LS", dianaTrackerMayorData.items.FATEFUL_STINGER_LS, dianaTrackerMayorData.mobs.MANTICORE_LS)
        },
        PartyCommand(listOf("!wool", "!shimmering", "!shimmeringwool"), { settings.dianaPartyCommands }) {
            fmt("Wool", dianaTrackerMayorData.items.SHIMMERING_WOOL, dianaTrackerMayorData.mobs.KING_MINOS)
        },
        PartyCommand(listOf("!woolls", "!shimmeringwoolls", "!lsshimmering", "!lsshimmeringwool"), { settings.dianaPartyCommands }) {
            fmt("Wool LS", dianaTrackerMayorData.items.SHIMMERING_WOOL_LS, dianaTrackerMayorData.mobs.KING_MINOS_LS)
        },
        PartyCommand(listOf("!food", "!brainfood", "!brain"), { settings.dianaPartyCommands }) {
            fmt("Brain Food", dianaTrackerMayorData.items.BRAIN_FOOD, dianaTrackerMayorData.mobs.SPHINX)
        },
        PartyCommand(listOf("!foodls", "!brainfoodls", "!lsbrainfood", "!lsbrain"), { settings.dianaPartyCommands }) {
            fmt("Brain Food LS", dianaTrackerMayorData.items.BRAIN_FOOD_LS, dianaTrackerMayorData.mobs.SPHINX_LS)
        },
        PartyCommand(listOf("!looting", "!looting7", "!loot7"), { settings.dianaPartyCommands }) {
            fmt("Looting 7", dianaTrackerMayorData.items.LOOTING_7, dianaTrackerMayorData.mobs.SPHINX)
        },
        PartyCommand(listOf("!lootingls", "!looting7ls", "!lslooting", "!lsloot7"), { settings.dianaPartyCommands }) {
            fmt("Looting 7 LS", dianaTrackerMayorData.items.LOOTING_7_LS, dianaTrackerMayorData.mobs.SPHINX_LS)
        },
        PartyCommand(listOf("!braided", "!braideds"), { settings.dianaPartyCommands }) {
            fmt("Braided feathers", dianaTrackerMayorData.items.BRAIDED_GRIFFIN_FEATHER, dianaTrackerMayorData.mobs.TOTAL_MOBS)
        },
        PartyCommand(listOf("!kingshard", "!kingshards"), { settings.dianaPartyCommands }) {
            fmt("King Shards", dianaTrackerMayorData.items.KING_MINOS_SHARD, dianaTrackerMayorData.mobs.KING_MINOS)
        },
        PartyCommand(listOf("!sphinxshard", "!sphinxshards"), { settings.dianaPartyCommands }) {
            fmt("Sphinx Shards", dianaTrackerMayorData.items.SPHINX_SHARD, dianaTrackerMayorData.mobs.SPHINX)
        },
        PartyCommand(listOf("!minotaurshard", "!minotaurshards", "!mtshard", "!mtshards"), { settings.dianaPartyCommands }) {
            fmt("Minotaur Shards", dianaTrackerMayorData.items.MINOTAUR_SHARD, dianaTrackerMayorData.mobs.MINOTAUR)
        },
        PartyCommand(listOf("!cretanshard", "!cretanshards", "!certanshard", "!certanshards", "!bullshard", "!bullshards"), { settings.dianaPartyCommands }) {
            fmt("Cretan Shards", dianaTrackerMayorData.items.CRETAN_BULL_SHARD, dianaTrackerMayorData.mobs.CRETAN_BULL)
        },
        PartyCommand(listOf("!harpyshard", "!harpyshards"), { settings.dianaPartyCommands }) {
            fmt("Harpy Shards", dianaTrackerMayorData.items.HARPY_SHARD, dianaTrackerMayorData.mobs.HARPY)
        },
        PartyCommand(listOf("!shelmet", "!shelmets", "!dwarf", "!turtle", "!dwarfturtleshelmet"), { settings.dianaPartyCommands }) {
            "Shelmets: ${dianaTrackerMayorData.items.DWARF_TURTLE_SHELMET}"
        },
        PartyCommand(listOf("!remedies", "!remedy", "!antiqueremedies"), { settings.dianaPartyCommands }) {
            "Antique Remedies: ${dianaTrackerMayorData.items.ANTIQUE_REMEDIES}"
        },
        PartyCommand(listOf("!plushie", "!plushies", "!tiger", "!crochettigerplushie"), { settings.dianaPartyCommands }) {
            "Tiger Plushies: ${dianaTrackerMayorData.items.CROCHET_TIGER_PLUSHIE}"
        },
        PartyCommand(listOf("!claws", "!claw", "!ancientclaw", "!ancientclaws"), { settings.dianaPartyCommands }) {
            "Ancient Claws: ${dianaTrackerMayorData.items.ANCIENT_CLAW} | Enchanted: ${dianaTrackerMayorData.items.ENCHANTED_ANCIENT_CLAW}"
        },
        PartyCommand(listOf("!egold", "!enchantedgold"), { settings.dianaPartyCommands }) {
            "Enchanted Gold: ${dianaTrackerMayorData.items.ENCHANTED_GOLD}"
        },
        PartyCommand(listOf("!crown", "!crowns", "!crownofgreed"), { settings.dianaPartyCommands }) {
            "Crowns of Greed: ${dianaTrackerMayorData.items.CROWN_OF_GREED}"
        },
        PartyCommand(listOf("!souvenir", "!souvenirs", "!washedupsouvenir"), { settings.dianaPartyCommands }) {
            "Washed-up Souvenirs: ${dianaTrackerMayorData.items.WASHED_UP_SOUVENIR}"
        },
        PartyCommand(listOf("!myth", "!mythfish", "!myththefish"), { settings.dianaPartyCommands }) {
            fmt("Myth the Fish", dianaTrackerMayorData.items.MYTH_THE_FISH, dianaTrackerMayorData.mobs.SPHINX)
        },
        PartyCommand(listOf("!mythofrag", "!frags"), { settings.dianaPartyCommands }) {
            "Mytho Frags: ${dianaTrackerMayorData.items.MYTHOS_FRAGMENT}"
        },
        PartyCommand(listOf("!urns", "!urn", "!cretanurn"), { settings.dianaPartyCommands }) {
            fmt("Urns", dianaTrackerMayorData.items.CRETAN_URN, dianaTrackerMayorData.mobs.CRETAN_BULL)
        },
        PartyCommand(listOf("!hilt", "!hiltofrevelations"), { settings.dianaPartyCommands }) {
            fmt("Hilts", dianaTrackerMayorData.items.HILT_OF_REVELATIONS, dianaTrackerMayorData.mobs.MINOS_HUNTER)
        },
        PartyCommand(listOf("!sticks", "!stick"), { settings.dianaPartyCommands }) {
            fmt("Sticks", dianaTrackerMayorData.items.DAEDALUS_STICK, dianaTrackerMayorData.mobs.MINOTAUR)
        },
        PartyCommand(listOf("!feathers", "!feather"), { settings.dianaPartyCommands }) {
            "Feathers: ${dianaTrackerMayorData.items.GRIFFIN_FEATHER}"
        },
        PartyCommand(listOf("!coins", "!coin"), { settings.dianaPartyCommands }) {
            "Coins: ${formatNumber(dianaTrackerMayorData.items.COINS, withCommas = true)}"
        },
        PartyCommand(listOf("!mobs", "!mob"), { settings.dianaPartyCommands }) {
            val totalMobs = dianaTrackerMayorData.mobs.TOTAL_MOBS
            val perHr = DianaRates.getMobsPerHr(dianaTrackerMayorData, SboTimerManager.timerMayor)
            "Mobs: $totalMobs ($perHr/h)"
        },
        PartyCommand(listOf("!mf", "!magicfind"), { settings.dianaPartyCommands }) {
            "Wool (${dianaStatsData.highestWoolMagicFind}% ✯) Manticore (${dianaStatsData.highestCoreMagicFind}% ✯) Stinger (${dianaStatsData.highestStingerMagicFind}% ✯) Chim (${dianaStatsData.highestChimMagicFind}% ✯) Relic (${dianaStatsData.highestRelicMagicFind}% ✯) Food (${dianaStatsData.highestFoodMagicFind}% ✯) Stick (${dianaStatsData.highestStickMagicFind}% ✯)"
        },
        PartyCommand(listOf("!playtime"), { settings.dianaPartyCommands }) {
            "Playtime: ${formatTime(dianaTrackerMayorData.items.TIME)}"
        },
        PartyCommand(listOf("!profits", "!profit"), { settings.dianaPartyCommands }) {
            val tracker = dianaTrackerMayorData
            val profit = DianaLoot.shownProfit(tracker)
            val offerType = if (Trackers.npcOnlyPrices) "NPC Sell" else Trackers.bazaarSettingDiana.name
            val profitHour = DianaLoot.profitPerHour(tracker, profit)
            "Profit: ${formatNumber(profit)} (${TextUtil.toTitleCase(offerType)}) ${formatNumber(profitHour)}/h"
        },
        PartyCommand(listOf("!pb", "!pbs", "!personalbest", "personalbests"), { settings.dianaPartyCommands }) {
            val data = DataManager.sboData
            "Personal bests: " + RareMob.entries.joinToString(" · ") { mob ->
                data.rareMobKillTimeBestsNs[mob.display]?.let {
                    "${mob.display}: ${formatTime(it / 1_000_000L, decimalSeconds = true)}"
                } ?: "${mob.display}: 0.0s"
            }
        },
    )

    private val commandMap: Map<String, PartyCommand> by lazy {
        dianaCommands.flatMap { cmd -> cmd.aliases.map { it to cmd } }.toMap()
    }

    private fun fmt(label: String, count: Int, denominator: Int): String {
        var percent = calcPercentOne(count, denominator)
        if (count > 0 && denominator > 0 && percent.toDoubleOrNull() == 0.0) {
            val value = count.toDouble() / denominator * 100
            var decimals = 3
            do {
                val format = DecimalFormat("0.${"0".repeat(decimals)}", DecimalFormatSymbols.getInstance(Locale.US)).apply {
                    roundingMode = java.math.RoundingMode.HALF_UP
                }
                percent = format.format(value)
                decimals++
            } while (percent.toDoubleOrNull() == 0.0)
        }
        return "$label: $count ($percent%)"
    }

    private fun registerPartyChatListeners() {
        DianaStats.registerReplaceStatsMessage()
        Register.onChatMessage(commandRegex) { _, matchResult ->
            val unformattedPlayerName = matchResult.groupValues[1]
            val fullMessage = matchResult.groupValues[2]
            val messageParts = fullMessage.trim().split(commandSeparator)
            val command = messageParts.getOrNull(0)?.lowercase()?.removeFormatting() ?: return@onChatMessage
            val secondArg = messageParts.getOrNull(1)
            val playerName = getPlayerName(unformattedPlayerName)
            val user = Player.getName() ?: return@onChatMessage

            val commandsWithArgs = setOf("!since", "!demote", "!promote", "!ptme", "!transfer", "!stats", "!totalstats", "!sessionstats", "!sessionstat", "!block", "!unblock")
            if (messageParts.size > 1 && command !in commandsWithArgs) return@onChatMessage

            when (command) {
                "!w", "!warp" -> if (settings.warpCommand) sendCommand("p warp")
                "!allinv", "!allinvite" -> if (settings.allinviteCommand) sendCommand("p setting allinvite")
                // Names from party chat end up in /p commands
                "!ptme", "!transfer" -> if (settings.transferCommand && TextUtil.isPlayerName(playerName)) sendCommand("p transfer $playerName")
                "!demote" -> (secondArg ?: playerName).let { name ->
                    if (settings.moteCommand && TextUtil.isPlayerName(name)) sendCommand("p demote $name")
                }
                "!promote" -> (secondArg ?: playerName).let { name ->
                    if (settings.moteCommand && TextUtil.isPlayerName(name)) sendCommand("p promote $name")
                }
                "!c", "!carrot" -> if (settings.carrotCommand) sendResponse(carrot.random())
                "!time" -> if (settings.timeCommand) sendResponse(SimpleDateFormat("HH:mm:ss").format(Date()))
                "!tps" -> if (settings.tpsCommand) sendResponse(ServerStats.getTpsString())
                "!q" -> if (PartyFinderManager.isLeader) {
                    sendResponse(if (PartyFinderManager.inQueue) "Party is in queue." else "Party is not in queue.")
                }
                "!stats", "!stat" -> if (settings.dianaPartyCommands && secondArg.equals(user, ignoreCase = true)) {
                    DianaStats.sendPlayerStats()
                }
                "!totalstats", "!totalstat" -> if (settings.dianaPartyCommands && secondArg.equals(user, ignoreCase = true)) {
                    DianaStats.sendPlayerStats(total = true)
                }
                "!sessionstats", "!sessionstat" -> if (settings.dianaPartyCommands && secondArg.equals(user, ignoreCase = true)) {
                    DianaStats.sendPlayerStats(null)
                }
                "!version" -> sendResponse("SBO version: ${SBO.version} | Minecraft version: ${SBO.mcVersion}")
                "!help" -> if (settings.dianaPartyCommands) {
                    help()
                }
                "!since" -> handleSinceCommand(secondArg)
                "!block" -> if (settings.blockUser && secondArg != null) Chat.command("block add $secondArg")
                "!unblock" -> if (settings.blockUser && secondArg != null) Chat.command("block remove $secondArg")
                else -> commandMap[command]?.let { cmd ->
                    if (cmd.isEnabled()) sendResponse(cmd.execute())
                }
            }
        }
    }

    private fun handleSinceCommand(secondArg: String?) {
        val response = when (secondArg?.lowercase()) {
            "chimera", "chim", "chims", "chimeras", "book", "books" -> "Inqs since chim: ${dianaStatsData.inqsSinceChim}"
            "stick", "sticks" -> "Minos since stick: ${dianaStatsData.minotaursSinceStick}"
            "relic", "relics" -> "Champs since relic: ${dianaStatsData.champsSinceRelic}"
            "inq", "inqs", "inquisitor", "inquisitors", "inquis" -> "Mobs since inq: ${dianaStatsData.mobsSinceInq}"
            "lschim", "chimls", "lschimera", "chimerals", "lsbook", "bookls", "lootsharechim" -> "Inqs since lootshare chim: ${dianaStatsData.inqsSinceLsChim}"
            "kings", "king" -> "Mobs since king: ${dianaStatsData.mobsSinceKing}"
            "manti" -> "Mobs since manti: ${dianaStatsData.mobsSinceManti}"
            "core", "cores" -> "Mantis since core: ${dianaStatsData.mantiSinceCore}"
            "wool", "wools" -> "Kings since wool: ${dianaStatsData.kingSinceWool}"
            "corels", "lscore" -> "Mantis since lootshare core: ${dianaStatsData.mantiSinceLsCore}"
            "woolls", "lswool" -> "Kings since lootshare wool: ${dianaStatsData.kingSinceLsWool}"
            "looting", "looting7", "loot7" -> "Sphinx since looting 7: ${dianaStatsData.sphinxSinceLooting}"
            "lootingls", "lslooting", "looting7ls" -> "Sphinx since lootshare looting 7: ${dianaStatsData.sphinxSinceLsLooting}"
            "sphinx", "sphinxs" -> "Mobs since sphinx: ${dianaStatsData.mobsSinceSphinx}"
            "food", "brainfood", "brain" -> "Sphinx since brain food: ${dianaStatsData.sphinxSinceFood}"
            "foodls", "brainfoodls", "lsfood", "lsbrainfood", "lsbrain" -> "Sphinx since lootshare brain food: ${dianaStatsData.sphinxSinceLsFood}"
            "stinger", "stingers", "fatefulstinger" -> "Mantis since stinger: ${dianaStatsData.mantiSinceStinger}"
            "stingerls", "lsstinger", "fatefulstingerls", "lsfatefulstinger" -> "Mantis since lootshare stinger: ${dianaStatsData.mantiSinceLsStinger}"
            else -> return
        }
        sendResponse(response)
    }

    private fun sendCommand(cmd: String) = Chat.command(cmd)
    private fun sendResponse(msg: String) {
        Chat.pc("[SBO] $msg")
    }
}
