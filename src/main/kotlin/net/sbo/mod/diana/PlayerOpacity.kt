package net.sbo.mod.diana

import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.sbo.mod.SBO.mc
import net.sbo.mod.settings.categories.RareMobs

/** Fades other players standing close to a rare Diana mob, so they don't block the view on it. */
object PlayerOpacity {
    @JvmField
    val OPACITY: RenderStateDataKey<Float> = RenderStateDataKey.create { "sbo:player_opacity" }

    @JvmStatic
    fun of(entity: Entity): Float {
        if (!RareMobs.fadePlayersNearRareMobs || !isOtherPlayer(entity)) return 1f
        val range = RareMobs.fadePlayersRange.toDouble()
        if (!RareMobHighlight.isRareMobWithin(entity, range)) return 1f
        return RareMobs.fadedPlayerOpacity / 100f
    }

    @JvmStatic
    fun isHidden(entity: Entity): Boolean = of(entity) <= 0f

    private fun isOtherPlayer(entity: Entity) = entity is Player && entity != mc.player && entity.uuid.version() == 4
}
