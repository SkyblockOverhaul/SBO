package net.sbo.mod.test

import net.sbo.mod.diana.achievements.RunicGaiaDeath
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit

class RunicGaiaDeathTest {
    private val gaia = RunicGaiaDeath()
    private val runic = "§5[§dLv250§5] §2✿ §5Gaia Construct §d1M§f/§d1M§c❤"
    private val normal = "§8[§7Lv250§8] §2✿ §cGaia Construct §a250K§f/§a250K§c❤"
    private val player = "JudgementCorePls"
    private val death = " ☠ $player was killed by Empyrean Gaia Construct."

    private fun died(message: String, ms: Long = 100): Boolean {
        val match = gaia.deathMessage.matchEntire(message) ?: return false
        return gaia.wasRunic(match, player, TimeUnit.MILLISECONDS.toNanos(ms))
    }

    @Test
    fun onlyYourOwnDeathToAGaiaCounts() {
        gaia.observe(runic, 9.0, 0)
        assertFalse(died(death.replace(player, "Steve")))
        assertFalse(died("Party > Steve: $death"))
        assertFalse(died(death.replace("Gaia Construct", "Cretan Bull")))
        assertFalse(died(death.replace("Gaia Construct", "Minos Inquisitor")))
        assertTrue(died(death))
        assertFalse(died(death))
    }

    @Test
    fun acceptsDifferentGriffinPrefixesAndPersonalDeathMessages() {
        for (message in listOf(
            "☠ $player was killed by Exalted Gaia Construct.",
            "☠ $player was killed by Gaia Construct.",
            "☠ You were killed by a Stalwart Gaia Construct."
        )) {
            gaia.observe(runic, 9.0, 0)
            assertTrue(died(message), message)
        }
    }

    @Test
    fun mixedGaiasNeedAnExplicitRunicKiller() {
        gaia.observe(normal, 4.0, 0)
        assertFalse(died(death))
        gaia.observe(normal, 4.0, 0)
        gaia.observe(runic, 9.0, 0)
        assertFalse(died(death))
        assertTrue(died("☠ You were slain by a Runic Gaia Construct!"))
    }

    @Test
    fun ignoresOtherMobsDistantGaiasAndOldEncounters() {
        gaia.observe(runic.replace("Gaia Construct", "Minotaur"), 4.0, 0)
        gaia.observe(runic, 400.0, 0)
        assertFalse(died(death))
        gaia.observe(runic, 4.0, 0)
        assertFalse(died(death, 1500))
        gaia.observe(runic, 4.0, 0)
        gaia.clear()
        assertFalse(died(death))
    }
}
