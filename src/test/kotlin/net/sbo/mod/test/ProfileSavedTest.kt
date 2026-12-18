package net.sbo.mod.test

import com.google.gson.JsonSyntaxException
import kotlinx.serialization.builtins.serializer
import net.sbo.mod.diana.guide.ProfileSaved
import net.sbo.mod.diana.guide.ProfileWrites
import net.sbo.mod.utils.data.LocalStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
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
    fun `unreadable existing data is never replaced with a single profile`(@TempDir dir: Path) {
        val file = Files.writeString(dir.resolve("pets.json"), "{")
        assertThrows(JsonSyntaxException::class.java) { LocalStore(file).writeProfile("one:A", "1") }
        assertEquals("{", Files.readString(file))
    }
}
