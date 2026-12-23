package net.sbo.mod.diana

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.EntityAttachment
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.Vec3
import net.sbo.mod.SBO.mc
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.events.impl.game.PlayerInteractAction
import net.sbo.mod.utils.events.impl.game.PlayerInteractEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import net.sbo.mod.utils.game.ItemLookup
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.render.RenderUtils3D
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Fire Freeze Timer: counts down above rare mobs in the circle of your own Fire Freeze.
 * The ability makes a circle with a radius of 5 blocks around you. After 5s all mobs inside are frozen for 10s.
 * Its cooldown is 10s, so a right-click during the cooldown is no new circle.
 * Which mobs freeze is decided when the 5s are over. Before that the label shows on the mobs inside the circle right now.
 * Manticore can not be frozen.
 */
@SboModule
object FireFreezeTimer : LevelRenderEvents.CollectSubmits {
    private const val STAFF_ID = "FIRE_FREEZE_STAFF"
    private const val RADIUS_SQ = 5.0 * 5.0
    private const val MAX_HEIGHT_DIFFERENCE = 5.0
    private const val NAME_TAG_GAP = 0.5
    private val DELAY_NS = TimeUnit.SECONDS.toNanos(5L)
    private val FREEZE_NS = TimeUnit.SECONDS.toNanos(10L)
    private val COOLDOWN_NS = TimeUnit.SECONDS.toNanos(10L)
    private val ALERT_LEFT_NS = TimeUnit.SECONDS.toNanos(5L)

    /** A Fire Freeze circle that has not frozen yet. [inside] are the rare mobs in it on the last tick. */
    private class Circle(val center: Vec3, val castNs: Long) {
        var inside: List<ArmorStand> = emptyList()
    }

    /** A rare mob frozen until [untilNs], by its name stand. */
    private class Frozen(val stand: ArmorStand, val untilNs: Long) {
        var alerted = false
    }

    private val circles = mutableListOf<Circle>()
    private val frozen = mutableListOf<Frozen>()
    private var lastCastNs = 0L

    fun init() {
        Register.onTick { update() }
        LevelRenderEvents.COLLECT_SUBMITS.register(this)
    }

    @SboEvent
    fun onUse(event: PlayerInteractEvent) {
        if (event.action != PlayerInteractAction.USE_ITEM || !RareMobs.fireFreezeTimer || !World.isInHub()) return
        val item = event.player.mainHandItem
        if (item.isEmpty || ItemLookup(item).sbId != STAFF_ID) return
        val now = System.nanoTime()
        if (lastCastNs != 0L && now - lastCastNs < COOLDOWN_NS) return
        lastCastNs = now
        circles += Circle(event.player.position(), now)
    }

    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) = clear()

    private fun clear() {
        circles.clear()
        frozen.clear()
        lastCastNs = 0L
    }

    private fun update() {
        if (circles.isEmpty() && frozen.isEmpty()) return
        if (!RareMobs.fireFreezeTimer || !World.isInHub()) {
            clear()
            return
        }
        val now = System.nanoTime()
        val iterator = circles.iterator()
        while (iterator.hasNext()) {
            val circle = iterator.next()
            circle.inside = mobsInside(circle.center)
            if (now - circle.castNs < DELAY_NS) continue
            val until = circle.castNs + DELAY_NS + FREEZE_NS
            for (stand in circle.inside) {
                frozen.removeIf { it.stand === stand }
                frozen += Frozen(stand, until)
            }
            iterator.remove()
        }
        frozen.removeIf { it.untilNs <= now || it.stand.isRemoved }
        frozen.forEach { alert(it, now) }
    }

    private fun mobsInside(center: Vec3): List<ArmorStand> =
        DianaMobDetect.getTrackedRareMobs().mapNotNull { (stand, type) ->
            val dx = stand.x - center.x
            val dz = stand.z - center.z
            stand.takeIf {
                type != RareMob.MANTICORE && dx * dx + dz * dz <= RADIUS_SQ &&
                    stand.y - center.y in -MAX_HEIGHT_DIFFERENCE..MAX_HEIGHT_DIFFERENCE
            }
        }

    private fun alert(mob: Frozen, now: Long) {
        if (mob.alerted || mob.untilNs - now > ALERT_LEFT_NS) return
        mob.alerted = true
        if (!RareMobs.fireFreezeAlert) return
        Chat.showTitle("§b§lFREEZE AGAIN", "§75s left", 0, 30, 10)
        val player = mc.player ?: return
        mc.level?.playSound(player, player.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 1.0f, 0.5f)
    }

    override fun collectSubmits(context: LevelRenderContext) {
        if (circles.isEmpty() && frozen.isEmpty()) return
        val now = System.nanoTime()
        val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
        val labeled = mutableSetOf<ArmorStand>()
        for (mob in frozen) {
            val left = mob.untilNs - now
            val color = if (left <= ALERT_LEFT_NS) "§c" else "§b"
            label(context, mob.stand, "${color}Frozen ${seconds(left)}", partialTick)
            labeled += mob.stand
        }
        for (circle in circles) {
            val left = circle.castNs + DELAY_NS - now
            for (stand in circle.inside) {
                if (!labeled.add(stand)) continue
                label(context, stand, "§eFreeze in ${seconds(left)}", partialTick)
            }
        }
    }

    private fun label(context: LevelRenderContext, stand: ArmorStand, text: String, partialTick: Float) {
        if (stand.isRemoved) return
        val pos = stand.getPosition(partialTick)
        val nameTag = stand.attachments.get(EntityAttachment.NAME_TAG, 0, stand.yRot)
        RenderUtils3D.drawLabel(context, Vec3(pos.x, pos.y + nameTag.y + NAME_TAG_GAP, pos.z), Component.literal(text), linesUp = 1)
    }

    private fun seconds(ns: Long): String = String.format(Locale.ROOT, "%.1fs", ns.coerceAtLeast(0L) / 1_000_000_000.0)
}
