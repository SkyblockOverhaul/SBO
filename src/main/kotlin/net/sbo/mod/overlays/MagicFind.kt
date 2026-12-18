package net.sbo.mod.overlays

import net.minecraft.ChatFormatting.*
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.utils.data.DataManager.dianaStatsData
import net.sbo.mod.utils.overlay.DirtyFlushableOverlay
import net.sbo.mod.utils.overlay.Overlay
import net.sbo.mod.utils.overlay.OverlayTextLine
import net.sbo.mod.utils.overlay.mustHaveSpade
import net.sbo.mod.utils.overlay.onlyInHub
import net.sbo.mod.utils.events.annotations.SboModule

@SboModule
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
            OverlayTextLine("$GRAY - ${RED}Wool: $AQUA${dianaStatsData.highestWoolMagicFind}%"),
            OverlayTextLine("$GRAY - ${RED}Manticore: $AQUA${dianaStatsData.highestCoreMagicFind}%"),
            OverlayTextLine("$GRAY - ${RED}Stinger: $AQUA${dianaStatsData.highestStingerMagicFind}%"),
            OverlayTextLine("$GRAY - ${LIGHT_PURPLE}Chimera: $AQUA${dianaStatsData.highestChimMagicFind}%"),
            OverlayTextLine("$GRAY - ${DARK_PURPLE}Food: $AQUA${dianaStatsData.highestFoodMagicFind}%"),
            OverlayTextLine("$GRAY - ${LIGHT_PURPLE}Looting 7: $AQUA${dianaStatsData.highestLootingMagicFind}%"),
            OverlayTextLine("$GRAY - ${DARK_PURPLE}Relic: $AQUA${dianaStatsData.highestRelicMagicFind}%"),
            OverlayTextLine("$GRAY - ${GOLD}Stick: $AQUA${dianaStatsData.highestStickMagicFind}%")
        )
    }
}
