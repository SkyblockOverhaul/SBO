package net.sbo.mod.test

import net.sbo.mod.diana.DianaBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DianaBodyTest {
    private val type = "Minos Inquisitor"
    private val tag = Any()
    private val body = DianaBody<Any>(10, type, 0)

    private fun DianaBody<Any>.sample(tick: Int, x: Double = 0.0, hp: Float = 8e7f, yaw: Float = 0f, riding: Boolean = false) =
        begin(tick, x, 70.0, 0.0, hp, yaw, 0f, 0f, riding)

    private fun tick(now: Int, tagged: Boolean = false, hide: Boolean = true) {
        body.sample(now)
        if (tagged) DianaBody.match(listOf(body), type, tag, 11, 0.0, 72.0, 0.0)
        body.finish(hide)
    }

    @Test
    fun graceAndLiveRecovery() {
        tick(0)
        tick(19)
        assertFalse(body.suspect)
        tick(20)
        assertTrue(body.suspect)
        assertFalse(body.hidden)
        tick(99)
        assertFalse(body.hidden)
        tick(100)
        assertTrue(body.hidden)
        tick(101, hide = false)
        assertFalse(body.hidden)
        tick(102, tagged = true)
        assertFalse(body.suspect)
        assertSame(tag, body.stand)
        tick(141)
        assertFalse(body.suspect)
        tick(142)
        assertTrue(body.suspect)
        assertEquals(40, body.matchAge)
    }

    @Test
    fun delayedSphinxCombatTagRestoresTheModelEvenWithAnUnrelatedId() {
        val sphinx = DianaBody<Any>(50, "Sphinx", 0)
        for (tick in 0..100) {
            sphinx.sample(tick)
            sphinx.finish(true)
            assertEquals(tick == 100, sphinx.hidden)
        }
        sphinx.sample(101)
        DianaBody.match(listOf(sphinx), "Sphinx", tag, 900, 0.0, 72.0, 0.0)
        sphinx.finish(true)
        assertSame(tag, sphinx.stand)
        assertFalse(sphinx.hidden)
        assertFalse(sphinx.suspect)
    }

    @Test
    fun kingNeedsAFullIdleWindowAfterDismountAndLastHitCounter() {
        val king = DianaBody<Any>(60, "King Minos", 0)
        for (tick in 0..250) {
            king.sample(tick, riding = tick <= 110)
            if (tick in 120..150) DianaBody.match(listOf(king), "King Minos", tag, 61, 0.0, 72.0, 0.0)
            king.finish(true)
            assertEquals(tick == 250, king.hidden)
        }
    }

    @Test
    fun activityAndMountsProtectAnUntaggedBody() {
        tick(0)
        tick(101)
        assertTrue(body.hidden)
        body.sample(102, x = 1.0)
        body.finish(true)
        assertFalse(body.hidden)
        body.sample(202, x = 1.0, hp = 7e7f)
        body.finish(true)
        assertFalse(body.suspect)
        body.sample(302, x = 1.0, hp = 7e7f, yaw = 2f)
        body.finish(true)
        assertFalse(body.suspect)
        body.sample(402, x = 1.0, hp = 7e7f, yaw = 2f, riding = true)
        body.finish(true)
        assertFalse(body.suspect)
    }

    @Test
    fun ghostCannotKeepTheStandWhenTheRealMobMovesAway() {
        tick(0, tagged = true)
        val real = DianaBody<Any>(100, type, 1)
        body.sample(1)
        real.sample(1, x = 1.5)
        DianaBody.match(listOf(body, real), type, tag, 11, 1.5, 72.0, 0.0)
        assertSame(tag, real.stand)
        assertNull(body.stand)
        body.finish(true)
        body.sample(102)
        DianaBody.match(listOf(body), type, tag, 11, 5.0, 72.0, 0.0)
        body.finish(true)
        assertTrue(body.hidden)
    }

    @Test
    fun aNewBodyWinsOverAnOldGhostEvenAtTheSamePosition() {
        tick(0)
        tick(100)
        val real = DianaBody<Any>(30, type, 101)
        real.sample(101)
        body.sample(101)
        DianaBody.match(listOf(real, body), type, tag, 11, 0.0, 72.0, 0.0)
        body.finish(true)
        assertSame(tag, real.stand)
        assertNull(body.stand)
        assertTrue(body.suspect)
        assertFalse(body.hidden)
    }

    @Test
    fun indistinguishableBodiesStayVisibleWithoutSharingALabel() {
        val other = DianaBody<Any>(13, type, 0)
        for (now in 0..110) {
            body.sample(now)
            other.sample(now)
            DianaBody.match(listOf(body, other), type, tag, 99, 0.0, 72.0, 0.0)
            for (candidate in listOf(body, other)) {
                candidate.finish(true)
                assertNull(candidate.stand)
                assertFalse(candidate.suspect)
                assertFalse(candidate.hidden)
            }
        }
    }

    @Test
    fun unrelatedOrMisplacedStandsCannotValidateTheBody() {
        tick(0)
        body.sample(100)
        DianaBody.match(listOf(body), "Minos Champion", tag, 11, 0.0, 72.0, 0.0)
        DianaBody.match(listOf(body), type, tag, 11, 0.0, 64.0, 0.0)
        body.finish(true)
        assertTrue(body.hidden)
        body.vetoHide()
        assertFalse(body.hidden)
        tick(199)
        assertFalse(body.hidden)
    }
}
