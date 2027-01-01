package net.sbo.mod.test

import net.sbo.mod.diana.RunicMobs
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class RunicMobsTest {
    @Test
    fun detectsTheRunicZombieVillagerByItsLevelColor() {
        assertEquals(true, RunicMobs.fromName("§5[§dLv2§5] §2☠ §5Zombie Villager §d480§f/§d480§c❤"))
        assertEquals(false, RunicMobs.fromName("§8[§7Lv2§8] §2☠ §cZombie Villager §a120§f/§a120§c❤"))
        assertEquals(false, RunicMobs.fromName("§d✯ §7[Lv2] §5Zombie Villager §a480§f/§a480§c❤"))
    }

    @Test
    fun recognizesDamagedMobsAndExplicitRunicNames() {
        assertEquals(true, RunicMobs.fromName("§d[Lv315] §5Sphinx §e1.5M§f/§d4M§c♥"))
        assertEquals(true, RunicMobs.fromName("§5Runic Zombie"))
        assertEquals(true, RunicMobs.fromName("§7[Lv2] §5Runic Zombie §a120§f/§a480§c❤"))
    }

    @Test
    fun ignoresUnrelatedLabelsAndUnmatchedBodies() {
        assertNull(RunicMobs.fromName("Zombie Villager"))
        assertNull(RunicMobs.fromName("§d[Lv100] Steve's Griffin"))
        assertNull(RunicMobs.fromName("§d480§f/§d480§c❤"))
    }
}
