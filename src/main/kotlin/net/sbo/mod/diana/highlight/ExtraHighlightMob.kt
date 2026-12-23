package net.sbo.mod.diana.highlight

import net.sbo.mod.config.Option
import net.sbo.mod.diana.CommonMob
import net.sbo.mod.diana.DianaMobDetect
import net.sbo.mod.diana.RareMob

enum class ExtraHighlightMob(override val label: String, override val description: String) : Option {
    HARPY(CommonMob.HARPY.display, "Your own Harpies, with a line to find them when they jump up."),
    LYNX(CommonMob.SIAMESE_LYNXES.display, "Both of your own Siamese Lynxes."),
    RARE("Rare Mobs", "Every Inquisitor, Manticore, King Minos and Sphinx, also in the middle of a party."),
    OTHER("Other Mobs", "Every other Diana mob you dug out.");

    companion object {
        /** The plates of a pair don't have to say Siamese Lynxes like the chat does. */
        private val LYNX_NAMES = listOf("Lynx", "Bagheera", "Azrael")

        /** The plate of a King Minos only has his hits for a while, not his name. */
        internal fun of(mob: DianaMobDetect.LiveMob): ExtraHighlightMob = if (mob.rareMob != null) RARE else of(mob.name)

        fun of(name: String): ExtraHighlightMob = when {
            RareMob.fromName(name) != null -> RARE
            CommonMob.HARPY.display in name -> HARPY
            LYNX_NAMES.any { it in name } -> LYNX
            else -> OTHER
        }
    }
}
