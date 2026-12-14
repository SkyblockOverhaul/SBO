package net.sbo.mod.test

import net.sbo.mod.diana.DianaStats
import net.sbo.mod.general.PartyCommands
import net.sbo.mod.general.PartyCommands.ChatCommand
import net.sbo.mod.utils.data.configs.diana.DianaStatsData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PartyCommandsTest {
    private fun parse(line: String) = PartyCommands.commandRegex.find(line)?.let(PartyCommands::parseCommand)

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
