package net.sbo.mod.guis.look

import net.sbo.mod.settings.categories.Themes

/** Fonts of all SBO windows. Inter and Minecraft come with WeaveUI, the others are declared in themes.css. */
object SboFonts {
    const val DEFAULT = "inter"

    /** Selectable fonts, id to label. */
    val ALL: Map<String, String> = linkedMapOf(
        DEFAULT to "Inter",
        "minecraft" to "Minecraft",
        "nunito" to "Nunito",
        "jetbrains-mono" to "JetBrains Mono"
    )

    /** The font a window uses: its own one if it has a known one, otherwise the global one from the settings. */
    fun resolve(own: String?): String =
        own?.takeIf { it in ALL } ?: Themes.font.takeIf { it in ALL } ?: DEFAULT
}
