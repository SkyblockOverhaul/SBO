package net.sbo.mod.test

import net.sbo.mod.diana.guide.ProfileWrites
import net.sbo.mod.utils.data.FileAccessWarnings
import net.sbo.mod.utils.data.LocalStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.Path

class LocalStoreTest {
    private val warnings = FileAccessWarnings()

    @Test
    fun `a denied background save warns once and can still be retried`(@TempDir gameDir: Path) {
        val file = gameDir.resolve("pets.json")
        val store = LocalStore(file, warnings)
        var denied = true
        ProfileWrites { target, key, text ->
            if (denied) {
                denied = false
                throw AccessDeniedException(file.toString())
            }
            target.writeProfile(key, text)
        }.use { it.save(store, "profile", "1") }

        assertEquals("1", store["profile"])
        val warning = requireNotNull(warnings.nextMessage(gameDir))
        assertTrue(warning.contains("pets.json"))
        assertNull(warnings.nextMessage(gameDir))
    }

    @Test
    fun `denied key reads and updates queue one actionable warning and preserve the original`(@TempDir gameDir: Path) {
        val folder = Files.createDirectory(gameDir.resolve(".sbo"))
        val original = """{"other":"keep"}"""
        val file = Files.writeString(folder.resolve("sbo-auth.json"), original)
        var denied = true
        val store = LocalStore(file, warnings) {
            if (denied) throw AccessDeniedException(it.toString())
            Files.readString(it)
        }

        repeat(3) { assertNull(store["other"]) }
        assertFalse(store.update("me", "new"))
        assertEquals(original, Files.readString(file))
        val warning = requireNotNull(warnings.nextMessage(gameDir))
        assertTrue(warning.contains(gameDir.relativize(file).toString()))
        assertTrue(warning.contains("Cloud Sync"))
        assertTrue(warning.contains("read and write"))
        assertFalse(warning.contains(gameDir.toString()))
        assertNull(warnings.nextMessage(gameDir))

        denied = false
        assertEquals("keep", store["other"])
        assertTrue(store.update("me", "new"))
        assertEquals(mapOf("other" to "keep", "me" to "new"), LocalStore(file).readSnapshot())
    }
}
