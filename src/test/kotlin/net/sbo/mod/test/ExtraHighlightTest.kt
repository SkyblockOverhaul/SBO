package net.sbo.mod.test

import net.minecraft.world.phys.Vec3
import net.sbo.mod.diana.RareMob
import net.sbo.mod.diana.highlight.DugMob
import net.sbo.mod.diana.highlight.MobBodies
import net.sbo.mod.diana.highlight.MobBodies.Body
import net.sbo.mod.diana.highlight.MobBodies.Plate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID
import java.util.concurrent.TimeUnit

class ExtraHighlightTest {
    private val mine = UUID(0, 1)
    private val other = UUID(0, 2)
    private val third = UUID(0, 3)
    private val start = TimeUnit.SECONDS.toNanos(10L)
    private val tick = TimeUnit.MILLISECONDS.toNanos(50L)
    private val settle = TimeUnit.MILLISECONDS.toNanos(500L)

    @Test
    fun aHarpyThatIsOneTickEarlierDoesNotTakeTheDig() {
        val dug = DugMob("Harpy", start)
        dug.observeCandidate(other, 5.0, start, start)
        assertEquals(emptyList<UUID>(), dug.takeMatches(start, emptySet()))

        dug.observeCandidate(mine, 1.0, start + tick, start + tick)
        assertEquals(listOf(mine), dug.takeMatches(start + settle, emptySet()))
        assertTrue(dug.isOver(start + settle))
    }

    @Test
    fun twoHarpiesOnConsecutiveTicksAtTheSameDistanceStayUnclaimed() {
        val dug = DugMob("Harpy", start)
        dug.observeCandidate(other, 2.0, start, start)
        dug.observeCandidate(mine, 2.0, start + tick, start + tick)

        assertEquals(emptyList<UUID>(), dug.takeMatches(start + 2 * settle, emptySet()))
        assertEquals(listOf(mine), dug.takeMatches(start + 2 * settle, setOf(other)))
    }

    @Test
    fun theLoadTimeDecidesBetweenTwoCloseHarpies() {
        val dug = DugMob("Harpy", start)
        dug.observeCandidate(other, 2.0, start - 20 * tick, start)
        dug.observeCandidate(mine, 2.5, start + tick, start + tick)

        assertEquals(listOf(mine), dug.takeMatches(start + settle, emptySet()))
    }

    @Test
    fun bothLynxesAreYoursAndAThirdOneIsNot() {
        val dug = DugMob("Siamese Lynxes", start)
        dug.observeCandidate(third, 6.0, start, start)
        dug.observeCandidate(mine, 1.0, start, start)
        dug.observeCandidate(other, 2.0, start, start)

        assertEquals(setOf(mine, other), dug.takeMatches(start + settle, emptySet()).toSet())
        assertTrue(dug.isOver(start + settle))
    }

    @Test
    fun theSecondLynxCanComeLater() {
        val dug = DugMob("Siamese Lynxes", start)
        dug.observeCandidate(mine, 1.0, start, start)
        assertEquals(listOf(mine), dug.takeMatches(start + settle, emptySet()))
        assertFalse(dug.isOver(start + settle))

        dug.observeCandidate(other, 1.0, start + settle, start + settle)
        assertEquals(emptyList<UUID>(), dug.takeMatches(start + settle + tick, setOf(mine)))
        assertEquals(listOf(other), dug.takeMatches(start + 2 * settle, setOf(mine)))
    }

    @Test
    fun aStandFromBeforeTheCocoonCannotHatchFromIt() {
        assertFalse(DugMob("Harpy", start, fromCocoon = true).canMatch("Harpy", start - tick, 1.0))
        assertTrue(DugMob("Harpy", start, fromCocoon = true).canMatch("Harpy", start + tick, 1.0))
        assertTrue(DugMob("Harpy", start).canMatch("Harpy", start - tick, 1.0))
    }

    private fun at(x: Double, y: Double = 0.0) = Vec3(x, y, 0.0)

    @Test
    fun twoPlatesThatCompeteForOneBodyGetNone() {
        val plates = listOf(Plate(100, at(0.0, 2.0)), Plate(200, at(1.0, 2.0)))
        assertEquals(emptyMap<Int, Int>(), MobBodies.match(plates, listOf(Body(50, at(0.5)))))
    }

    @Test
    fun aBodyNextToAPlateByIdIsNotSharedWithAnotherPlate() {
        val plates = listOf(Plate(200, at(0.1, 2.0)), Plate(101, at(1.0, 2.0)))
        assertEquals(mapOf(101 to 100), MobBodies.match(plates, listOf(Body(100, at(0.0)))))
    }

    @Test
    fun theRightBodyReplacesAnUnrelatedOneOnceItLoads() {
        val plates = listOf(Plate(101, at(0.0, 2.0)))
        val unrelated = Body(50, at(0.5))
        assertEquals(mapOf(101 to 50), MobBodies.match(plates, listOf(unrelated)))
        assertEquals(mapOf(101 to 100), MobBodies.match(plates, listOf(unrelated, Body(100, at(1.0)))))
    }

    @Test
    fun twoBodiesAtAboutTheSameDistanceAreAmbiguous() {
        val plates = listOf(Plate(100, at(0.0, 2.0)))
        assertEquals(emptyMap<Int, Int>(), MobBodies.match(plates, listOf(Body(50, at(0.5)), Body(60, at(-0.6)))))
        assertEquals(mapOf(100 to 50), MobBodies.match(plates, listOf(Body(50, at(0.5)), Body(60, at(-2.0)))))
    }

    @Test
    fun theKindOfMobHasToFit() {
        val lynx = listOf(Plate(101, at(0.0, 1.0), isLynx = true))
        assertEquals(emptyMap<Int, Int>(), MobBodies.match(lynx, listOf(Body(100, at(0.0)))))
        assertEquals(mapOf(101 to 99), MobBodies.match(lynx, listOf(Body(100, at(0.0)), Body(99, at(0.0), isCat = true))))

        val king = listOf(Plate(101, at(0.0, 2.0), rareMob = RareMob.KING))
        assertEquals(emptyMap<Int, Int>(), MobBodies.match(king, listOf(Body(100, at(0.0), rareMob = RareMob.INQ))))
    }
}
