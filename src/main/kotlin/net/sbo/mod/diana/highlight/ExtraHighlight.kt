package net.sbo.mod.diana.highlight

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.minecraft.util.ARGB
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.animal.feline.Cat
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.DianaMobDetect
import net.sbo.mod.diana.RareMob
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.utils.events.DianaEvents
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.events.impl.entity.DianaMobDeathEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.render.RenderUtils3D
import java.util.UUID

/**
 * Draws a box around Diana mobs and tracers to them. Of the common mobs only your own get one, in a party everything
 * would be a box otherwise. Walls cut the box off, other players don't.
 */
@SboModule
object ExtraHighlight : LevelRenderEvents.CollectSubmits {
    private const val LINE_MIN_DISTANCE = 3.0
    private const val BOX_MARGIN = 0.1
    /** The bottom stays above the ground, which would hide it. */
    private const val BOTTOM_MARGIN = 0.02
    /** How close to the line of sight another player counts as in front of the mob. */
    private const val PLAYER_MARGIN = 0.4

    private class Shown(val stand: ArmorStand, val body: LivingEntity?)

    private class Drawn(val mob: Shown, val box: AABB)

    /** The mobs you dug out whose name stands are not known yet, with where you dug. */
    private val digs = mutableListOf<Pair<DugMob, Vec3>>()
    private val own = mutableSetOf<UUID>()
    private var tracked: List<Shown> = emptyList()

    fun init() {
        Register.onTick { update() }
        LevelRenderEvents.COLLECT_SUBMITS.register(this)
    }

    internal fun onMobDug(mob: String, fromCocoon: Boolean) {
        if (!RareMobs.extraHighlight || ExtraHighlightMob.of(mob) == ExtraHighlightMob.RARE) return
        val player = mc.player ?: return
        val now = System.nanoTime()
        val digPos = if (fromCocoon) null else DianaEvents.takeRecentSpadeClick(now)?.toVec3d()
        digs += DugMob(mob, now, fromCocoon) to (digPos ?: player.position())
    }

    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) = clear()

    @SboEvent
    fun onMobDeath(event: DianaMobDeathEvent) {
        own.remove(event.entity.uuid)
    }

    private fun clear() {
        if (digs.isNotEmpty()) digs.clear()
        if (own.isNotEmpty()) own.clear()
        if (tracked.isNotEmpty()) tracked = emptyList()
    }

    private fun update() {
        if (!RareMobs.extraHighlight || mc.player == null || !World.isInHub()) return clear()

        val groups = RareMobs.extraHighlightMobs
        val mobs = DianaMobDetect.getLiveMobs()
        if (digs.isNotEmpty()) findOwn(mobs, System.nanoTime())

        val wanted = mobs.filter { mob ->
            val group = ExtraHighlightMob.of(mob)
            group in groups && (group == ExtraHighlightMob.RARE || mob.stand.uuid in own)
        }
        if (wanted.isEmpty()) {
            tracked = emptyList()
            return
        }
        val bodies = findBodies(mobs)
        tracked = wanted.map { Shown(it.stand, bodies[it.stand.id]) }
    }

    private fun findOwn(mobs: List<DianaMobDetect.LiveMob>, now: Long) {
        for ((dug, pos) in digs) {
            for (mob in mobs) {
                val distance = mob.loadPos.distanceTo(pos)
                if (mob.stand.uuid in own || !dug.canMatch(mob.name, mob.loadTimeNs, distance)) continue
                dug.observeCandidate(mob.stand.uuid, distance, mob.loadTimeNs, now)
            }
            val matches = dug.takeMatches(now, own)
            // One that already died would never be removed again
            mobs.mapNotNullTo(own) { mob -> mob.stand.uuid.takeIf { it in matches } }
        }
        digs.removeIf { (dug, _) -> dug.isOver(now) }
    }

    /** By the id of the name stand. Looked up again every tick, the right mob can load after a wrong one. */
    private fun findBodies(mobs: List<DianaMobDetect.LiveMob>): Map<Int, LivingEntity> {
        val level = mc.level ?: return emptyMap()
        val entities = mutableMapOf<Int, LivingEntity>()
        for (mob in mobs) {
            val area = AABB.ofSize(mob.stand.position(), MobBodies.MAX_SIDE * 2, MobBodies.MAX_BELOW * 2, MobBodies.MAX_SIDE * 2)
            level.getEntitiesOfClass(LivingEntity::class.java, area, ::canBeBody).forEach { entities[it.id] = it }
        }
        val plates = mobs.map {
            MobBodies.Plate(it.stand.id, it.stand.position(), ExtraHighlightMob.of(it) == ExtraHighlightMob.LYNX, it.rareMob)
        }
        val bodies = entities.values.map { MobBodies.Body(it.id, it.position(), it is Cat, RareMob.fromName(it.name.string)) }
        return MobBodies.match(plates, bodies).mapValues { (_, id) -> entities.getValue(id) }
    }

    private fun canBeBody(entity: LivingEntity): Boolean {
        // Real players have a version 4 uuid, the ones Hypixel makes for its mobs don't
        if (entity is ArmorStand || entity === mc.player || entity is Player && entity.uuid.version() == 4) return false
        return !entity.isRemoved && !entity.isDeadOrDying
    }

    override fun collectSubmits(context: LevelRenderContext) {
        if (tracked.isEmpty()) return
        val player = mc.player ?: return
        val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
        val camera = mc.gameRenderer.mainCamera().position()
        val boxes = tracked.filter { !it.stand.isRemoved }.map { Drawn(it, boxOf(it, partialTick)) }

        val style = RareMobs.extraHighlightStyle
        val rgb = RareMobs.ExtraHighlightColor
        val fill = if (style.filled) RareMobs.extraHighlightFill / 100f else 0f
        val outline = if (style.outlined) RareMobs.extraHighlightLineWidth.toFloat() else 0f
        for (drawn in boxes) {
            // Also draws over walls, so only when none covers a part of the mob
            val overPlayers = isBehindPlayer(camera, drawn) && sightPoints(drawn.box).all { canSee(camera, it) }
            RenderUtils3D.drawEntityBox(context, drawn.box, rgb, fill, outline, style.edgePart, throughWalls = overPlayers)
        }

        val lines = when (RareMobs.extraHighlightTracers) {
            ExtraHighlightTracers.OFF -> return
            ExtraHighlightTracers.NEAREST -> 1
            ExtraHighlightTracers.ALL -> boxes.size
        }
        // Not from the camera, third person would pick another mob
        val eyes = player.getEyePosition(partialTick)
        boxes.map { it.box to it.box.center.distanceToSqr(eyes) }
            .filter { (_, distance) -> distance > LINE_MIN_DISTANCE * LINE_MIN_DISTANCE }
            .sortedBy { (_, distance) -> distance }
            .asSequence()
            .filter { (box, _) -> sightPoints(box).any { canSee(camera, it) } }
            .take(lines)
            .forEach { (box, _) ->
                RenderUtils3D.drawLineFromCrosshair(context, box.center, ARGB.opaque(rgb), RareMobs.extraHighlightTracerWidth.toFloat())
            }
    }

    private fun isBehindPlayer(camera: Vec3, drawn: Drawn): Boolean {
        val level = mc.level ?: return false
        val center = drawn.box.center
        return level.players().any { player ->
            player !== mc.player && player !== drawn.mob.body && !player.isInvisible &&
                player.boundingBox.inflate(PLAYER_MARGIN).let { it.intersects(drawn.box) || it.clip(camera, center).isPresent }
        }
    }

    private fun sightPoints(box: AABB): Sequence<Vec3> = sequence {
        // A bit inside, the edge of a mob against a wall is in that wall
        val inner = box.inflate(-BOX_MARGIN * 2)
        val center = inner.center
        yield(center)
        for (y in doubleArrayOf(inner.maxY, inner.minY)) {
            yield(Vec3(center.x, y, center.z))
            for (x in doubleArrayOf(inner.minX, inner.maxX)) for (z in doubleArrayOf(inner.minZ, inner.maxZ)) yield(Vec3(x, y, z))
        }
    }

    private fun canSee(camera: Vec3, point: Vec3): Boolean {
        val player = mc.player ?: return false
        val level = mc.level ?: return false
        return level.clip(ClipContext(camera, point, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player)).type == HitResult.Type.MISS
    }

    private fun boxOf(mob: Shown, partialTick: Float): AABB {
        val body = mob.body
        if (body == null || body.isRemoved) {
            val top = mob.stand.getPosition(partialTick)
            return AABB(top.x - 0.4, top.y - 2.0, top.z - 0.4, top.x + 0.4, top.y, top.z + 0.4)
        }
        val box = body.boundingBox.move(body.getPosition(partialTick).subtract(body.position()))
        return box.inflate(BOX_MARGIN).setMinY(box.minY + BOTTOM_MARGIN)
    }
}
