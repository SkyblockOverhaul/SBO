package net.sbo.mod.test

import net.minecraft.network.chat.ClickEvent
import net.sbo.mod.diana.RareMob
import net.sbo.mod.qol.ModConflictsWarning.Conflict
import net.sbo.mod.qol.ModConflictsWarning.DianaFeatures
import net.sbo.mod.qol.ModConflictsWarning.createWarning
import net.sbo.mod.qol.ModConflictsWarning.readSkyHanni
import net.sbo.mod.qol.ModConflictsWarning.readSkysoft
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class ModConflictsWarningTest {
    private val valid = """{"event":{"diana":{"guessFromArrow":true,"rareMobsSharing":{"enabled":true}}}}"""
    private val skyHanni = setOf(Conflict.GUESS, Conflict.SHARING)
    private val features = DianaFeatures(
        burrows = true,
        burrowWarps = true,
        mobWarps = true,
        shared = setOf(RareMob.INQ),
        received = setOf(RareMob.KING),
        lootshareDisplay = true,
        lootshareMessage = true,
        partyCommands = true,
        sphinx = true,
        profit = true
    )
    private val profit = """"loot":{"profitTrackers":{"mythologicalRitual":{"enabled":true}}}"""
    private val skysoft = """{
        "events":{"diana":{
            "burrowHelper":{"enabled":true},
            "quickWarps":{"enabled":true},
            "rareMobSharing":{"enabled":true},
            "lootshare":{"enabled":true},
            "partyCommands":{"enabled":true},
            "sphinxHelper":{"enabled":true}
        }},
        $profit
    }"""

    private fun conflicts(config: String, local: DianaFeatures = features) =
        readSkysoft(true, { config }, { error(it) }) { local }

    private fun diana(settings: String) = """{"events":{"diana":{$settings}}}"""

    @Test
    fun `absent SkyHanni never reads leftover files`() {
        for (contents in listOf(valid, valid.dropLast(1))) {
            var reads = 0
            val result = readSkyHanni(false, {
                reads++
                contents
            }) { error(it) }
            assertTrue(result.isEmpty())
            assertEquals(0, reads)
        }
        assertEquals(skyHanni, readSkyHanni(true, { valid }) { error(it) })
    }

    @Test
    fun `broken files are skipped without leaking contents or exception text`() {
        val failures = listOf<() -> String>(
            { """{"secret":""" },
            { """["secret"]""" },
            { """{"event":{"diana":["secret"]}}""" },
            { throw IOException("secret") }
        )
        for (read in failures) {
            val diagnostics = mutableListOf<String>()
            assertTrue(readSkyHanni(true, read, diagnostics::add).isEmpty())
            assertTrue(diagnostics.single().isNotBlank())
            assertFalse(diagnostics.single().contains("secret"))
        }
    }

    @Test
    fun `invalid leaves do not disable independent warnings`() {
        val diagnostics = mutableListOf<String>()
        val badGuess = """{"event":{"diana":{"guess":[],"rareMobsSharing":{"enabled":true}}}}"""
        val badSharing = """{"event":{"diana":{"guess":true,"rareMobsSharing":{"enabled":{}}}}}"""
        assertEquals(setOf(Conflict.SHARING), readSkyHanni(true, { badGuess }, diagnostics::add))
        assertEquals(setOf(Conflict.GUESS), readSkyHanni(true, { badSharing }, diagnostics::add))
        val stringFlag = """{"event":{"diana":{"guess":"true"}}}"""
        assertTrue(readSkyHanni(true, { stringFlag }, diagnostics::add).isEmpty())
        assertEquals(3, diagnostics.size)
    }

    @Test
    fun `reconstructing a dismissed warning keeps its own suppression and settings link`() {
        for (conflict in Conflict.entries) {
            val warning = requireNotNull(createWarning(conflict, emptySet()))
            assertEquals(ClickEvent.RunCommand(conflict.command), warning.siblings.single().style.clickEvent)
            val dismissed = setOf(warning.string)
            assertNull(createWarning(conflict, dismissed))
            assertNull(createWarning(conflict, setOf(conflict.message)))
            for (other in Conflict.entries.filter { it != conflict }) {
                assertNotNull(createWarning(other, dismissed))
            }
        }
    }

    @Test
    fun `Skysoft only warns for enabled counterparts and keeps SkyHanni links independent`() {
        val expected = mapOf(
            Conflict.BURROWS to "Burrow Helper",
            Conflict.WARPS to "Quick Warps",
            Conflict.RARE_MOBS to "Rare Mob Sharing",
            Conflict.LOOTSHARE to "Lootshare Helper",
            Conflict.PARTY_COMMANDS to "Party Commands",
            Conflict.SPHINX to "Sphinx Helper",
            Conflict.PROFIT to "Mythological Ritual"
        )
        assertEquals(expected.keys, conflicts(skysoft))
        expected.forEach { (conflict, name) -> assertEquals("/skysoft $name", conflict.command) }
        assertEquals("/sh Guess Next Burrow", Conflict.GUESS.command)
        assertEquals("/sh Rare Diana Mob Waypoint", Conflict.SHARING.command)
        assertEquals(setOf(Conflict.PROFIT), conflicts("{$profit}"))
        assertTrue(conflicts(skysoft.replace("true", "false")).isEmpty())
        assertTrue(conflicts(diana(""""showPartyMessages":true,"lobbyCompromised":{"enabled":true}""")).isEmpty())
        val disabled = features.copy(
            burrows = false, shared = emptySet(), received = emptySet(), lootshareDisplay = false,
            lootshareMessage = false, partyCommands = false, sphinx = false, profit = false
        )
        assertTrue(conflicts(skysoft, disabled).isEmpty())
        assertEquals(expected.keys - Conflict.WARPS, conflicts(skysoft, features.copy(burrowWarps = false, mobWarps = false)))
    }

    @Test
    fun `Skysoft sends and receives must overlap in direction and mob and warps need a shared target`() {
        val warps = """"quickWarps":{"enabled":true}"""
        fun sharing(options: String) = diana("""$warps,"rareMobSharing":{"enabled":true,"settings":{$options}}""")
        assertTrue(conflicts(diana(warps)).isEmpty())
        assertTrue(conflicts(sharing(""""sharedRareMobs":["KING_MINOS"],"receivedRareMobs":["MINOS_INQUISITOR"]""")).isEmpty())
        assertTrue(conflicts(sharing(""""shareMobs":false,"receivedRareMobs":[]""")).isEmpty())
        assertEquals(setOf(Conflict.RARE_MOBS), conflicts(sharing(""""sharedRareMobs":["MINOS_INQUISITOR"],"receivedRareMobs":[]""")))
        assertEquals(setOf(Conflict.RARE_MOBS, Conflict.WARPS), conflicts(sharing(""""shareMobs":false,"receivedRareMobs":["KING_MINOS"]""")))
        val burrows = """"burrowHelper":{"enabled":true}"""
        assertEquals(setOf(Conflict.BURROWS, Conflict.WARPS), conflicts(diana("$burrows,$warps")))
        assertEquals(setOf(Conflict.BURROWS), conflicts(diana("""$burrows,"quickWarps":{"enabled":true,"settings":{"warps":[]}}""")))
    }

    @Test
    fun `muted lootshare announcements and empty party command selections do not duplicate replies`() {
        val muted = diana("""
            "lootshare":{"enabled":true,"settings":{"shareSecuredMessage":false}},
            "partyCommands":{"enabled":true,"settings":{"commands":[]}}
        """)
        assertEquals(setOf(Conflict.LOOTSHARE), conflicts(muted))
        val messagesOnly = features.copy(lootshareDisplay = false)
        assertTrue(conflicts(muted, messagesOnly).isEmpty())
        assertEquals(setOf(Conflict.LOOTSHARE), conflicts(muted.replace("false", "true"), messagesOnly))
        assertEquals(setOf(Conflict.PARTY_COMMANDS), conflicts(muted.replace("[]", """["BURROWS"]"""), messagesOnly))
    }

    @Test
    fun `absent or invalid Skysoft does not expose config or suppress independent features`() {
        assertTrue(readSkysoft(false, { error("Unexpected read") }, { error(it) }) { error("Unexpected settings") }.isEmpty())
        assertTrue(conflicts("{}").isEmpty())
        val failures = listOf<() -> String>({ throw IOException("secret") }, { """{"secret":""" }, { "[]" })
        for (read in failures) {
            val diagnostics = mutableListOf<String>()
            assertTrue(readSkysoft(true, read, diagnostics::add) { features }.isEmpty())
            assertFalse(diagnostics.single().contains("secret"))
        }
        val broken = """{"events":{"diana":{"sphinxHelper":{"enabled":[]},"burrowHelper":{"enabled":"true"}}},$profit}"""
        val warnings = mutableListOf<String>()
        assertEquals(setOf(Conflict.PROFIT), readSkysoft(true, { broken }, warnings::add) { features })
        assertEquals(2, warnings.size)
        assertEquals(setOf(Conflict.PROFIT), conflicts("""{"events":{"diana":[]},$profit}"""))
    }
}
