package net.sbo.mod.diana.highlight

import net.minecraft.world.phys.Vec3
import net.sbo.mod.diana.RareMob
import kotlin.math.abs
import kotlin.math.hypot

/** Finds the mob below each name stand. A mob belongs to one stand only, and to none when it could be either's. */
internal object MobBodies {
    class Plate(val id: Int, val pos: Vec3, val isLynx: Boolean = false, val rareMob: RareMob? = null)
    /** [rareMob] is what the mob itself is called, most have no name of their own. */
    class Body(val id: Int, val pos: Vec3, val isCat: Boolean = false, val rareMob: RareMob? = null)
    private class Pair(val plate: Plate, val body: Body) {
        val idOffset = abs(plate.id - body.id)
        val distance = hypot(plate.pos.x - body.pos.x, plate.pos.z - body.pos.z)
    }

    private const val MAX_ID_OFFSET = 5
    const val MAX_SIDE = 3.0
    const val MAX_BELOW = 6.0
    private const val MAX_ABOVE = 1.0
    /** Closer than this two distances don't tell which one is right. */
    private const val MARGIN = 1.0

    /** The id of the body by the id of its plate. [plates] should have all known mobs, not only the wanted ones. */
    fun match(plates: List<Plate>, bodies: List<Body>): Map<Int, Int> {
        val pairs = plates.flatMap { plate -> bodies.filter { fits(plate, it) }.map { Pair(plate, it) } }
        val matches = mutableMapOf<Int, Int>()
        val taken = mutableSetOf<Int>()

        // Hypixel spawns a mob and its name stand together, so the mob usually has the id right before the stand's
        for (pair in pairs.filter { it.idOffset <= MAX_ID_OFFSET }.sortedWith(compareBy({ it.idOffset }, { it.body.id > it.plate.id }))) {
            if (pair.plate.id in matches || pair.body.id in taken) continue
            matches[pair.plate.id] = pair.body.id
            taken += pair.body.id
        }

        val open = pairs.filter { it.plate.id !in matches && it.body.id !in taken }
        for (pair in open) {
            val isClear = open.none {
                it !== pair && (it.plate === pair.plate || it.body === pair.body) && it.distance - pair.distance < MARGIN
            }
            if (isClear) matches[pair.plate.id] = pair.body.id
        }
        return matches
    }

    private fun fits(plate: Plate, body: Body): Boolean {
        if (plate.isLynx && !body.isCat) return false
        if (body.rareMob != null && body.rareMob != plate.rareMob) return false
        return hypot(plate.pos.x - body.pos.x, plate.pos.z - body.pos.z) <= MAX_SIDE &&
            plate.pos.y - body.pos.y in -MAX_ABOVE..MAX_BELOW
    }
}
