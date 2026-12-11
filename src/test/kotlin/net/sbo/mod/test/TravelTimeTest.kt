package net.sbo.mod.test

import net.sbo.mod.diana.burrows.TravelTime
import net.sbo.mod.utils.math.SboVec
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TravelTimeTest {
    @Test
    fun `flying over the Hub's hills and trees takes longer than over flat ground`() {
        // 1.02 + 0.0061 per block, plus the high ground and tree tops of the bundled Hub surface on the way
        assertEquals(2.570963, TravelTime.defaultFlySeconds(SboVec(0.5, 77.0, -0.5), SboVec(-200.0, 70.0, 60.0)), 1e-6)
        assertEquals(2.174966, TravelTime.defaultFlySeconds(SboVec(-250.0, 130.0, 45.0), SboVec(-150.0, 72.0, -100.0)), 1e-6)
        assertEquals(1.933742, TravelTime.defaultFlySeconds(SboVec(44.5, 119.0, 93.5), SboVec(150.0, 74.0, 40.0)), 1e-6)
        assertEquals(2.406887, TravelTime.defaultFlySeconds(SboVec(-100.0, 72.0, 80.0), SboVec(-20.0, 72.0, -60.0)), 1e-6)
    }

    @Test
    fun `flying outside the Hub surface counts the blocks only`() {
        assertEquals(1.02 + 0.0061 * 100, TravelTime.defaultFlySeconds(SboVec(2000.0, 70.0, 0.0), SboVec(2100.0, 70.0, 0.0)), 1e-9)
    }
}
