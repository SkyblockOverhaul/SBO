package net.sbo.mod.test

import kotlinx.serialization.json.Json
import net.sbo.mod.customizer.data.CustomizerPlaces
import net.sbo.mod.customizer.data.PlayerCustomizer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CustomizerVisibilityTest {
    private val player = PlayerCustomizer("uuid", "name", "rank", "color")

    @Test
    fun decodedVisibilityMatchesLists() {
        val places = listOf("head", "tab", "chat", "future")
        for (mask in 0..15) {
            val enabled = places.filterIndexed { index, _ -> mask and (1 shl index) != 0 }
            val other = places - enabled.toSet()
            for (stat in listOf(null, enabled)) {
                val original = CustomizerPlaces(enabled + enabled, other, enabled, other, stat)
                val json = Json.encodeToString(player.copy(places = original))
                val decoded = Json.decodeFromString<PlayerCustomizer>(json)
                assertEquals(original, decoded.places)
                assertEquals(json, Json.encodeToString(decoded))
                for (part in listOf("logo", "name", "level", "rank", "stat", "tag", "unknown")) {
                    for (place in places + "missing") {
                        assertEquals(place in original[part], decoded.shows(part, place), "$part $place $mask $stat")
                    }
                }
            }
        }
    }

    @Test
    fun copiedPlacesObserveCallerMutations() {
        val logo = mutableListOf("tab")
        val decoded = Json.decodeFromString<CustomizerPlaces>("""{"logo":["head"]}""")
        val copied = player.copy(places = decoded.copy(logo = logo))
        assertFalse(copied.shows("stat", "head"))
        logo[0] = "head"
        assertTrue(copied.shows("stat", "head"))
        assertFalse(copied.shows("logo", "tab"))
    }

    @Test
    fun legacyPlayerWithoutPlaces() {
        val legacy = player.copy(level = true)
        assertTrue(legacy.shows("logo", "chat"))
        assertTrue(legacy.shows("name", "tab"))
        assertTrue(legacy.shows("stat", "head"))
        assertFalse(legacy.shows("stat", "chat"))
        assertTrue(legacy.shows("level", "tab"))
        assertFalse(legacy.shows("level", "chat"))
    }
}
