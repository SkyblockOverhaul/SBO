package net.sbo.mod.test

import net.sbo.mod.diana.GriffinRarity
import net.sbo.mod.diana.RareMob
import net.sbo.mod.diana.ShurikenProfit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShurikenProfitTest {
    @Test
    fun mythicGainsPerTag() {
        val inq = ShurikenProfit.gains(RareMob.INQ, 250, GriffinRarity.MYTHIC)
        assertEquals(80_000.0, inq.getValue("CHIMERA") * 64_000_000, 1e-8)
        assertEquals(1.6, inq.getValue("ANCIENT_CLAW"))
        assertEquals(0.8, inq.getValue("ENCHANTED_GOLD"))
        assertEquals(0.05, inq.getValue("ENCHANTED_ANCIENT_CLAW"))
        assertEquals(0.000001, inq.getValue("MYTHOLOGICAL_DYE"), 1e-12)
        val king = ShurikenProfit.gains(RareMob.KING, 250, GriffinRarity.MYTHIC)
        assertEquals(0.00125, king.getValue("CROWN_OF_GREED"), 1e-12)
        assertEquals(0.000375, king.getValue("SHIMMERING_WOOL"), 1e-12)
        val manti = ShurikenProfit.gains(RareMob.MANTICORE, 250, GriffinRarity.MYTHIC)
        assertEquals(0.000375, manti.getValue("MANTI_CORE"), 1e-12)
        assertEquals(0.00075, manti.getValue("FATEFUL_STINGER"), 1e-12)
        assertEquals(3.2, manti.getValue("ANCIENT_CLAW"))
    }

    @Test
    fun rarityAndCap() {
        for (mob in RareMob.entries) {
            assertTrue(ShurikenProfit.gains(mob, 500, GriffinRarity.MYTHIC).values.all { it == 0.0 })
            assertTrue(ShurikenProfit.gains(mob, 250, GriffinRarity.EPIC).isEmpty())
            val legendary = ShurikenProfit.gains(mob, 250, GriffinRarity.LEGENDARY)
            assertEquals(mob == RareMob.INQ || mob == RareMob.SPHINX, legendary.isNotEmpty())
        }
        val sphinx = ShurikenProfit.gains(RareMob.SPHINX, 498, GriffinRarity.LEGENDARY)
        assertEquals(0.00005, sphinx.getValue("LOOTING_7"), 1e-12)
        assertEquals(0.0001, sphinx.getValue("BRAIN_FOOD"), 1e-12)
    }
}
