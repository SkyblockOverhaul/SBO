package net.sbo.mod.test

import net.sbo.mod.diana.burrows.BurrowType
import net.sbo.mod.settings.categories.Burrows
import net.sbo.mod.utils.waypoint.Waypoint
import net.sbo.mod.utils.waypoint.WaypointKind.SPADE_SPOT
import org.junit.jupiter.api.parallel.Isolated
import net.sbo.mod.utils.waypoint.WaypointBuckets
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import net.sbo.mod.utils.waypoint.WaypointKind.ARROW_GUESS
import net.sbo.mod.utils.waypoint.WaypointKind.ARROW_SUB_GUESS
import net.sbo.mod.utils.waypoint.WaypointKind.SPADE_GUESS

@Isolated
class WaypointKindTest {
    @Test
    fun `settings hide existing and newly restored waypoints without clearing invalid arrows`() {
        val arrow = Waypoint("Guess", 1.0, 75.0, 0.0, ARROW_GUESS)
        val sub = Waypoint("Possible", 2.0, 75.0, 0.0, ARROW_SUB_GUESS)
        val spade = Waypoint("Guess", 3.0, 75.0, 0.0, SPADE_GUESS)
        val spot = Waypoint("Spot", 4.0, 75.0, 0.0, SPADE_SPOT)
        val known = Waypoint(BurrowType.UNKNOWN, 5.0, 75.0, 0.0)
        val all = listOf(arrow, sub, spade, spot, known)
        try {
            Burrows.arrowGuess = false
            arrow.hidden = false
            assertEquals(listOf(arrow, sub), all.filter { it.hidden })
            Burrows.spadeGuess = false
            assertEquals(listOf(known), all.filterNot { it.hidden })
            Burrows.closeBurrowDetection = false
            assertEquals(all, all.filter { it.hidden })
            assertEquals(true, Waypoint(BurrowType.START, 6.0, 75.0, 0.0).hidden)
            arrow.hidden = true
        } finally {
            Burrows.arrowGuess = true
            Burrows.spadeGuess = true
            Burrows.closeBurrowDetection = true
        }
        assertEquals(listOf(arrow), all.filter { it.hidden })
    }

    @Test
    fun `render buckets retain first insertion order while equal distance targets prefer known then arrow then spade`() {
        val buckets = WaypointBuckets()
        val spade = Waypoint("Spade Guess", 0.0, 75.0, 1.0, SPADE_GUESS)
        val arrow = Waypoint("Guess", 1.0, 75.0, 0.0, ARROW_GUESS)
        val sub = Waypoint("Possible", 0.0, 75.0, 0.0, ARROW_SUB_GUESS)
        val known = Waypoint(BurrowType.UNKNOWN, -1.0, 75.0, 0.0)
        val secondArrow = Waypoint("Guess", 0.0, 75.0, -1.0, ARROW_GUESS)
        listOf(spade, arrow, sub, known, secondArrow).forEach(buckets::add)

        fun renderOrder() = buildList { buckets.forEachBucket { addAll(it) } }
        val expected = listOf(spade, arrow, secondArrow, sub, known)
        assertEquals(expected, renderOrder())
        buckets[SPADE_GUESS]!!.clear()
        buckets.add(spade)
        assertEquals(expected, renderOrder())
        assertEquals(listOf(known, arrow, secondArrow, spade), buckets.visibleTargets())
        known.hidden = true
        assertEquals(listOf(arrow, secondArrow, spade), buckets.visibleTargets())
    }

    @Test
    fun `an identical label does not give a guess a burrow type`() {
        val known = Waypoint(BurrowType.UNKNOWN, 0.0, 75.0, 0.0)
        val arrow = Waypoint("Guess", 0.0, 75.0, 0.0, ARROW_GUESS)
        assertEquals(arrow.text, known.text)
        assertEquals(BurrowType.UNKNOWN, known.burrowType)
        assertNull(arrow.burrowType)
        known.burrowType = BurrowType.TREASURE
        assertEquals("Treasure", known.text)
    }
}
