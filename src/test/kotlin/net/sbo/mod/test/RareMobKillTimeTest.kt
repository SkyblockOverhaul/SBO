package net.sbo.mod.test

import net.sbo.mod.diana.RareMobKillTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RareMobKillTimeTest {
    private fun preciseTime(ns: Long) = RareMobKillTime.formatKillTime(ns, showHundredths = true)

    @Test
    fun onlyCountsFasterDisplayedTimes() {
        val previousBest = preciseTime(2_140_000_000L)
        val sameDisplayedTime = preciseTime(2_135_000_000L)
        val fasterDisplayedTime = preciseTime(2_134_999_999L)

        assertFalse(RareMobKillTime.isFasterKillTime(sameDisplayedTime, previousBest))
        assertTrue(RareMobKillTime.isFasterKillTime(fasterDisplayedTime, previousBest))
        assertFalse(RareMobKillTime.isFasterKillTime(previousBest, fasterDisplayedTime))
    }

    @Test
    fun showsHundredthsOnlyBelowTenSeconds() {
        assertEquals("0.05s", preciseTime(50_000_000L))
        assertEquals("9.99s", preciseTime(9_994_000_000L))
        assertEquals("10.00s", preciseTime(9_995_000_000L))
        assertEquals("10.0s", preciseTime(10_000_000_000L))
        assertEquals("10.2s", preciseTime(10_150_000_000L))
    }

    @Test
    fun comparesDisplayedTimesAcrossUnits() {
        assertTrue(RareMobKillTime.isFasterKillTime("59.9s", "1m"))
        assertFalse(RareMobKillTime.isFasterKillTime("60.0s", "1m"))
        assertTrue(RareMobKillTime.isFasterKillTime("59m", "1h 0m"))
        assertTrue(RareMobKillTime.isFasterKillTime("23h 59m", "1d 0h 0m"))
    }

    @Test
    fun parsesPartyKillTimeMessageWithLiteralPrefixAndCapturesFields() {
        val parsed = RareMobKillTime.parseKillTimeMessage(
            "Party > Alice: [SBO] Took 3.2s to kill the Minos Inquisitor!"
        )

        assertEquals("Party > ", parsed?.prefix)
        assertEquals("Alice", parsed?.player)
        assertEquals("3.2s", parsed?.elapsed)
        assertEquals("Minos Inquisitor", parsed?.mob?.display)
    }

    @Test
    fun parsesMessageWithoutOptionalPartySenderPrefix() {
        val parsed = RareMobKillTime.parseKillTimeMessage(
            "Alice: [SBO] Took 3.2s to kill the Minos Inquisitor!"
        )

        assertEquals(null, parsed?.prefix)
        assertEquals("Alice", parsed?.player)
    }

    @Test
    fun rejectsMalformedOrMissingSboPrefix() {
        assertNull(RareMobKillTime.parseKillTimeMessage("Alice: SBO Took 3.2s to kill the Minos Inquisitor!"))
        assertNull(RareMobKillTime.parseKillTimeMessage("Alice: [SB] Took 3.2s to kill the Minos Inquisitor!"))
    }

    @Test
    fun rejectsOtherMobsAndUnrelatedPartyMessages() {
        assertNull(RareMobKillTime.parseKillTimeMessage("Alice: [SBO] Took 3.2s to kill a Zombie!"))
        assertNull(RareMobKillTime.parseKillTimeMessage("Party > Alice: [SBO] Cocooned a Minos Inquisitor!"))
    }

    @Test
    fun parsesNewPartyFormatAndRetainsSenderColor() {
        val parsed = RareMobKillTime.parseKillTimeMessage(
            "§9Party > §7Alice§f:§f [SBO] Manticore killed in §61h 2m§f (cocoon hatch time unavailable)"
        )

        assertEquals("Party > ", parsed?.prefix)
        assertEquals("§7Alice", parsed?.player)
        assertEquals("1h 2m", parsed?.elapsed)
        assertEquals("Manticore", parsed?.mob?.display)
    }

    @Test
    fun rejectsNewPartyFormatWithPersonalBestDetails() {
        assertNull(RareMobKillTime.parseKillTimeMessage(
            "Party > Alice: [SBO] Minos Inquisitor killed in 2.4s · New PB (was 2.5s)"
        ))
    }

    @Test
    fun retainsCocoonHatchSuffixFormat() {
        val parsed = RareMobKillTime.parseKillTimeMessage(
            "Alice: [SBO] Took 3.2s to kill the King Minos! (cocoon hatch: 1.5s)"
        )

        assertEquals("King Minos", parsed?.mob?.display)
        assertEquals("3.2s", parsed?.elapsed)
    }

    @Test
    fun parsesFormattedKillTimeMessage() {
        val parsed = RareMobKillTime.parseKillTimeMessage(
            "§9Party > §9[MVP§c+§9] Alice§f: [SBO] Took 3.2s to kill the King Minos! (cocoon hatch: 1.5s)"
        )

        assertEquals("Party > ", parsed?.prefix)
        assertEquals("§9[MVP§c+§9] Alice", parsed?.player)
        assertEquals("3.2s", parsed?.elapsed)
        assertEquals("King Minos", parsed?.mob?.display)
    }
}
