package net.sbo.mod.test

import kotlinx.serialization.builtins.serializer
import net.sbo.mod.diana.guide.ProfileSaved
import net.sbo.mod.diana.guide.ProfileWrites
import net.sbo.mod.utils.data.LocalStore
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ProfileSavedTest {
    @Test
    fun `pending snapshots survive account and profile switches during a write`(@TempDir dir: Path) {
        val file = dir.resolve("pets.json")
        val store = LocalStore(file)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        var key: String? = "one:A"
        val writes = ProfileWrites { target, id, text ->
            started.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            target.writeProfile(id, text)
        }
        val saved = ProfileSaved("pets.json", Int.serializer(), "pets", store, writes) { key }
        writes.use {
            try {
                saved.set(1)
                assertTrue(started.await(5, TimeUnit.SECONDS))
                saved.set(2)
                saved.set(100, 3)
                assertEquals(100, saved.get())
                key = "one:B"
                assertNull(saved.get())
                saved.set(4)
                key = null
                saved.set(99)
                key = "one:B"
                assertEquals(4, saved.get())
                key = "two:A"
                assertNull(saved.get())
                saved.set(5)
                key = "one:A"
                assertEquals(3, saved.get())
                LocalStore(file).writeProfile("external", "6")
            } finally {
                release.countDown()
            }
        }
        assertEquals(mapOf("one:A" to "3", "one:B" to "4", "two:A" to "5", "external" to "6"), store.readSnapshot())
        saved.set(7)
        assertEquals("7", store.readSnapshot()["one:A"])
    }

    @Test
    fun `shutdown retries a failed write and keeps the other profile`(@TempDir dir: Path) {
        val store = LocalStore(dir.resolve("pets.json"))
        var attempts = 0
        ProfileWrites { target, id, text ->
            if (attempts++ == 0) throw java.io.IOException("simulated failure")
            target.writeProfile(id, text)
        }.use {
            it.save(store, "one:A", "1")
            it.save(store, "one:B", "2")
        }
        assertEquals(3, attempts)
        assertEquals(mapOf("one:A" to "1", "one:B" to "2"), store.readSnapshot())
    }

    @Test
    fun `a truncated snapshot preserves complete profiles and backs up before resuming saves`(@TempDir dir: Path) {
        val broken = """{"other:B":"2","one:A":"truncated"""
        val file = Files.writeString(dir.resolve("equipment.json"), broken)
        val backup = dir.resolve("equipment.json.corrupted")
        val store = LocalStore(file)
        assertEquals(mapOf("other:B" to "2"), store.readSnapshot())
        assertFalse(Files.exists(backup))
        assertEquals(broken, Files.readString(file))

        store.writeProfile("one:A", "1")
        store.writeProfile("three:C", "3")
        assertEquals(broken, Files.readString(backup))
        assertFalse(Files.exists(dir.resolve("equipment.json.1.corrupted")))
        assertEquals(mapOf("one:A" to "1", "other:B" to "2", "three:C" to "3"), LocalStore(file).readSnapshot())
    }

    @Test
    fun `empty null and malformed files resume saving without replacing earlier backups`(@TempDir dir: Path) {
        val file = dir.resolve("pets.json")
        val store = LocalStore(file)
        val damaged = listOf("{".toByteArray(), byteArrayOf(), "null".toByteArray(), byteArrayOf(-1))
        damaged.forEachIndexed { index, bytes ->
            Files.write(file, bytes)
            assertTrue(store.readSnapshot().isEmpty())
            store.writeProfile("one:A", index.toString())
            assertEquals(mapOf("one:A" to index.toString()), store.readSnapshot())
        }
        damaged.forEachIndexed { index, bytes ->
            val suffix = if (index == 0) "" else ".$index"
            assertArrayEquals(bytes, Files.readAllBytes(dir.resolve("pets.json$suffix.corrupted")))
        }
    }

    @Test
    fun `a bad value does not discard healthy profiles on either side`(@TempDir dir: Path) {
        val text = """{"a":"1","b":{"unexpected":true},"c":"3"}"""
        val file = Files.writeString(dir.resolve("pets.json"), text)
        val store = LocalStore(file)
        store.writeProfile("b", "2")
        assertEquals(mapOf("a" to "1", "b" to "2", "c" to "3"), store.readSnapshot())
        assertEquals(text, Files.readString(dir.resolve("pets.json.corrupted")))
    }

    @Test
    fun `a filesystem error is not treated as corrupt JSON`(@TempDir dir: Path) {
        val file = Files.createDirectory(dir.resolve("pets.json"))
        assertThrows(IOException::class.java) { LocalStore(file).writeProfile("one:A", "1") }
        assertTrue(Files.isDirectory(file))
        assertFalse(Files.exists(dir.resolve("pets.json.corrupted")))
    }
}
