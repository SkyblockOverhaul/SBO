package net.sbo.mod.diana.highlight

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.minecraft.util.ARGB
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.DianaMobDetect
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.utils.events.DianaEvents
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.render.RenderUtils3D
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Draws a box around Diana mobs and a tracer to the nearest one. Of the common mobs only your own get one, in a party
 * everything would be a box otherwise.
 *
 * Walls cut the box off, other players don't: with one in front of the mob it is drawn over everything.
 */
@SboModule
object ExtraHighlight : LevelRenderEvents.CollectSubmits {
    private const val LINE_MIN_DISTANCE = 3.0
    private const val BOX_MARGIN = 0.1
    /** The bottom stays above the ground, which would hide it. */
    private const val BOTTOM_MARGIN = 0.02
    /** How close to the line of sight another player counts as in front of the mob. */
    private const val PLAYER_MARGIN = 0.4

    private const val DIG_DISTANCE = 8.0
    private const val COCOON_DISTANCE = 20.0
    /** The mob can show up a moment before the message. */
    private val MOB_LEAD_NS = TimeUnit.MILLISECONDS.toNanos(1500L)
    private val DIG_WINDOW_NS = TimeUnit.SECONDS.toNanos(3L)

    private const val BODY_MAX_ID_OFFSET = 5
    private const val BODY_MAX_SIDE = 3.0
    private const val BODY_MAX_BELOW = 6.0

    /** A mob you dug out whose name stands are not known yet, [left] of them are missing. */
    private class Dig(val mob: String, val pos: Vec3, val timeNs: Long, fromCocoon: Boolean) {
        val group = ExtraHighlightMob.of(mob)
        val windowNs = if (fromCocoon) DianaMobDetect.COCOON_HATCH_WINDOW_NS else DIG_WINDOW_NS
        val distance = if (fromCocoon) COCOON_DISTANCE else DIG_DISTANCE
        var left = if (group == ExtraHighlightMob.LYNX) 2 else 1

        fun matches(mob: DianaMobDetect.LiveMob): Boolean =
            mob.loadTimeNs - timeNs in -MOB_LEAD_NS..windowNs && mob.loadPos.distanceTo(pos) <= distance &&
                if (group == ExtraHighlightMob.LYNX) ExtraHighlightMob.of(mob.name) == group else this.mob in mob.name
    }

    private class Shown(val stand: ArmorStand) {
        var body: LivingEntity? = null
    }

    private class Drawn(val mob: Shown, val box: AABB, val visible: Boolean)

    private val digs = mutableListOf<Dig>()
    private val own = mutableSetOf<UUID>()
    /** By the id of the name stand. */
    private val tracked = mutableMapOf<Int, Shown>()
    private var shown: List<Shown> = emptyList()

    fun init() {
        Register.onTick { update() }
        LevelRenderEvents.COLLECT_SUBMITS.register(this)
    }

    internal fun shownStands(): List<ArmorStand> = shown.map { it.stand }

    internal fun onMobDug(mob: String, fromCocoon: Boolean) {
        if (!RareMobs.extraHighlight || ExtraHighlightMob.of(mob) == ExtraHighlightMob.RARE) return
        val player = mc.player ?: return
        val pos = if (fromCocoon) player.position() else DianaEvents.lastBlockClicked?.center()?.toVec3d() ?: player.position()
        digs += Dig(mob, pos, System.nanoTime(), fromCocoon)
    }

    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) = clear()

    private fun clear() {
        if (digs.isNotEmpty()) digs.clear()
        if (own.isNotEmpty()) own.clear()
        if (tracked.isNotEmpty()) tracked.clear()
        if (shown.isNotEmpty()) shown = emptyList()
    }

    private fun update() {
        if (!RareMobs.extraHighlight || mc.player == null || !World.isInHub()) return clear()

        val groups = RareMobs.extraHighlightMobs
        val now = System.nanoTime()
        val mobs = DianaMobDetect.getLiveMobs()
        findOwn(mobs, now)

        val wanted = mobs.filterTo(mutableListOf()) { mob ->
            val group = ExtraHighlightMob.of(mob.name)
            group in groups && (group == ExtraHighlightMob.RARE || mob.stand.uuid in own)
        }
        tracked.keys.retainAll(wanted.mapTo(HashSet()) { it.stand.id })
        for (mob in wanted) {
            val entry = tracked.getOrPut(mob.stand.id) { Shown(mob.stand) }
            if (entry.body?.let { canBeBody(it, mob.stand) } != true) entry.body = findBody(mob.stand)
        }
    }

    private fun findOwn(mobs: List<DianaMobDetect.LiveMob>, now: Long) {
        for (dig in digs) {
            mobs.asSequence()
                .filter { it.stand.uuid !in own && dig.matches(it) }
                .sortedBy { it.loadPos.distanceToSqr(dig.pos) }
                .take(dig.left)
                .toList()
                .forEach {
                    own += it.stand.uuid
                    dig.left--
                }
        }
        // The name of a stand comes up to a second after it
        digs.removeIf { it.left == 0 || now - it.timeNs > it.windowNs + MOB_LEAD_NS }
    }

    /** Hypixel spawns a mob and its name stand together, so the mob usually has the id right before the stand's. */
    private fun findBody(stand: ArmorStand): LivingEntity? {
        val level = mc.level ?: return null
        for (offset in 1..BODY_MAX_ID_OFFSET) {
            for (id in intArrayOf(stand.id - offset, stand.id + offset)) {
                (level.getEntity(id) as? LivingEntity)?.takeIf { canBeBody(it, stand) }?.let { return it }
            }
        }
        val area = AABB.ofSize(stand.position(), BODY_MAX_SIDE * 2, BODY_MAX_BELOW * 2, BODY_MAX_SIDE * 2)
        return level.getEntitiesOfClass(LivingEntity::class.java, area) { canBeBody(it, stand) }
            .minByOrNull { it.distanceToSqr(stand) }
    }

    private fun canBeBody(entity: LivingEntity, stand: ArmorStand): Boolean {
        // Real players have a version 4 uuid, the ones Hypixel makes for its mobs don't
        if (entity is ArmorStand || entity === mc.player || entity is Player && entity.uuid.version() == 4) return false
        if (entity.isRemoved || entity.isDeadOrDying) return false
        val dx = entity.x - stand.x
        val dz = entity.z - stand.z
        return dx * dx + dz * dz <= BODY_MAX_SIDE * BODY_MAX_SIDE && stand.y - entity.y in -1.0..BODY_MAX_BELOW
    }

    override fun collectSubmits(context: LevelRenderContext) {
        if (tracked.isEmpty()) {
            if (shown.isNotEmpty()) shown = emptyList()
            return
        }
        val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
        val camera = mc.gameRenderer.mainCamera().position()
        val boxes = tracked.values.asSequence()
            .filter { !it.stand.isRemoved }
            .map { mob -> boxOf(mob, partialTick).let { Drawn(mob, it, canSee(camera, it)) } }
            .sortedBy { it.box.center.distanceToSqr(camera) }
            .toList()
        val visible = boxes.filter { it.visible }
        shown = visible.map { it.mob }

        val style = RareMobs.extraHighlightStyle
        val rgb = RareMobs.ExtraHighlightColor
        val fill = if (style.filled) RareMobs.extraHighlightFill / 100f else 0f
        val outline = if (style.outlined) RareMobs.extraHighlightLineWidth.toFloat() else 0f
        val lines = when (RareMobs.extraHighlightTracers) {
            ExtraHighlightTracers.OFF -> 0
            ExtraHighlightTracers.NEAREST -> 1
            ExtraHighlightTracers.ALL -> visible.size
        }
        for (drawn in boxes) {
            val overPlayers = isBehindPlayer(camera, drawn)
            if (overPlayers && !drawn.visible) continue
            RenderUtils3D.drawEntityBox(context, drawn.box, rgb, fill, outline, style.edgePart, throughWalls = overPlayers)
        }
        for (drawn in visible.take(lines)) {
            val center = drawn.box.center
            if (center.distanceToSqr(camera) <= LINE_MIN_DISTANCE * LINE_MIN_DISTANCE) continue
            RenderUtils3D.drawLineFromCrosshair(context, center, ARGB.opaque(rgb), RareMobs.extraHighlightTracerWidth.toFloat())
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

    private fun canSee(camera: Vec3, box: AABB): Boolean {
        val player = mc.player ?: return false
        val level = mc.level ?: return false
        // A bit inside, the edge of a mob against a wall is in that wall
        val inner = box.inflate(-BOX_MARGIN * 2)
        val center = inner.center
        fun free(x: Double, y: Double, z: Double): Boolean {
            val hit = level.clip(ClipContext(camera, Vec3(x, y, z), ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player))
            return hit.type == HitResult.Type.MISS
        }
        return free(center.x, center.y, center.z) || free(center.x, inner.maxY, center.z) || free(center.x, inner.minY, center.z) ||
            free(inner.minX, center.y, inner.minZ) || free(inner.maxX, center.y, inner.maxZ) ||
            free(inner.minX, center.y, inner.maxZ) || free(inner.maxX, center.y, inner.minZ)
    }

    private fun boxOf(mob: Shown, partialTick: Float): AABB {
        val body = mob.body
        if (body == null) {
            val top = mob.stand.getPosition(partialTick)
            return AABB(top.x - 0.4, top.y - 2.0, top.z - 0.4, top.x + 0.4, top.y, top.z + 0.4)
        }
        val box = body.boundingBox.move(body.getPosition(partialTick).subtract(body.position()))
        return box.inflate(BOX_MARGIN).setMinY(box.minY + BOTTOM_MARGIN)
    }
}
