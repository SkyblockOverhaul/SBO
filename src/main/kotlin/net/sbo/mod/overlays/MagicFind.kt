package net.sbo.mod.overlays

import net.minecraft.ChatFormatting.*
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.utils.data.DataManager.sboData
import net.sbo.mod.utils.overlay.DirtyFlushableOverlay
import net.sbo.mod.utils.overlay.Overlay
import net.sbo.mod.utils.overlay.OverlayTextLine
import net.sbo.mod.utils.overlay.mustHaveSpade
import net.sbo.mod.utils.overlay.onlyInHub

object MagicFind : DirtyFlushableOverlay() {
    override val overlay = Overlay("Diana MagicFind", 10f, 10f)
        .setCondition { Trackers.magicFindTracker }
        .onlyInHub()
        .mustHaveSpade()

    fun init() {
        overlay.init()
        updateLines()
    }

    override fun generateLines(): List<OverlayTextLine> {
        return listOf(
            OverlayTextLine("$YELLOW${BOLD}Diana MagicFind"),
            OverlayTextLine("$GRAY - ${RED}Wool: $AQUA${sboData.highestWoolMagicFind}%"),
            OverlayTextLine("$GRAY - ${RED}Manticore: $AQUA${sboData.highestCoreMagicFind}%"),
            OverlayTextLine("$GRAY - ${RED}Stinger: $AQUA${sboData.highestStingerMagicFind}%"),
            OverlayTextLine("$GRAY - ${LIGHT_PURPLE}Chimera: $AQUA${sboData.highestChimMagicFind}%"),
            OverlayTextLine("$GRAY - ${DARK_PURPLE}Food: $AQUA${sboData.highestFoodMagicFind}%"),
            OverlayTextLine("$GRAY - ${LIGHT_PURPLE}Looting 7: $AQUA${sboData.highestLootingMagicFind}%"),
            OverlayTextLine("$GRAY - ${DARK_PURPLE}Relic: $AQUA${sboData.highestRelicMagicFind}%"),
            OverlayTextLine("$GRAY - ${GOLD}Stick: $AQUA${sboData.highestStickMagicFind}%")
        )
    }
}
