package net.sbo.mod.test

import net.sbo.mod.diana.LootshareDisplay.MeleeDamage
import net.sbo.mod.diana.LootshareDisplay.criticalSplashDamage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit.MILLISECONDS

class LootshareDamageTest {
    @Test
    fun nonCriticalSplashesLeaveTheAttackForTheCrit() {
        val damage = MeleeDamage()
        damage.recordHit(0)
        fun match(ms: Long, name: String): Boolean {
            val amount = criticalSplashDamage(name) ?: return false
            return damage.matchSplash(MILLISECONDS.toNanos(ms), amount)
        }

        assertFalse(match(38, "106"))
        assertFalse(match(80, "155☄"))
        assertFalse(match(200, "212,645"))
        assertTrue(match(201, "✧1,564,651✧"))
        assertFalse(match(249, "✧4,858,445✧"))
        assertEquals(1_564_651.0, damage.total)
    }

    @Test
    fun criticalSplashFormats() {
        assertEquals(1_470_584.0, criticalSplashDamage("✧1,470,584✧❤"))
        assertEquals(1_500_000.0, criticalSplashDamage("✯1.5M✯"))
        assertNull(criticalSplashDamage("1,500,000"))
        assertNull(criticalSplashDamage("✧invalid✧"))
    }

    @Test
    fun killingHitCanGetItsSplashAndNameAfterDeath() {
        val damage = MeleeDamage()
        damage.recordHit(0)
        damage.confirmDeath()
        assertNull(damage.takeDeathTotal(MILLISECONDS.toNanos(50)))

        val splashLoaded = MILLISECONDS.toNanos(850)
        assertTrue(damage.hasHitFor(splashLoaded))
        assertNull(damage.takeDeathTotal(MILLISECONDS.toNanos(1_500)))
        assertTrue(damage.matchSplash(splashLoaded, 3_000_000.0))
        assertEquals(3_000_000.0, damage.takeDeathTotal(MILLISECONDS.toNanos(1_600)))
        damage.confirmDeath()
        assertNull(damage.takeDeathTotal(MILLISECONDS.toNanos(1_650)))
    }

    @Test
    fun unmatchedHitExpiresAndPreservesEarlierDamage() {
        val damage = MeleeDamage()
        damage.recordHit(0)
        assertTrue(damage.matchSplash(MILLISECONDS.toNanos(50), 30_000_000.0))
        assertFalse(damage.matchSplash(MILLISECONDS.toNanos(60), 30_000_000.0))
        damage.recordHit(MILLISECONDS.toNanos(100))
        assertNull(damage.takeDeathTotal(MILLISECONDS.toNanos(110)))
        damage.confirmDeath()
        assertNull(damage.takeDeathTotal(MILLISECONDS.toNanos(120)))
        assertEquals(30_000_000.0, damage.takeDeathTotal(MILLISECONDS.toNanos(2_001)))
    }

    @Test
    fun deathWithoutAPersonalHitProducesNoReport() {
        val damage = MeleeDamage()
        damage.confirmDeath()
        damage.recordHit(MILLISECONDS.toNanos(10))
        assertFalse(damage.matchSplash(MILLISECONDS.toNanos(20), 3_000_000.0))
        assertNull(damage.takeDeathTotal(MILLISECONDS.toNanos(30)))
    }
}
