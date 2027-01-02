package net.sbo.mod.test

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import net.sbo.mod.config.Category
import net.sbo.mod.config.CodeSchema
import net.sbo.mod.config.Config
import net.sbo.mod.config.OffOption
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.nio.file.Path
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

class ConfigMasterToggleTest {
    private val loaded = mutableListOf<Config>()

    /** The temp folder can only be deleted once no save is running. */
    @AfterEach
    fun waitForSaves() = loaded.forEach(Config::close)

    @Test
    fun settingsCodesCarryOnlyChangedValues() {
        val config = TestConfig()
        config.linkRequirements()
        config.features.tracker = Mode.SESSION

        val code = config.exportCode()
        assertTrue(code.startsWith("SBO2:"))
        val features = Config.decodeCode(code)!!.getAsJsonObject("Features")
        assertEquals("session", features.get("tracker").asString)
        assertFalse(features.has("renderHubIsland"))
        assertNull(Config.decodeCode("not a code"))
    }

    @Test
    fun schemaCodesRoundTripAllTypesAndPartialDefaults(@TempDir tempDir: Path) {
        val source = SchemaTestConfig().also(loaded::add)
        source.load(tempDir.resolve("source"))
        source.features.hubChunkCache = false
        source.features.renderHubIsland = false
        source.features.count = -123456
        source.features.bigCount = Long.MIN_VALUE + 7L
        source.features.scale = 1.25f
        source.features.ratio = 0.3
        source.features.exactRatio = 1.5
        source.features.rgbColor = 0xFF123456.toInt()
        source.features.argbColor = 0x80ABCDEF.toInt()
        source.features.label = "§6Hello ★"
        source.features.lines = arrayOf("alpha", "beta")
        source.features.modes = setOf(Mode.EVENT, Mode.SESSION)
        source.features.tracker = Mode.SESSION
        source.features.extraFlag = true
        source.features.subs.single().setEnabled(false)

        val picked = source.parts().filter { it.sub != null }
        val code = source.exportCode(picked)
        assertTrue(code.startsWith("SBO2:"))
        assertFalse('_' in code)
        assertFalse('=' in code)

        val decoded = source.decodeCode(code)!!
        val features = decoded.getAsJsonObject("Features")
        assertFalse(features.get("hubChunkCache").asBoolean)
        assertFalse(features.has("cacheHubIsland"))
        assertFalse(features.has("renderHubIsland"))
        assertEquals(-123456, features.get("count").asInt)
        assertEquals(Long.MIN_VALUE + 7L, features.get("bigCount").asLong)
        assertEquals(1.25f, features.get("scale").asFloat)
        assertEquals(0.3, features.get("ratio").asDouble, 1e-12)
        assertEquals(1.5, features.get("exactRatio").asDouble, 1e-12)
        assertEquals(0xFF123456.toInt(), features.get("rgbColor").asInt)
        assertEquals(0x80ABCDEF.toInt(), features.get("argbColor").asInt)
        assertEquals("§6Hello ★", features.get("label").asString)
        assertEquals(listOf("alpha", "beta"), features.getAsJsonArray("lines").map { it.asString })
        assertEquals(setOf("event", "session"), features.getAsJsonArray("modes").map { it.asString }.toSet())
        assertEquals("session", features.get("tracker").asString)
        assertTrue(features.get("extraFlag").asBoolean)
        assertEquals(listOf("Features"), features.getAsJsonArray(Category.DISABLED_SUBS_KEY).map { it.asString })

        val target = SchemaTestConfig().also(loaded::add)
        target.load(tempDir.resolve("target"))
        target.features.cacheHubIsland = false
        target.features.renderHubIsland = true
        target.importAs("shared", code)
        target.loadSaved("shared")

        assertFalse(target.features.subs.single().enabled)
        assertEquals(Mode.OFF, target.features.tracker)
        assertTrue(target.features.renderHubIsland)

        target.features.subs.single().setEnabled(true)
        assertFalse(target.features.hubChunkCache)
        assertTrue(target.features.cacheHubIsland)
        assertEquals(-123456, target.features.count)
        assertEquals(Long.MIN_VALUE + 7L, target.features.bigCount)
        assertEquals(1.25f, target.features.scale)
        assertEquals(0.3, target.features.ratio, 1e-12)
        assertEquals(1.5, target.features.exactRatio, 1e-12)
        assertEquals(0xFF123456.toInt(), target.features.rgbColor)
        assertEquals(0x80ABCDEF.toInt(), target.features.argbColor)
        assertEquals("§6Hello ★", target.features.label)
        assertArrayEquals(arrayOf("alpha", "beta"), target.features.lines)
        assertEquals(setOf(Mode.EVENT, Mode.SESSION), target.features.modes)
        assertEquals(Mode.SESSION, target.features.tracker)
        assertTrue(target.features.extraFlag)
    }

    @Test
    fun partialSbo2WithZeroChangesResetsIncludedPartsAndPreservesOthers(@TempDir tempDir: Path) {
        val source = SchemaTestConfig().also(loaded::add)
        source.load(tempDir.resolve("source"))
        val picked = source.parts().filter { it.sub != null }
        val code = source.exportCode(picked)

        val target = SchemaTestConfig().also(loaded::add)
        target.load(tempDir.resolve("target"))
        target.features.hubChunkCache = false
        target.features.count = 77
        target.features.subs.single().setEnabled(false)
        target.features.renderHubIsland = false

        target.importAs("clean", code)
        target.loadSaved("clean")

        assertTrue(target.features.subs.single().enabled)
        assertTrue(target.features.hubChunkCache)
        assertEquals(0, target.features.count)
        assertFalse(target.features.renderHubIsland)
    }

    @Test
    fun legacySbo1WholeAndPartialCodesStillImport(@TempDir tempDir: Path) {
        val wholeJson = JsonObject().apply {
            addProperty(Config.VERSION_KEY, 9)
            add("Features", JsonObject().apply {
                addProperty("tracker", "session")
                addProperty("count", 42)
                add(Category.DISABLED_SUBS_KEY, JsonArray().apply { add("Features") })
            })
        }
        val wholeCode = "  " + encodeLegacySbo1(wholeJson) + "\n"

        val wholeTarget = SchemaTestConfig().also(loaded::add)
        wholeTarget.load(tempDir.resolve("whole"))
        wholeTarget.features.hubChunkCache = false
        wholeTarget.features.renderHubIsland = false
        wholeTarget.importAs("legacy-whole", wholeCode)
        wholeTarget.loadSaved("legacy-whole")

        assertFalse(wholeTarget.features.subs.single().enabled)
        wholeTarget.features.subs.single().setEnabled(true)
        assertEquals(Mode.SESSION, wholeTarget.features.tracker)
        assertEquals(42, wholeTarget.features.count)
        assertTrue(wholeTarget.features.hubChunkCache)
        assertTrue(wholeTarget.features.renderHubIsland)

        val partialJson = JsonObject().apply {
            addProperty(Config.VERSION_KEY, 9)
            add("sbo:parts", JsonArray().apply { add("Features|Features") })
            add("Features", JsonObject().apply {
                addProperty("tracker", "session")
                addProperty("hubChunkCache", false)
            })
        }
        val partialCode = encodeLegacySbo1(partialJson)

        val partialTarget = SchemaTestConfig().also(loaded::add)
        partialTarget.load(tempDir.resolve("partial"))
        partialTarget.features.count = 99
        partialTarget.features.renderHubIsland = false
        partialTarget.importAs("legacy-partial", partialCode)
        partialTarget.loadSaved("legacy-partial")

        assertEquals(Mode.SESSION, partialTarget.features.tracker)
        assertFalse(partialTarget.features.hubChunkCache)
        assertEquals(99, partialTarget.features.count)
        assertFalse(partialTarget.features.renderHubIsland)
    }

    @Test
    fun corruptedAndUnknownSchemaCodesReturnNull() {
        val config = SchemaTestConfig()
        val valid = config.exportCode()
        val rawValid = Base64.getDecoder().decode(valid.removePrefix("SBO2:"))
        val withTrailing = "SBO2:" + Base64.getEncoder().withoutPadding().encodeToString(rawValid + byteArrayOf(0x00))
        val unknownSchema = "SBO2:" + Base64.getEncoder().withoutPadding().encodeToString(byteArrayOf((42 shl 1).toByte(), 9, 0))
        val badFlags = "SBO2:" + Base64.getEncoder().withoutPadding().encodeToString(byteArrayOf(0, 9, 0x80.toByte()))
        val truncated = "SBO2:" + Base64.getEncoder().withoutPadding().encodeToString(byteArrayOf(0, 9))

        assertNull(config.decodeCode(""))
        assertNull(config.decodeCode("SBO1:"))
        assertNull(config.decodeCode("SBO2:"))
        assertNull(config.decodeCode("SBO2:not!base64"))
        assertNull(config.decodeCode(withTrailing))
        assertNull(config.decodeCode(unknownSchema))
        assertNull(config.decodeCode(badFlags))
        assertNull(config.decodeCode(truncated))
        assertNull(Config.decodeCode(valid))
    }

    private fun encodeLegacySbo1(json: JsonObject): String {
        val bytes = ByteArrayOutputStream()
        DeflaterOutputStream(bytes, Deflater(Deflater.BEST_COMPRESSION)).use { it.write(json.toString().toByteArray(Charsets.UTF_8)) }
        return "SBO1:" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray())
    }

    @Test
    fun pausesSwitchableSettingsAndRestoresTheirSavedValues() {
        val config = TestConfig()
        val features = config.features
        config.linkRequirements()

        assertFalse(config.toggleEverythingOff)
        assertTrue(features.renderHubIsland)
        assertTrue(features.trackerDetails)
        assertEquals(Mode.EVENT, features.tracker)

        config.toggleEverythingOff = true

        assertTrue(config.toggleEverythingOff)
        assertFalse(features.hubChunkCache)
        assertFalse(features.renderHubIsland)
        assertFalse(features.trackerDetails)
        assertEquals(Mode.OFF, features.tracker)
        assertEquals(Style.COMPACT, features.style)
        val saved = config.values().getAsJsonObject("Features")
        assertTrue(saved.get("hubChunkCache").asBoolean)
        assertEquals("event", saved.get("tracker").asString)
        assertTrue(features.subs.single().enabled)

        features.tracker = Mode.SESSION
        assertEquals(Mode.OFF, features.tracker)
        config.toggleEverythingOff = false

        assertTrue(features.renderHubIsland)
        assertTrue(features.trackerDetails)
        assertEquals(Mode.SESSION, features.tracker)
        assertEquals(listOf(true to false, false to true), features.cacheChanges)
        assertEquals(listOf(Mode.EVENT to Mode.OFF, Mode.OFF to Mode.SESSION), features.trackerChanges)
    }

    @Test
    fun guiRequirementsIgnoreTheMasterToggleAndStillRespectSettingsAndSubs() {
        val config = TestConfig()
        val features = config.features
        config.linkRequirements()
        config.toggleEverythingOff = true

        val renderHubIsland = features.entries.single { it.id == "renderHubIsland" }
        val trackerDetails = features.entries.single { it.id == "trackerDetails" }
        assertFalse(renderHubIsland.requirementsMet())
        assertFalse(trackerDetails.requirementsMet())
        assertTrue(renderHubIsland.requirementsMet(ignoreMasterToggle = true))
        assertTrue(trackerDetails.requirementsMet(ignoreMasterToggle = true))
        val cacheRequirement = renderHubIsland.requirements.single()
        assertTrue(cacheRequirement.isMet(ignoreMasterToggle = true))
        assertTrue(cacheRequirement.conditions.single().isMet(ignoreMasterToggle = true))

        features.hubChunkCache = false
        assertFalse(renderHubIsland.requirementsMet(ignoreMasterToggle = true))
        features.hubChunkCache = true
        assertTrue(renderHubIsland.requirementsMet(ignoreMasterToggle = true))

        features.subs.single().setEnabled(false)
        assertFalse(renderHubIsland.requirementsMet(ignoreMasterToggle = true))
        assertFalse(trackerDetails.requirementsMet(ignoreMasterToggle = true))

        config.toggleEverythingOff = false
        assertFalse(features.trackerDetails)
        assertEquals(Mode.OFF, features.tracker)
        features.subs.single().setEnabled(true)
        assertTrue(features.trackerDetails)
        assertEquals(Mode.EVENT, features.tracker)
    }

    private class TestConfig : Config("test") {
        var toggleEverythingOff by boolean(false)
        val features = category(Features())

        init {
            useMasterToggle(::toggleEverythingOff)
        }
    }

    private class Features : Category("Features") {
        val cacheChanges = mutableListOf<Pair<Boolean, Boolean>>()
        val trackerChanges = mutableListOf<Pair<Mode, Mode>>()

        init {
            sub { title = "Features" }
        }

        var hubChunkCache by observable(boolean(true)) { old, new -> cacheChanges += old to new }
        var cacheHubIsland by boolean(true) { depends(::hubChunkCache) }
        var tracker by observable(option(Mode.EVENT)) { old, new -> trackerChanges += old to new }
        var style by option(Style.COMPACT)

        init {
            sub {}
        }

        var renderHubIsland by boolean(true) { depends(::cacheHubIsland) }
        var trackerDetails by boolean(true) { depends(notOff(::tracker)) }
    }

    private class SchemaTestConfig : Config("schema-test") {
        override val version: Int = 9
        override val codeSchema: CodeSchema = SCHEMA
        val features = category(SchemaFeatures())

        companion object {
            val SCHEMA: CodeSchema = CodeSchema.of(
                id = 99,
                parts = listOf("Features|Features", "Features|"),
                entries = mapOf(
                    "Features" to listOf(
                        "hubChunkCache", "cacheHubIsland", "count", "bigCount", "scale", "ratio", "exactRatio",
                        "rgbColor", "argbColor", "label", "lines", "modes", "tracker", "renderHubIsland",
                    ),
                ),
                dictionary = "event session off",
            )
        }
    }

    private class SchemaFeatures : Category("Features") {
        init {
            sub { title = "Features" }
        }

        var hubChunkCache by boolean(true)
        var cacheHubIsland by boolean(true)
        var count by int(0)
        var bigCount by long(0L)
        var scale by float(1.0f)
        var ratio by double(1.0)
        var exactRatio by double(1.0)
        var rgbColor by color(0xFFFFFFFF.toInt())
        var argbColor by color(0xFFFFFFFF.toInt()) { allowAlpha = true }
        var label by string("")
        var lines by strings("")
        var modes by options(Mode.EVENT)
        var tracker by option(Mode.EVENT)
        var extraFlag by boolean(false)

        init {
            sub {}
        }

        var renderHubIsland by boolean(true)
    }

    private enum class Mode { @OffOption OFF, EVENT, SESSION }
    private enum class Style { COMPACT, FULL }
}
