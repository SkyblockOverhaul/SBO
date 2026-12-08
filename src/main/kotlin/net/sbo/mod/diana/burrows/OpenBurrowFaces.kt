package net.sbo.mod.diana.burrows

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.tags.BlockTags
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.utils.math.ConvexPolygons
import net.sbo.mod.utils.math.ConvexPolygons.Point

/**
 * Finds the parts of a burrow block a click can reach while a dying mob, which still takes clicks, is in the way.
 *
 * Everything in the way is an axis-aligned box, so what it hides of a block face is a convex shape with straight edges,
 * which is cut out of the face exactly.
 */
object OpenBurrowFaces {
    private const val EPSILON = 1.0e-3

    /** How much of the way to the eye the parts are moved, so boxes drawn on the same block do not cover them. */
    private const val OFFSET = 0.003

    /** What was found for a burrow block while a dying mob is around, see [find]. */
    private class Found {
        var tick = 0
        var eye: Vec3? = null
        var mobs: List<AABB> = emptyList()
        var parts: List<List<Vec3>>? = null
        /** The place [blockers] are from, null before they were needed. */
        var area: AABB? = null
        var blockers: List<AABB> = emptyList()
    }

    private val found = mutableMapOf<BlockPos, Found>()

    /**
     * The open parts of the burrow's faces.
     * @param pos The burrow block.
     * @return The parts, each one the corners of a convex shape, or null if no dying mob hides any of the block.
     */
    fun find(pos: BlockPos): List<List<Vec3>>? {
        val player = mc.player ?: return null
        val level = mc.level ?: return null
        val eye = player.getEyePosition(mc.deltaTracker.getGameTimeDeltaPartialTick(true))
        val block = AABB(pos)
        val reach = player.blockInteractionRange()
        if (block.distanceToSqr(eye) > reach * reach) return null

        val between = block.minmax(AABB(eye, eye))
        val mobs = level.getEntities(player, between.inflate(1.0)) {
            it is LivingEntity && it.isDeadOrDying && it.isPickable
        }.map { it.boundingBox.inflate(it.pickRadius.toDouble()) }
        if (mobs.isEmpty()) return null

        // Not looked at for a tick: what was found is from an earlier mob
        found.values.removeIf { player.tickCount - it.tick !in 0..1 }
        val last = found.getOrPut(pos) { Found() }
        last.tick = player.tickCount
        if (last.eye == eye && last.mobs == mobs) return last.parts

        last.eye = eye
        last.mobs = mobs
        last.parts = openParts(block, eye, mobs) {
            if (last.area?.let { it.contains(between.minPosition) && it.contains(between.maxPosition) } != true) {
                // The eye can move on this far before they are looked up again
                val area = between.inflate(1.0)
                last.area = area
                last.blockers = findBlockers(pos, area, level)
            }
            last.blockers
        }?.map { part -> part.map { it.lerp(eye, OFFSET) } }
        return last.parts
    }

    /**
     * The boxes of the other blocks in the area.
     * Blocks a spade breaks at once are left out, the hit goes on to the block behind them.
     */
    private fun findBlockers(pos: BlockPos, area: AABB, level: ClientLevel): List<AABB> {
        val context = CollisionContext.of(mc.player ?: return emptyList())
        val boxes = mutableListOf<AABB>()
        for (other in BlockPos.betweenClosed(BlockPos.containing(area.minPosition), BlockPos.containing(area.maxPosition))) {
            if (other == pos) continue
            val state = level.getBlockState(other)
            if (state.isAir || state.`is`(BlockTags.MINEABLE_WITH_SHOVEL)) continue
            if (state.getDestroySpeed(level, other) == 0f) continue
            state.getShape(level, other, context).forAllBoxes { minX, minY, minZ, maxX, maxY, maxZ ->
                boxes.add(AABB(minX, minY, minZ, maxX, maxY, maxZ).move(other))
            }
        }
        return boxes
    }

    /**
     * Cuts what the mobs and blockers hide out of the block's faces, null if the mobs hide nothing.
     * @param findBlockers The boxes in the way besides the mobs, only looked up if a mob hides any of the block.
     */
    fun openParts(block: AABB, eye: Vec3, mobs: List<AABB>, findBlockers: () -> List<AABB>): List<List<Vec3>>? {
        // A mob around the eye takes every click
        if (mobs.any { it.contains(eye) }) return emptyList()

        val faces = Direction.entries.map { Face(block, it, eye) }.filter { it.distance > EPSILON }
        val shadows = faces.map { face -> mobs.mapNotNull(face::shadow).filter { face.isHitBy(it) } }
        if (shadows.all { it.isEmpty() }) return null

        val blockers = findBlockers()
        val open = mutableListOf<List<Vec3>>()
        faces.forEachIndexed { i, face ->
            var parts = listOf(face.square)
            for (shadow in shadows[i]) parts = parts.flatMap { ConvexPolygons.subtract(it, shadow) }
            for (blocker in blockers) {
                if (parts.isEmpty()) break
                val shadow = face.shadow(blocker) ?: continue
                parts = parts.flatMap { ConvexPolygons.subtract(it, shadow) }
            }
            parts.mapTo(open, face::toWorld)
        }
        return open
    }

    /** One face of the block as a plane, with u x v pointing along its axis. */
    private class Face(block: AABB, direction: Direction, eye: Vec3) {
        private val axis = direction.axis
        private val uAxis = Direction.Axis.entries[(axis.ordinal + 1) % 3]
        private val vAxis = Direction.Axis.entries[(axis.ordinal + 2) % 3]
        private val sign = direction.axisDirection.step
        private val plane = if (sign > 0) block.max(axis) else block.min(axis)
        private val eyeU = eye.get(uAxis)
        private val eyeV = eye.get(vAxis)

        /** How far the eye is in front of the face. */
        val distance = sign * (eye.get(axis) - plane)
        val square = listOf(
            Point(block.min(uAxis), block.min(vAxis)),
            Point(block.max(uAxis), block.min(vAxis)),
            Point(block.max(uAxis), block.max(vAxis)),
            Point(block.min(uAxis), block.max(vAxis))
        )

        /** What the box hides of this plane from the eye, null if it is not in front of it. */
        fun shadow(box: AABB): List<Point>? {
            val a = sign * (box.min(axis) - plane)
            val b = sign * (box.max(axis) - plane)
            val low = maxOf(minOf(a, b), 0.0)
            val high = minOf(maxOf(a, b), distance - EPSILON)
            if (high - low <= EPSILON) return null

            val corners = ArrayList<Point>(8)
            for (height in doubleArrayOf(low, high)) {
                val scale = distance / (distance - height)
                for (u in doubleArrayOf(box.min(uAxis), box.max(uAxis))) for (v in doubleArrayOf(box.min(vAxis), box.max(vAxis))) {
                    corners.add(Point(eyeU + (u - eyeU) * scale, eyeV + (v - eyeV) * scale))
                }
            }
            return ConvexPolygons.hull(corners)
        }

        /** Whether the shadow covers any of the face. */
        fun isHitBy(shadow: List<Point>): Boolean = ConvexPolygons.overlaps(square, shadow)

        /** The part's corners in the world, counterclockwise as seen from in front of the face. */
        fun toWorld(part: List<Point>): List<Vec3> {
            val corners = part.map { Vec3.ZERO.with(axis, plane).with(uAxis, it.u).with(vAxis, it.v) }
            return if (sign > 0) corners else corners.reversed()
        }
    }
}
