package net.sbo.mod.test

import net.sbo.mod.diana.LootshareDisplay.MeleeDamage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit.MILLISECONDS

class LootshareDamageTest {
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
