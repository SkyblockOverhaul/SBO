package net.sbo.mod.test

import net.minecraft.util.ARGB
import net.sbo.mod.utils.render.FadedSubmits
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Execution
import org.junit.jupiter.api.parallel.ExecutionMode

/** [FadedSubmits] keeps one opacity for the render thread, so these tests must not run at the same time. */
@Execution(ExecutionMode.SAME_THREAD)
class FadedSubmitsTest {
    @Test
    fun `tints are faded and get an extra layer for untinted quads`() {
        FadedSubmits.withOpacity(0.5f) {
            val tints = FadedSubmits.fadeTints(intArrayOf(0xFF112233.toInt()))
            assertArrayEquals(intArrayOf(0x112233, 0xFFFFFF), tints.map { it and 0xFFFFFF }.toIntArray())
            assertTrue(tints.all { ARGB.alpha(it) in 127..128 })
        }
    }

    @Test
    fun `quads without a tint layer use the extra one`() {
        assertEquals(0, FadedSubmits.fadedTintIndex(0, 2))
        assertEquals(2, FadedSubmits.fadedTintIndex(-1, 2))
        assertEquals(2, FadedSubmits.fadedTintIndex(5, 2))
    }

    @Test
    fun `fading ends when submitting throws`() {
        assertThrows(IllegalStateException::class.java) {
            FadedSubmits.withOpacity(0.5f) {
                assertTrue(FadedSubmits.isFading)
                error("broken renderer")
            }
        }
        assertFalse(FadedSubmits.isFading)
    }
}
