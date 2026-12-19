package net.sbo.mod.test

import net.minecraft.network.chat.ClickEvent
import net.sbo.mod.qol.ModConflictsWarning.Conflict
import net.sbo.mod.qol.ModConflictsWarning.createWarning
import net.sbo.mod.qol.ModConflictsWarning.readSkyHanni
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class ModConflictsWarningTest {
    private val valid = """{"event":{"diana":{"guessFromArrow":true,"rareMobsSharing":{"enabled":true}}}}"""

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
        assertEquals(Conflict.entries.toSet(), readSkyHanni(true, { valid }) { error(it) })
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
            assertNotNull(createWarning(Conflict.entries.single { it != conflict }, dismissed))
        }
    }
}
