package net.sbo.mod.test

import net.sbo.mod.settings.categories.Drops.AchievementKind
import net.sbo.mod.utils.clips.AchievementClipRule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AchievementClipRuleTest {
    @Test
    fun `kinds by id, anything unknown is everything else`() {
        assertEquals(AchievementKind.BACK_TO_BACK, AchievementKind.of(6)) // Inquisitor Double Trouble
        assertEquals(AchievementKind.BACK_TO_BACK, AchievementKind.of(75)) // Back-to-Back Goat
        assertEquals(AchievementKind.BACK_TO_BACK, AchievementKind.of(140))
        assertEquals(AchievementKind.RARE_DROPS, AchievementKind.of(141))
        assertEquals(AchievementKind.FIRSTS, AchievementKind.of(116)) // first King Minos
        assertEquals(AchievementKind.RARE_DROPS, AchievementKind.of(17)) // 1/25000
        assertEquals(AchievementKind.BIG_HAULS, AchievementKind.of(127)) // Chimera VIII
        assertEquals(AchievementKind.EVERYTHING_ELSE, AchievementKind.of(88)) // die to your King Minos, by camera only
        assertEquals(AchievementKind.EVERYTHING_ELSE, AchievementKind.of(45)) // Inquisitor Slayer, from the bestiary
        assertEquals(AchievementKind.EVERYTHING_ELSE, AchievementKind.of(9999))
    }

    @Test
    fun `a pick by hand wins over the settings`() {
        assertTrue(AchievementClipRule.decide(5, byRule = false, clip = setOf(5), skip = emptySet()))
        assertFalse(AchievementClipRule.decide(5, byRule = true, clip = emptySet(), skip = setOf(5)))
        assertTrue(AchievementClipRule.decide(5, byRule = true, clip = emptySet(), skip = setOf(6)))
        assertFalse(AchievementClipRule.decide(5, byRule = false, clip = setOf(6), skip = emptySet()))
    }
}
