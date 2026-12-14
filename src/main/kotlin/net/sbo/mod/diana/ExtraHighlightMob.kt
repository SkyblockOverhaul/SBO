package net.sbo.mod.diana

import net.sbo.mod.config.Option

enum class ExtraHighlightMob(override val label: String, override val description: String) : Option {
    HARPY("Harpy", "Your own Harpies, with a line to find them when they jump up."),
    LYNX("Siamese Lynxes", "Both of your own Siamese Lynxes."),
    RARE("Rare Mobs", "Every Inquisitor, Manticore, King Minos and Sphinx, also in the middle of a party."),
    OTHER("Other Mobs", "Every other Diana mob you dug out.");

    companion object {
        /** The plates of a pair don't have to say Siamese Lynxes like the chat does. */
        private val LYNX_NAMES = listOf("Lynx", "Bagheera", "Azrael")

        fun of(name: String): ExtraHighlightMob = when {
            RareMob.fromName(name) != null -> RARE
            "Harpy" in name -> HARPY
            LYNX_NAMES.any { it in name } -> LYNX
            else -> OTHER
        }
    }
}
