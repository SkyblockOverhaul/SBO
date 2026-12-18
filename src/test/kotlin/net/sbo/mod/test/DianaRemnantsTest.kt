package net.sbo.mod.test

import net.sbo.mod.diana.BleedCounter
import net.sbo.mod.diana.DianaMobBodies.isFallenHarpy
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DianaRemnantsTest {
    @Test
    fun onlySuppressAZeroHealthNpcHarpyAfterItsDeathAnimation() {
        assertFalse(isFallenHarpy(19, 0f, 2, "Harpy "))
        assertTrue(isFallenHarpy(20, 0f, 2, "Harpy "))
        assertTrue(isFallenHarpy(1000, 0f, 2, "Harpy"))
        assertFalse(isFallenHarpy(20, 3750000f, 2, "Harpy "))
        assertFalse(isFallenHarpy(20, 0f, 4, "Harpy"))
        assertFalse(isFallenHarpy(20, 0f, 2, "Minotaur"))
    }

    @Test
    fun onlyRecognizeTheMinotaurCounter() {
        assertTrue(BleedCounter.matches("☣ Bleeds: -"))
        assertTrue(BleedCounter.matches("§c☣ §fBleeds: §712"))
        assertTrue(BleedCounter.matches("☣ Bleeds: 0"))
        assertFalse(BleedCounter.matches(null))
        assertFalse(BleedCounter.matches("Other ☣ Bleeds: -"))
        assertFalse(BleedCounter.matches("☣ Bleeds: 1 more"))
    }

    @Test
    fun waitForAContinuousAbsenceAndRestoreOnReturn() {
        val counter = BleedCounter(290)
        counter.update(389, false)
        assertFalse(counter.hidden)
        counter.update(390, true)
        counter.update(489, false)
        assertFalse(counter.hidden)
        counter.update(490, false)
        assertTrue(counter.hidden)
        counter.update(491, true)
        assertFalse(counter.hidden)
    }

    @Test
    fun allowTrailingAndElevatedCountersButExcludeDistantMinotaurs() {
        assertTrue(BleedCounter.near(0.0, -0.35, 0.0))
        assertTrue(BleedCounter.near(4.0, -5.0, 0.0))
        assertFalse(BleedCounter.near(3.0, 0.0, 3.0))
        assertFalse(BleedCounter.near(0.0, 6.0, 0.0))
        assertFalse(BleedCounter.near(28.78, -7.26, -61.37))
    }
}
