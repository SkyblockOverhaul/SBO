package net.sbo.mod.guis.addons

import net.sbo.mod.SBO.mc
import net.sbo.mod.guis.ScreenBack
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.overlay.TapestryBridge

/**
 * Metadata for one official standalone SBO addon.
 *
 * @property modrinthId The project id and not the slug. A slug can change and then belong to a foreign project.
 */
internal data class AddonSpec(
    val id: String,
    val name: String,
    val tagline: String,
    val description: String,
    val highlights: List<String>,
    val icon: String,
    val modrinthId: String,
    val modrinthUrl: String,
    val githubUrl: String,
    val openLabel: String? = null,
    val openAction: (() -> Unit)? = null,
)

/**
 * Curated list of official SBO standalone addons.
 * Seen ids are persisted in SboData so the Hub indicator stops pulsing once viewed and returns when a new addon arrives.
 */
internal object AddonCatalog {
    val OFFICIAL: List<AddonSpec> = listOf(
        AddonSpec(
            id = "tapestry",
            name = "Tapestry",
            tagline = "Central HUD editor for SkyBlock and Vanilla",
            description = "Replace and style your SkyBlock scoreboard, health hearts, stat bars, hotbar, crosshair and gear HUDs with snapping, grouping, per-island profiles and shareable templates. Automatically integrates every SBO overlay.",
            highlights = listOf(
                "Custom Scoreboard",
                "Stat Bars & Hearts",
                "Hotbar & Crosshair",
                "Inventory & Gear HUD",
                "Profiles & Templates",
            ),
            icon = "sbo:ui/addons/tapestry.svg",
            modrinthId = "fniQSVaQ",
            modrinthUrl = "https://modrinth.com/mod/tapestry-skyblockoverhaul",
            githubUrl = "https://github.com/SkyblockOverhaul/Tapestry",
            openLabel = "Open Editor",
            openAction = {
                mc.schedule {
                    ScreenBack.open { TapestryBridge.createEditor().also { mc.gui.setScreen(it) } }
                }
            },
        ),
    )

    fun hasUnseen(): Boolean {
        val seen = DataManager.sboData.seenAddons
        return OFFICIAL.any { it.id !in seen }
    }

    fun isUnseen(id: String): Boolean = id !in DataManager.sboData.seenAddons

    fun markAllSeen() {
        val seen = DataManager.sboData.seenAddons
        var changed = false
        for (addon in OFFICIAL) {
            if (seen.add(addon.id)) changed = true
        }
        if (changed) DataManager.sboData.save()
    }
}
