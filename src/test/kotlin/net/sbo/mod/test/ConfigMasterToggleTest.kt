package net.sbo.mod.test

import net.sbo.mod.config.Category
import net.sbo.mod.config.Config
import net.sbo.mod.config.OffOption
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ConfigMasterToggleTest {
    @Test
    fun settingsCodesCarryOnlyChangedValues() {
        val config = TestConfig()
        config.linkRequirements()
        config.features.tracker = Mode.SESSION

        val features = Config.decodeCode(config.exportCode())!!.getAsJsonObject("Features")
        assertEquals("session", features.get("tracker").asString)
        assertFalse(features.has("renderHubIsland"))
        assertEquals(null, Config.decodeCode("not a code"))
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

    private enum class Mode { @OffOption OFF, EVENT, SESSION }
    private enum class Style { COMPACT, FULL }
}
