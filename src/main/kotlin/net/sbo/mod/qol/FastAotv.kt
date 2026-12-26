package net.sbo.mod.qol

import net.minecraft.client.player.LocalPlayer
import net.sbo.mod.diana.DianaState
import net.sbo.mod.utils.game.ItemLookup
import net.sbo.mod.utils.game.World
import kotlin.random.Random
import net.sbo.mod.settings.categories.Tools

/**
 * Holding right click with an Aspect of the Void uses it every [Tools.fastAotvDelay] ticks instead of every 4.
 * Same idea as Nopo Mod's Fast AOTV, set from FastAotvMixin.
 * Only works while digging Diana: in the hub with a spade in the inventory.
 * [Tools.fastAotvEverywhere] drops that check.
 */
object FastAotv {
    private const val AOTV = "ASPECT_OF_THE_VOID"

    /** The right click delay to use for [player] instead of vanilla's 4 ticks, -1 to keep vanilla's. */
    @JvmStatic
    fun delay(player: LocalPlayer?): Int {
        if (!Tools.fastAotv || player == null) return -1
        if (Tools.fastAotvDisableWhileSneaking && player.isShiftKeyDown) return -1
        if (!Tools.fastAotvEverywhere && (!World.isInHub() || !DianaState.hasSpade)) return -1
        if (ItemLookup(player.mainHandItem).sbId != AOTV) return -1
        val base = Tools.fastAotvDelay.coerceIn(2, 4)
        if (!Tools.fastAotvJitter) return base
        // Whole ticks only, so the pace varies by now and then using the next tick instead of a steady rhythm
        val roll = Random.nextFloat()
        return when (base) {
            // Never 1 tick, that would be 20 uses a second
            2 -> if (roll < 0.2f) 3 else 2
            3 -> if (roll < 0.15f) 2 else if (roll < 0.3f) 4 else 3
            // Vanilla's delay, left as it is
            else -> base
        }
    }
}
