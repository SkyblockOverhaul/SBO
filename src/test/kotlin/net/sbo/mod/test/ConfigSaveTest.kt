package net.sbo.mod.test

import net.sbo.mod.config.Config
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText

class ConfigSaveTest {
    @TempDir
    lateinit var root: Path

    private class TestConfig : Config("test") {
        var number by int(0)
    }

    private fun loaded() = TestConfig().apply {
        load(root)
        flush()
    }

    private fun number(file: String) = Config.parse(root.resolve(file).readText())["number"].asInt

    @Test
    fun `many saves end with the newest values`() {
        val config = loaded()
        for (i in 1..200) {
            config.number = i
            config.save()
        }
        config.flush()
        assertEquals(200, number("test.jsonc"))
        assertFalse(root.resolve("test.jsonc.tmp").exists())
    }

    @Test
    fun `a save keeps the values from when it was called`() {
        val config = loaded()
        config.number = 1
        config.save()
        config.number = 2
        config.flush()
        assertEquals(1, number("test.jsonc"))
    }

    @Test
    fun `reload right after a save keeps the change`() {
        val config = loaded()
        config.number = 7
        config.save()
        config.reload()
        config.flush()
        assertEquals(7, config.number)
    }

    @Test
    fun `each preset gets its own last change`() {
        val config = loaded()
        var preset = "a"
        config.autosaveTo = { preset }
        config.saveAs("a")
        config.saveAs("b")
        repeat(50) { round ->
            preset = "a"
            config.number = round * 2 + 1
            config.save()
            preset = "b"
            config.number = round * 2 + 2
            config.save()
        }
        config.flush()
        assertEquals(99, number("configs/a.jsonc"))
        assertEquals(100, number("configs/b.jsonc"))
    }

    @Test
    fun `loading a preset right after a change keeps that change in the old one`() {
        val config = loaded()
        config.saveAs("b")
        config.saveAs("a")
        config.autosaveTo = { "a" }
        config.number = 5
        config.save()
        config.loadSaved("b")
        config.flush()
        assertEquals(5, number("configs/a.jsonc"))
        assertEquals(0, number("configs/b.jsonc"))
        assertEquals(0, number("test.jsonc"))
    }

    @Test
    fun `a deleted or renamed preset does not come back`() {
        val config = loaded()
        config.saveAs("a")
        config.saveAs("b")
        config.autosaveTo = { "a" }
        config.number = 3
        config.save()
        config.renameSaved("a", "c")
        config.autosaveTo = { "b" }
        config.save()
        config.deleteSaved("b")
        config.flush()
        assertEquals(listOf("c"), config.savedConfigs())
        assertEquals(3, number("configs/c.jsonc"))
    }

    @Test
    fun `closing waits for queued saves and later saves still work`() {
        val config = loaded()
        config.number = 1
        config.save()
        config.close()
        assertEquals(1, number("test.jsonc"))
        config.number = 2
        config.save()
        assertEquals(2, number("test.jsonc"))
    }
}
