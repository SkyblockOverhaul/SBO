package net.sbo.mod.test

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import net.sbo.mod.config.Category
import net.sbo.mod.config.Config
import net.sbo.mod.settings.Settings
import net.sbo.mod.settings.SettingsCodeSchema
import net.sbo.mod.settings.SettingsMigration
import net.sbo.mod.settings.categories.Burrows
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.settings.categories.Warps
import net.sbo.mod.utils.waypoint.AdditionalHubWarps
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

class SettingsMigrationTest {
    @Test
    fun guessesOffAndSpadeGuessOnKeepsSpadeGuessWorking() {
        val burrows = migrate(burrowsDisabled = listOf("Guesses"), spadeDisabled = emptyList())

        assertFalse(burrows.disabled().contains(JsonPrimitive("Guesses")))
        assertTrue(burrows.get("spadeGuess").asBoolean)
        assertFalse(burrows.get("arrowGuess").asBoolean)
        assertFalse(burrows.get("closeBurrowDetection").asBoolean)
        assertFalse(burrows.get("avoidDeadMobHitbox").asBoolean)
    }

    @Test
    fun guessesOnAndSpadeGuessOffSwitchesOnlyTheSpadeSettingsOff() {
        val burrows = migrate(burrowsDisabled = emptyList(), spadeDisabled = listOf("Spade Guess"))

        assertFalse(burrows.disabled().contains(JsonPrimitive("Guesses")))
        assertFalse(burrows.get("spadeGuess").asBoolean)
        assertFalse(burrows.get("lookForMaxChains").asBoolean)
        assertTrue(burrows.get("arrowGuess").asBoolean)
        assertTrue(burrows.get("closeBurrowDetection").asBoolean)
    }

    @Test
    fun guessesOffAndSpadeGuessOffKeepsGuessesOff() {
        val burrows = migrate(burrowsDisabled = listOf("Guesses"), spadeDisabled = listOf("Spade Guess"))

        assertTrue(burrows.disabled().contains(JsonPrimitive("Guesses")))
        assertFalse(burrows.get("spadeGuess").asBoolean)
        assertTrue(burrows.get("arrowGuess").asBoolean)
    }

    @Test
    fun settingsCodeSchemasHaveUniquePartsAndEntries() {
        assertTrue(SettingsCodeSchema.CURRENT.id in SettingsCodeSchema.ALL)
        for ((id, schema) in SettingsCodeSchema.ALL) {
            assertEquals(id, schema.id)
            assertEquals(schema.parts.size, schema.parts.toSet().size)
            assertEquals(schema.entries.size, schema.entries.toSet().size)
        }
    }

    @Test
    fun realSettingsSbo2RoundTripsAndStaysShort() {
        val defaultParts = Settings.parts().filter { part ->
            val top = Settings.children.firstOrNull { it.id == part.path.firstOrNull() } ?: Settings
            top.sharedByDefault && part.sub?.sharedByDefault != false
        }
        try {
            Settings.resetAll()
            val zeroCode = Settings.exportCode(defaultParts)
            assertTrue(zeroCode.startsWith("SBO2:"))
            assertTrue(zeroCode.length < 120, "Expected tiny empty default-share code, got ${zeroCode.length}: $zeroCode")

            Burrows.spadeGuess = false
            Burrows.arrowGuess = false
            Burrows.waypointOpacity = 55
            Burrows.ClosestGuessColor = 0xFF00AAFF.toInt()
            Warps.allowedWarps = setOf(AdditionalHubWarps.CASTLE, AdditionalHubWarps.CRYPT)
            RareMobs.shareRareMob = false
            RareMobs.fadedPlayerOpacity = 35
            RareMobs.lootshareText = arrayOf("&6[SBO] &eLootshared!")
            Trackers.priceSource = Trackers.PriceSource.NPC_ONLY
            Trackers.bazaarSettingDiana = Trackers.BazaarPrice.INSTASELL

            val changedCode = Settings.exportCode(defaultParts)
            assertTrue(changedCode.length < 250, "Expected short changed code, got ${changedCode.length}: $changedCode")

            val decoded = Config.decodeCode(changedCode)!!
            assertEquals(SettingsMigration.VERSION, decoded.get(Config.VERSION_KEY).asInt)
            assertFalse(decoded.getAsJsonObject(Burrows.id).get("spadeGuess").asBoolean)
            assertFalse(decoded.getAsJsonObject(Burrows.id).get("arrowGuess").asBoolean)
            assertEquals(55, decoded.getAsJsonObject(Burrows.id).get("waypointOpacity").asInt)
            assertEquals(0xFF00AAFF.toInt(), decoded.getAsJsonObject(Burrows.id).get("ClosestGuessColor").asInt)
            assertEquals(
                setOf("castle", "crypt"),
                decoded.getAsJsonObject(Warps.id).getAsJsonArray("allowedWarps").map { it.asString }.toSet(),
            )
            assertFalse(decoded.getAsJsonObject(RareMobs.id).get("shareRareMob").asBoolean)
            assertEquals(35, decoded.getAsJsonObject(RareMobs.id).get("fadedPlayerOpacity").asInt)
            assertEquals(
                listOf("&6[SBO] &eLootshared!"),
                decoded.getAsJsonObject(RareMobs.id).getAsJsonArray("lootshareText").map { it.asString },
            )
            assertEquals("npc_only", decoded.getAsJsonObject(Trackers.id).get("priceSource").asString)
            assertEquals("instasell", decoded.getAsJsonObject(Trackers.id).get("bazaarSettingDiana").asString)
            assertFalse(decoded.getAsJsonObject(Burrows.id).has("lookForMaxChains"))
        } finally {
            Settings.resetAll()
        }
    }

    @Test
    fun legacySbo1V8CodeDecodesAndMigratesThroughSettings() {
        val v8Json = JsonParser.parseString(
            """
            {
              "rconfig:version": 8,
              "Burrows": { "arrowGuess": false, "waypointOpacity": 60 },
              "Spade": { "spadeGuess": false, "lookForMaxChains": false, "sbo:disabledSubs": ["Titles"] },
              "Rare Mobs": { "sendKillTimeMessage": false }
            }
            """.trimIndent(),
        ).asJsonObject
        val packed = ByteArrayOutputStream()
        DeflaterOutputStream(packed, Deflater(Deflater.BEST_COMPRESSION)).use {
            it.write(v8Json.toString().toByteArray(Charsets.UTF_8))
        }
        val legacyCode = "SBO1:" + Base64.getUrlEncoder().withoutPadding().encodeToString(packed.toByteArray())

        val decoded = Settings.decodeCode(legacyCode)!!
        SettingsMigration.migrate(decoded)
        assertFalse(decoded.has("Spade"))
        val burrows = decoded.getAsJsonObject(Burrows.id)
        assertFalse(burrows.get("arrowGuess").asBoolean)
        assertEquals(60, burrows.get("waypointOpacity").asInt)
        assertFalse(burrows.get("spadeGuess").asBoolean)
        assertFalse(burrows.get("lookForMaxChains").asBoolean)
        assertFalse(burrows.get("spadeTitles").asBoolean)
    }

    private fun migrate(burrowsDisabled: List<String>, spadeDisabled: List<String>): JsonObject {
        val json = JsonParser.parseString(
            """
            {
              "rconfig:version": 8,
              "Burrows": { "arrowGuess": true, "closeBurrowDetection": true, "avoidDeadMobHitbox": true },
              "Spade": { "spadeGuess": true, "lookForMaxChains": true, "muteBuggedSpadeSounds": true }
            }
            """.trimIndent(),
        ).asJsonObject
        json.getAsJsonObject("Burrows").add(Category.DISABLED_SUBS_KEY, burrowsDisabled.toJsonArray())
        json.getAsJsonObject("Spade").add(Category.DISABLED_SUBS_KEY, spadeDisabled.toJsonArray())
        SettingsMigration.migrate(json)
        assertFalse(json.has("Spade"))
        return json.getAsJsonObject("Burrows")
    }

    private fun List<String>.toJsonArray() = JsonArray().also { array -> forEach(array::add) }

    private fun JsonObject.disabled() = get(Category.DISABLED_SUBS_KEY) as? JsonArray ?: JsonArray()
}
