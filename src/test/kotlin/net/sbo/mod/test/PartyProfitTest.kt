package net.sbo.mod.test

import net.sbo.mod.diana.DianaSpawns
import net.sbo.mod.diana.PartyProfit
import net.sbo.mod.diana.PartySettings
import net.sbo.mod.diana.RareMob
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PartyProfitTest {
    private val example = PartySettings(700.0, 49.5)
    private fun calculator(settings: PartySettings = example) = PartyProfit(settings, 0.3) {
        when (it) {
            "CHIMERA" -> 22000000L
            "FAKE_SHURIKEN" -> 80000L
            else -> 1L
        }
    }

    @Test
    fun weightedTrackingAndTimeBudget() {
        assertEquals(75.0 / 5780, DianaSpawns.chances(0.0).getValue(RareMob.INQ), 1e-12)
        assertEquals(15 * 1.495 / 5869.1, DianaSpawns.chances(49.5).getValue(RareMob.KING), 1e-12)
        val model = calculator()
        val solo = model.result(1)!!
        assertEquals(700.0, solo.bph)
        assertEquals(21.664267, solo.ownCount, 1e-6)
        assertEquals(0.0, solo.visits)
        val expected = listOf(700.0, 631.586, 599.059, 569.718, 543.117, 518.889)
        for (size in 1..6) {
            val row = model.result(size)!!
            assertEquals(expected[size - 1], row.bph, 0.001)
            assertEquals(row.ownCount * (size - 1), row.shares, 1e-8)
            assertEquals(row.ownProfit * (size - 1) / 5, row.shareProfit, 1e-8)
            assertEquals(row.ownProfit + row.shareProfit + row.commonProfit + row.treasureProfit +
                row.coinProfit - row.expenses, row.total, 1e-7)
        }
    }

    @Test
    fun filtersAndMissedTags() {
        val s = example.copy(attend = setOf(RareMob.INQ), partnerBph = 540.0, partnerTracking = 20.0,
            shurikens = true, attendance = 0.8)
        val row = calculator(s).result(6)!!
        val missed = calculator(s.copy(success = 0.0)).result(6)!!
        assertEquals(row.bph, missed.bph)
        assertEquals(row.expenses, missed.expenses)
        assertEquals(0.0, missed.shareProfit)
        assertEquals(0.0, row.shared(RareMob.KING))
        assertTrue(row.spawned(RareMob.KING) > 0)
        assertEquals(row.calls(RareMob.INQ) * 0.8, row.visits, 1e-8)
        assertEquals(3600.0, row.bph * 3600 / 700 + row.ownCount * 8 + row.visits * 10, 1e-8)
        val skip = calculator(s.copy(attend = emptySet())).result(6)!!
        assertEquals(0.0, skip.visits)
        assertTrue(skip.bph > row.bph)
        assertEquals(80000 * skip.ownCount, skip.expenses)
    }

    @Test
    fun fractionalStatsAndLoot() {
        val row = calculator(example.copy(mf = 498.5, shurikens = true)).result(6)!!
        val rolls = row.spawned(RareMob.INQ) + row.shared(RareMob.INQ) / 5
        assertEquals(rolls * 0.025 * 6, row.expected(RareMob.INQ).getValue("CHIMERA"), 1e-10)
        val untagged = calculator(example.copy(mf = 498.5)).result(6)!!
        assertEquals(rolls * 0.025 * 5.985, untagged.expected(RareMob.INQ).getValue("CHIMERA"), 1e-10)
    }

    @Test
    fun fishIsCountedOnce() {
        fun solo(crown: Boolean, fish: Boolean) = calculator(example.copy(crown = crown, fish = fish)).result(1)!!
        val leveling = solo(true, true)
        val noFish = solo(true, false)
        assertEquals(13300000.0, leveling.progress - noFish.progress, 1e-7)
        assertEquals(3990000.0, leveling.coinProfit - noFish.coinProfit, 1e-7)
        assertEquals(2660000.0, solo(false, true).coinProfit - solo(false, false).coinProfit, 1e-7)
        assertEquals(0.0, solo(false, true).progress)
    }

    @Test
    fun thresholdsAndUnavailablePrices() {
        val model = calculator()
        assertEquals(0.0, model.result(6, partnerBph = model.minimumBph(6)!!)!!.delta, 10.0)
        assertEquals(0.0, model.result(6, seconds = model.maximumSeconds(6)!!)!!.delta, 10.0)
        assertNull(calculator(example.copy(attend = emptySet())).minimumBph(6))
        val partial = PartyProfit(example, null) { 0L }
        assertTrue("CHIMERA" in partial.unavailable)
        assertTrue("Crown price spread" in partial.unavailable)
    }
}
