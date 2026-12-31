package net.sbo.mod.utils.waypoint

import java.util.EnumMap
import net.sbo.mod.utils.waypoint.WaypointKind.ARROW_GUESS
import net.sbo.mod.utils.waypoint.WaypointKind.KNOWN_BURROW
import net.sbo.mod.utils.waypoint.WaypointKind.SPADE_GUESS

/** Fast kind lookups, with the original first-insertion order for rendering and cleanup. */
internal class WaypointBuckets {
    private val byKind = EnumMap<WaypointKind, MutableList<Waypoint>>(WaypointKind::class.java)
    private val ordered = ArrayList<MutableList<Waypoint>>(WaypointKind.entries.size)

    operator fun get(kind: WaypointKind): MutableList<Waypoint>? = byKind[kind]

    fun add(waypoint: Waypoint) {
        // Clearing a kind empties its bucket without changing its place in the render order.
        byKind.getOrPut(waypoint.kind) { mutableListOf<Waypoint>().also(ordered::add) }.add(waypoint)
    }

    inline fun forEachBucket(action: (MutableList<Waypoint>) -> Unit) {
        for (index in ordered.indices) action(ordered[index])
    }

    // Rebuild after cleanup on every update, including updates between ticks. Order breaks distance ties.
    fun visibleTargets(): List<Waypoint> {
        val known = byKind[KNOWN_BURROW].orEmpty()
        val arrows = byKind[ARROW_GUESS].orEmpty()
        val guesses = byKind[SPADE_GUESS].orEmpty()
        val size = known.size + arrows.size + guesses.size
        if (size == 0) return emptyList()
        val targets = ArrayList<Waypoint>(size)
        known.filterTo(targets) { !it.hidden }
        arrows.filterTo(targets) { !it.hidden }
        guesses.filterTo(targets) { !it.hidden }
        return targets
    }
}
