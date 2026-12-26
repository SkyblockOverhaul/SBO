package net.sbo.mod.test

import com.google.gson.Gson
import net.sbo.mod.diana.DianaStats
import net.sbo.mod.diana.RareMobKillTime
import net.sbo.mod.general.PartyCommands
import net.sbo.mod.general.PartyCommands.ChatCommand
import net.sbo.mod.utils.data.configs.diana.DianaStatsData
import net.sbo.mod.utils.data.configs.sbo.SboData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PartyCommandsTest {
    private fun parse(line: String) = PartyCommands.commandRegex.find(line)?.let(PartyCommands::parseCommand)

    private fun record(data: SboData, mob: String, ms: Long) {
        val ns = ms * 1_000_000L
        RareMobKillTime.recordKillTime(data, mob, ns, RareMobKillTime.formatKillTime(ns))
    }

    @Test
    fun keepsExistingBestsWithoutCountingThemAsNewKills() {
        val gson = Gson()
        val data = gson.fromJson("""{"rareMobKillTimeBestsNs":{"Minos Inquisitor":2100000000}}""", SboData::class.java)
        assertEquals(
            "Personal bests: Minos Inquisitor: 2.1s (avg -) · Manticore: 0.0s (avg -) · King Minos: 0.0s (avg -) · Sphinx: 0.0s (avg -)",
            PartyCommands.personalBestsResponse(data)
        )
        record(data, "Minos Inquisitor", 3_000)
        val reloaded = gson.fromJson(gson.toJson(data), SboData::class.java)
        record(reloaded, "Minos Inquisitor", 5_000)
        assertTrue(PartyCommands.personalBestsResponse(reloaded).contains("Minos Inquisitor: 2.1s (avg 4.0s)"))
    }

    @Test
    fun averagesEachMobBeforeRoundingAndIncludesSlowerKillsAndTies() {
        val data = SboData()
        record(data, "Minos Inquisitor", 3_040)
        record(data, "Minos Inquisitor", 3_040)
        record(data, "Minos Inquisitor", 3_140)
        record(data, "Manticore", 5_000)
        record(data, "Manticore", 2_000)
        record(data, "King Minos", 6_700)
        record(data, "Sphinx", 2_100)
        assertEquals(3L, data.rareMobKillTimeTotals["Minos Inquisitor"]?.count)
        assertEquals(
            "Personal bests: Minos Inquisitor: 3.0s (avg 3.1s) · Manticore: 2.0s (avg 3.5s) · King Minos: 6.7s (avg 6.7s) · Sphinx: 2.1s (avg 2.1s)",
            PartyCommands.personalBestsResponse(data)
        )
    }

    @Test
    fun parsesCoopWithAndWithoutIronmanSymbol() {
        val line = "§bCo-op > §7♲ §b[MVP§d+§b] SleepingDino2§f: !since chim"
        val expected = ChatCommand("!since", "chim", "SleepingDino2", isCoop = true)
        assertEquals(expected, parse(line))
        assertEquals(expected, parse(line.replace("§7♲ ", "")))
        assertEquals(expected, parse("§bCo-op > §7♲ §7SleepingDino2§f: !since chim"))
        assertEquals(expected, parse("§bCo-op > §7SleepingDino2§f: !since chim"))
    }

    @Test
    fun usesTheChimeraCounterForCoopSince() {
        val command = requireNotNull(parse("§bCo-op > §7♲ §b[MVP§d+§b] SleepingDino2§f: !since chim"))
        val stats = DianaStatsData(inqsSinceChim = 42, inqsSinceLsChim = 7)
        assertEquals("Inqs since chim: 42", PartyCommands.sinceResponse(command.secondArg, stats))
    }

    @Test
    fun reportsBurrowsSinceBraided() {
        val command = requireNotNull(parse("§9Party §8> §7Steve§f: !since braided"))
        val stats = DianaStatsData(burrowsSinceBraided = 1234)
        assertEquals("Burrows since braided: 1234", PartyCommands.sinceResponse(command.secondArg, stats))
    }

    @Test
    fun keepsTargetAndChannelSeparate() {
        assertEquals(ChatCommand("!stats", "Alex", "Steve", true), parse("§bCo-op > §7Steve§f: !stats Alex"))
        assertEquals(ChatCommand("!stats", null, "Steve", false), parse("§9Party §8> §7Steve§f: !stats"))
        assertNull(parse("§2Guild > §7Steve§f: !since chim"))
        assertNull(parse("§bCo-op > §7Steve§f: !burrows extra"))
    }

    @Test
    fun limitsPartyActionsToPartyChat() {
        for (command in listOf("!warp", "!ptme", "!allinv", "!promote", "!demote", "!block Alex", "!unblock Alex")) {
            assertNull(parse("§bCo-op > §7Steve§f: $command"))
            assertEquals(false, parse("§9Party §8> §7Steve§f: $command")?.isCoop)
        }
    }

    @Test
    fun preservesChannelAndSenderWhenExpandingStats() {
        for (header in listOf("§bCo-op > §7♲ §b[MVP§d+§b] SleepingDino2§f:", "§9Party §8> §7Steve§f:")) {
            val matcher = DianaStats.STATS_PATTERN_TWO.matcher("$header Pt:1h-Pr:1m/1m/h-B:500/500-M:100/100-")
            assertTrue(matcher.matches())
            assertEquals(header, matcher.group(1))
            assertEquals("1h", matcher.group(2))
        }
    }
}
