package net.sbo.mod.diana

import net.azureaaron.renderchest.api.CustomGlowCallback
import net.azureaaron.renderchest.api.GlowConstants
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.util.ARGB
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.sbo.mod.SBO.mc
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.utils.render.RenderUtils3D
import net.sbo.mod.utils.game.World.isValidEntityInHub
import net.sbo.mod.utils.events.annotations.SboModule

/** Tracks rare Diana mobs and supplies their glow colors to Render Chest. */
@SboModule
object RareMobHighlight {
    fun init() {
        CustomGlowCallback.EVENT.register { entity, _ ->
            if (RareMobs.simpleMobHighlight || entity.isInvisible) return@register GlowConstants.NO_GLOW
            if (LynxHighlight.isHittable(entity)) return@register ARGB.opaque(RareMobs.lynxGlowColor)
            if (!RareMobs.HighlightRareMobs) return@register GlowConstants.NO_GLOW

            val rareMob = DianaMobBodies.rareMobs[entity] ?: return@register GlowConstants.NO_GLOW
            if (DianaMobBodies.skipVisuals(entity)) return@register GlowConstants.NO_GLOW
            // Render Chest reserves non-opaque values for special glow modes.
            ARGB.opaque(rareMob.glowColor)
        }
    }

    internal fun isRareMobWithin(entity: Entity, range: Double): Boolean =
        DianaMobBodies.rareMobs.keys.any { it.isValidEntityInHub() && it.distanceToSqr(entity) <= range * range }

    internal fun drawBoxes(context: LevelRenderContext) {
        if (!RareMobs.simpleMobHighlight) return
        val rareMobs = DianaMobBodies.rareMobs
        val cats = LynxHighlight.hittableCats
        if (rareMobs.isEmpty() && cats.isEmpty()) return
        val partialTick = mc.deltaTracker.getGameTimeDeltaPartialTick(true)

        fun draw(mob: LivingEntity, color: Int) {
            if (mob.isInvisible || !mob.isValidEntityInHub()) return
            val offset = mob.getPosition(partialTick).subtract(mob.position())
            RenderUtils3D.drawOutline(context, mob.boundingBox.move(offset), color)
        }

        if (RareMobs.HighlightRareMobs) {
            for ((mob, type) in rareMobs) {
                if (!DianaMobBodies.skipVisuals(mob)) draw(mob, type.glowColor)
            }
        }
        if (RareMobs.highlightLynx) {
            for (cat in cats) draw(cat, RareMobs.lynxGlowColor)
        }
    }
}
