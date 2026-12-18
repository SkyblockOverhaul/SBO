package net.sbo.mod.test

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import net.sbo.mod.config.Category
import net.sbo.mod.settings.SettingsMigration
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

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
