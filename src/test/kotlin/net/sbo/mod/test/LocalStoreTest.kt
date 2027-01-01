package net.sbo.mod.test

import net.sbo.mod.diana.guide.ProfileWrites
import net.sbo.mod.utils.data.FileAccessWarnings
import net.sbo.mod.utils.data.LocalStore
import net.sbo.mod.utils.data.retryFileAccess
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path

class LocalStoreTest {
    private val logged = mutableListOf<AccessDeniedException>()
    private val warnings = FileAccessWarnings { _, error -> logged.add(error) }

    @Test
    fun `a brief lock during a background save does not warn`(@TempDir gameDir: Path) {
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
        assertTrue(logged.isEmpty())
        assertNull(warnings.nextMessage(gameDir))
    }

    @Test
    fun `a read that succeeds on the fifth attempt does not warn`(@TempDir gameDir: Path) {
        val file = Files.writeString(gameDir.resolve("pets.json"), """{"key":"value"}""")
        var attempts = 0
        val store = LocalStore(file, warnings) {
            if (++attempts < 5) throw AccessDeniedException(it.toString())
            Files.readString(it)
        }
        assertEquals("value", store["key"])
        assertEquals(5, attempts)
        assertTrue(logged.isEmpty())
        assertNull(warnings.nextMessage(gameDir))
    }

    @Test
    fun `a missing file is not a temporary lock`() {
        var attempts = 0
        assertThrows(NoSuchFileException::class.java) {
            retryFileAccess {
                attempts++
                throw NoSuchFileException("missing")
            }
        }
        assertEquals(1, attempts)
    }

    @Test
    fun `the first exception and chat warning are kept once per folder`(@TempDir gameDir: Path) {
        val first = gameDir.resolve("a.json")
        val other = gameDir.resolve("other/b.json")
        val cause = AccessDeniedException(first.toString(), null, "locked")
        warnings.report(first, cause)
        warnings.report(gameDir.resolve("b.json"), AccessDeniedException("b.json"))
        warnings.report(other, AccessDeniedException(other.toString()))

        assertEquals(2, logged.size)
        assertSame(cause, logged.first())
        assertTrue(requireNotNull(warnings.nextMessage(gameDir)).contains("a.json"))
        assertTrue(requireNotNull(warnings.nextMessage(gameDir)).contains("b.json"))
        assertNull(warnings.nextMessage(gameDir))
    }

    @Test
    fun `denied key reads and updates queue one actionable warning and preserve the original`(@TempDir gameDir: Path) {
        val folder = Files.createDirectory(gameDir.resolve(".sbo"))
        val original = """{"other":"keep"}"""
        val file = Files.writeString(folder.resolve("sbo-auth.json"), original)
        var denied = true
        var attempts = 0
        val store = LocalStore(file, warnings) {
            attempts++
            if (denied) throw AccessDeniedException(it.toString())
            Files.readString(it)
        }

        assertNull(store["other"])
        assertEquals(5, attempts)
        assertNull(store["other"])
        assertEquals(6, attempts)
        assertFalse(store.update("me", "new"))
        assertEquals(11, attempts)
        assertEquals(1, logged.size)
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
