package net.sbo.mod.diana

import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.decoration.ArmorStand
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.utils.TextUtil.removeFormatting

/** Hides damage splashes right next to a rare Diana mob, so they don't block the view on it. */
object RareMobDamageHider {
    private const val RANGE = 5.0

    @JvmStatic
    fun isHidden(entity: Entity): Boolean {
        if (!RareMobs.hideRareMobDamage || entity !is ArmorStand) return false
        if (!RareMobHighlight.isRareMobWithin(entity, RANGE)) return false
        val name = entity.customName?.string?.removeFormatting() ?: return false
        return LootshareDisplay.isDamageSplash(name)
    }
}
