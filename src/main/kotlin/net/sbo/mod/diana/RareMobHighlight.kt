package net.sbo.mod.diana

import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.world.entity.LivingEntity
import net.minecraft.client.player.RemotePlayer
import net.minecraft.world.entity.decoration.Mannequin
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.utils.game.World.isValidEntityInHub
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.entity.EntityLoadEvent
import net.sbo.mod.utils.events.impl.entity.EntityUnloadEvent
import java.util.concurrent.TimeUnit
import net.minecraft.util.ARGB
import net.azureaaron.renderchest.api.CustomGlowCallback
import net.azureaaron.renderchest.api.GlowConstants

/**
 * Highlights rare Diana mobs by making them glow.
 *
 * This object listens for entity load and unload events to track rare mobs.
 *
 * It uses the RenderChest library to make the glow happen.
 *
 * Every 4th tick it resolves pending mob names and drops mobs that are no longer valid.
 */
object RareMobHighlight {
    private val NAME_CHECK_TIMEOUT_NS = TimeUnit.SECONDS.toNanos(1L)

    private val rareMobs = mutableMapOf<LivingEntity, RareMob>()
    private val pendingMobs = Object2LongOpenHashMap<LivingEntity>()

    fun init() {
        Register.onTick(4) {
            val world = mc.level ?: return@onTick
            world.checkMobGlow()
        }

        // Adapted from https://github.com/hannibal002/SkyHanni/blob/5bbf2d1cc23a58553d7602a29d1a90f4eb94e3d7/src/main/java/at/hannibal2/skyhanni/mixins/hooks/RenderLivingEntityHelper.kt#L36
        CustomGlowCallback.EVENT.register { entity, _ ->
            if (!RareMobs.HighlightRareMobs) {
                return@register GlowConstants.NO_GLOW
            }

            val rareMob = rareMobs[entity]
            if (rareMob == null) {
                return@register GlowConstants.NO_GLOW
            }

            // Minecraft already renders all glow as opaque, and non-opaque values are reserved by Render Chest.
            val color = ARGB.opaque(rareMob.glowColor)

            return@register color
        }
    }

    @SboEvent
    fun onEntityLoad(event: EntityLoadEvent) {
        if (!RareMobs.HighlightRareMobs) return

        val mob = event.entity
        val isPlayer = mob is RemotePlayer

        if (isPlayer || mob is Mannequin) {
            if (isPlayer && mob.uuid.version() == 4) return
            if (!mob.isValidEntityInHub(checkInvisibility = false)) return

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

    private fun ClientLevel.checkMobGlow() {
        val player = mc.player

        val pendingIterator = pendingMobs.object2LongEntrySet().fastIterator()
        val now = System.nanoTime()

        while (pendingIterator.hasNext()) {
            val entry = pendingIterator.next()
            val mob = entry.key
            val spawnTime = entry.longValue

            if (!RareMobs.HighlightRareMobs || !mob.isValidEntityInHub(checkInvisibility = false)) {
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

        val iterator = rareMobs.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val mob = entry.key

            if (!RareMobs.HighlightRareMobs || player == null || !mob.isValidEntityInHub(checkInvisibility = false)) {
                iterator.remove()
            }
        }
    }
}
