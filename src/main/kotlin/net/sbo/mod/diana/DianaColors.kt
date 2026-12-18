@file:CommonCode

package net.sbo.mod.diana

import net.sbo.mod.utils.events.annotations.CommonCode

object DianaColors {
    /** The SkyBlock level in the color Hypixel shows it in, one color per 40 levels. */
    fun matchLvlToColor(lvl: Int): String {
        return when {
            lvl >= 480 -> "§4$lvl"
            lvl >= 440 -> "§c$lvl"
            lvl >= 400 -> "§6$lvl"
            lvl >= 360 -> "§5$lvl"
            lvl >= 320 -> "§d$lvl"
            lvl >= 280 -> "§9$lvl"
            lvl >= 240 -> "§3$lvl"
            lvl >= 200 -> "§b$lvl"
            lvl >= 160 -> "§2$lvl"
            lvl >= 120 -> "§a$lvl"
            lvl >= 80 -> "§e$lvl"
            lvl >= 40 -> "§f$lvl"
            else -> "§7$lvl"
        }
    }
}
