package net.sbo.mod.test

import net.sbo.mod.diana.burrows.ExpiredChains
import net.sbo.mod.utils.data.configs.sbo.ChainTarget
import net.sbo.mod.utils.math.SboVec
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ExpiredChainsTest {
    private val minute = 60_000L
    private val block = SboVec(-118.0, 73.0, -45.0)

    private fun target(time: Long, x: Int = -118, step: Int = 3) = ChainTarget(x, 73, -45, step, 10, time)

    @Test
    fun `only a target older than 30 minutes is expired`() {
        assertNull(ExpiredChains.expiredAt(listOf(target(0)), block, 29 * minute))
        assertEquals(0L, ExpiredChains.expiredAt(listOf(target(0)), block, 46 * minute))
        assertNull(ExpiredChains.expiredAt(listOf(target(0, x = -117)), block, 46 * minute))
    }

    @Test
    fun `a running chain at the same block is not expired`() {
        assertNull(ExpiredChains.expiredAt(listOf(target(0), target(40 * minute)), block, 46 * minute))
    }

    @Test
    fun `digging drops every block of that chain only`() {
        val others = listOf(target(2, x = 50), target(3, step = 4))
        val targets = listOf(target(1), target(1, x = -60)) + others
        assertEquals(others, ExpiredChains.withoutDug(targets, 3, 10, SboVec(-116.0, 73.0, -45.0)))
        assertEquals(targets, ExpiredChains.withoutDug(targets, 3, 10, SboVec(0.0, 73.0, 100.0)))
    }

    @Test
    fun `seven running chains drop the expired ones`() {
        val running = (1L..7L).map { target(40 * minute + it) }
        assertEquals(running, ExpiredChains.withoutOldOnes(listOf(target(0)) + running, 46 * minute))
        val six = listOf(target(0)) + running.drop(1)
        assertEquals(six, ExpiredChains.withoutOldOnes(six, 46 * minute))
    }
}
