package net.sbo.mod.test

import net.sbo.mod.diana.DianaRates
import net.sbo.mod.diana.achievements.AchievementManager
import net.sbo.mod.diana.CommonMob
import net.sbo.mod.diana.DianaMob
import net.sbo.mod.diana.RareMob
import net.sbo.mod.diana.tracker.Counters
import net.sbo.mod.utils.data.configs.diana.DianaItemsData
import net.sbo.mod.utils.data.configs.diana.DianaMobsData
import net.sbo.mod.utils.data.configs.diana.kills
import net.sbo.mod.utils.data.configs.diana.lootshareKills
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class DianaMobTest {
    @Test
    fun countersAndSavedOverlayKeysMatchLegacyNames() {
        val data = DianaMobsData()
        Counters.mobs.values.forEachIndexed { i, field -> field.set(data, i + 1) }
        for (mob in DianaMob.entries) {
            assertEquals(Counters.mobs.getValue(mob.itemId).get(data), data.kills(mob))
            val key = when (mob) {
                RareMob.INQ -> "INQUISITOR"
                CommonMob.MINOS_CHAMPION -> "CHAMPION"
                else -> mob.itemId
            }
            assertEquals(key, mob.trackerKey)
            if (mob is RareMob) {
                assertEquals(Counters.mobs.getValue(mob.lootshareItemId).get(data), data.lootshareKills(mob))
            }
        }
    }

    @Test
    fun lootshareRowsUseLootshareKills() {
        val items = DianaItemsData(CHIMERA = 3, CHIMERA_LS = 2)
        val mobs = DianaMobsData(MINOS_INQUISITOR = 100, MINOS_INQUISITOR_LS = 10)
        assertEquals(DianaRates.calcPercentOne(3, 100), DianaRates.dropPercent(items, mobs, "CHIMERA", RareMob.INQ))
        assertEquals(DianaRates.calcPercentOne(2, 10), DianaRates.dropPercent(items, mobs, "CHIMERA_LS", RareMob.INQ))
    }

    @Test
    fun bestiaryCoversEveryMobOnceInLegacyUnlockOrder() {
        val entries = AchievementManager.bestiaryAchievements
        assertEquals(DianaMob.entries.toSet(), entries.map { it.mob }.toSet())
        assertEquals(DianaMob.entries.size, entries.size)
        assertEquals("siamese_lynx", CommonMob.SIAMESE_LYNXES.bestiaryId)
        assertEquals(listOf(50, 45, 46, 47, 48, 49, 101, 102, 103, 104, 105, 106), entries.map { it.id })
        assertEquals(listOf(11, 19, 20, 15, 16, 21, 23, 10, 12, 22, 14, 13), entries.map { it.slot })
        assertEquals(listOf(750, 500, 500, 500, 1000, 1000, 1000, 1000, 750, 500, 50, 50), entries.map { it.requiredKills })
    }

    @Test
    fun spawnNamesMatchAllIndividualTrackerCountersExactlyOnce() {
        val ids = Counters.mobs.keys.filterNot { it.endsWith("_LS") || it == "TOTAL_MOBS" }
        assertEquals(ids.sorted(), DianaMob.entries.map { it.itemId }.sorted())
        for (mob in DianaMob.entries) {
            assertSame(mob, DianaMob.fromDisplay(mob.display))
            assertSame(mob as? RareMob, RareMob.fromDisplay(mob.display))
            assertNull(DianaMob.fromDisplay("Empyrean ${mob.display}"))
            assertNull(DianaMob.fromDisplay(mob.display.lowercase()))
        }
        assertNull(DianaMob.fromDisplay("Unknown"))
    }

    @Test
    fun lynxesShareOneSpawnButHaveDistinctBodyNames() {
        assertSame(CommonMob.SIAMESE_LYNXES, DianaMob.fromDisplay("Siamese Lynxes"))
        for (name in listOf("Siamese Lynx", "Bagheera", "Azrael")) {
            assertNull(DianaMob.fromDisplay(name))
            assertEquals(name, CommonMob.bodyName("§2Empyrean $name §a100❤"))
        }
        assertEquals("Siamese Lynx", CommonMob.bodyName("Siamese Lynxes"))
    }
}
