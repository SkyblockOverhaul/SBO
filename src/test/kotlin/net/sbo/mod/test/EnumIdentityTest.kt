package net.sbo.mod.test

import net.sbo.mod.diana.RareMob
import net.sbo.mod.diana.achievements.AchievementRarity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class EnumIdentityTest {
    @Test
    fun achievementLabelsKeepFilterOrderColorsAndUnlockEffects() {
        val rarities = AchievementRarity.entries
        assertEquals(listOf("Common", "Uncommon", "Rare", "Epic", "Legendary", "Mythic", "Divine", "Celestial", "Impossible"),
            rarities.map { it.label })
        assertEquals("§f§a§9§5§6§d§b§1§4", rarities.joinToString("") { it.color })
        assertEquals(listOf("Divine", "Celestial", "Impossible"), rarities.filter { it.challengeEffects }.map { it.label })
    }

    @Test
    fun exactMobNamesAndDecoratedNametagsHaveDifferentMatchingRules() {
        for (mob in RareMob.entries) {
            assertEquals(mob, RareMob.fromDisplay(mob.display))
            val plate = "§6Lv100 ${mob.display} 100❤"
            assertNull(RareMob.fromDisplay(plate))
            assertEquals(mob, RareMob.fromName(plate))
            assertNull(RareMob.fromDisplay(mob.display.lowercase()))
        }
        assertNull(RareMob.fromDisplay("Inquisitor"))
        assertNull(RareMob.fromDisplay("Minos Champion"))
    }
}
