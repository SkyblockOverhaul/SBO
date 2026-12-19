package net.sbo.mod.test

import net.sbo.mod.diana.DianaRates
import net.sbo.mod.utils.data.configs.diana.DianaItemsData
import net.sbo.mod.utils.data.configs.diana.DianaMobsData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.reflect.full.memberProperties

class DianaRatesTest {
    @Test
    fun `each mob property has the correct direct getter`() {
        val items = DianaItemsData()
        val mobs = DianaMobsData(TOTAL_MOBS = 100)
        for (property in DianaMobsData::class.memberProperties) {
            val sample = mobs.copy()
            DianaMobsData::class.java.getDeclaredField(property.name).apply {
                isAccessible = true
                setInt(sample, 7)
            }
            assertEquals(DianaRates.calcPercentOne(7, sample.TOTAL_MOBS),
                DianaRates.calcPercentOneReflectively(items, sample, property.name), property.name)
        }
    }
}
