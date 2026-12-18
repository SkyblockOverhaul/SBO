package net.sbo.mod.diana

import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap
import net.azureaaron.renderchest.api.CustomGlowCallback
import net.azureaaron.renderchest.api.GlowConstants
import net.minecraft.client.player.RemotePlayer
import net.minecraft.util.ARGB
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.Mannequin
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.entity.EntityLoadEvent
import net.sbo.mod.utils.events.impl.entity.EntityUnloadEvent
import net.sbo.mod.utils.game.World.isValidEntityInHub
import java.util.concurrent.TimeUnit
import net.sbo.mod.utils.events.annotations.SboModule

/** Tracks rare Diana mobs and supplies their glow colors to Render Chest. */
@SboModule
object RareMobHighlight {
    private val NAME_CHECK_TIMEOUT_NS = TimeUnit.SECONDS.toNanos(1L)

    private val rareMobs = mutableMapOf<LivingEntity, RareMob>()
    private val pendingMobs = Object2LongOpenHashMap<LivingEntity>()

    fun init() {
        Register.onTick(4) { updateTrackedMobs() }

        CustomGlowCallback.EVENT.register { entity, _ ->
            if (LynxHighlight.isHittable(entity)) return@register ARGB.opaque(RareMobs.lynxGlowColor)
            if (!RareMobs.HighlightRareMobs) return@register GlowConstants.NO_GLOW

            val rareMob = rareMobs[entity] ?: return@register GlowConstants.NO_GLOW
            // Render Chest reserves non-opaque values for special glow modes.
            ARGB.opaque(rareMob.glowColor)
        }
    }

    private fun isTracking() = RareMobs.HighlightRareMobs || RareMobs.fadePlayersNearRareMobs

    internal fun isRareMobWithin(entity: Entity, range: Double): Boolean =
        rareMobs.keys.any { it.isValidEntityInHub() && it.distanceToSqr(entity) <= range * range }

    @SboEvent
    fun onEntityLoad(event: EntityLoadEvent) {
        if (!isTracking()) return

        val mob = event.entity
        val isPlayer = mob is RemotePlayer

        if (isPlayer || mob is Mannequin) {
            if (isPlayer && mob.uuid.version() == 4) return
            if (!mob.isValidEntityInHub()) return

            val rare = RareMob.fromName(mob.name.string)

            if (rare != null) {
                rareMobs[mob] = rare
            } else {
                pendingMobs[mob] = System.nanoTime()
            }
        }
    }

    @SboEvent
    fun onEntityUnload(event: EntityUnloadEvent) {
        val mob = event.entity

        if (mob is RemotePlayer || mob is Mannequin) {
            pendingMobs.removeLong(mob)
            rareMobs.remove(mob)
        }
    }

    private fun updateTrackedMobs() {
        if (!isTracking()) {
            pendingMobs.clear()
            rareMobs.clear()
            return
        }

        val pendingIterator = pendingMobs.object2LongEntrySet().fastIterator()
        val now = System.nanoTime()

        while (pendingIterator.hasNext()) {
            val entry = pendingIterator.next()
            val mob = entry.key
            val spawnTime = entry.longValue

            if (!mob.isValidEntityInHub()) {
                pendingIterator.remove()
                continue
            }

            val rare = RareMob.fromName(mob.name.string)
            if (rare != null) {
                rareMobs[mob] = rare
                pendingIterator.remove()
            } else if (now - spawnTime > NAME_CHECK_TIMEOUT_NS) {
                pendingIterator.remove()
            }
        }

        rareMobs.keys.removeIf { !it.isValidEntityInHub() }
    }
}
