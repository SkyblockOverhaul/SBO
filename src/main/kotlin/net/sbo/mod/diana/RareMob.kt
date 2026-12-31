package net.sbo.mod.diana

import net.sbo.mod.config.Option
import net.sbo.mod.diana.tracker.toItemId
import net.sbo.mod.settings.categories.RareMobs

// The rare Diana mobs, for detection and for the settings that pick mobs (share, receive, shuriken check, hide own waypoints)
enum class RareMob(
    override val display: String,
    override val label: String,
    override val shortLabel: String,
    val dropCounterLabel: String = label,
    savedKey: String? = null
) : DianaMob, Option {
    INQ("Minos Inquisitor", "Inquisitor", "Inq", "Inquisitors", savedKey = "INQUISITOR"),
    MANTICORE("Manticore", "Manticore", "Manti", "Manticores"),
    KING("King Minos", "King Minos", "King"),
    SPHINX("Sphinx", "Sphinx", "Sphinx");

    override val itemId = display.toItemId()
    override val trackerKey = savedKey ?: itemId
    override val trackerLabel get() = label
    val lootshareItemId = "${itemId}_LS"
    override val bestiaryId = itemId.lowercase()

    // Read when needed: RareMobs uses this enum for its defaults, reading its colors while this class loads would loop
    val glowColor: Int
        get() = when (this) {
            INQ -> RareMobs.MinosInquisitorGlowColor
            MANTICORE -> RareMobs.ManticoreGlowColor
            KING -> RareMobs.KingMinosGlowColor
            SPHINX -> RareMobs.SphinxGlowColor
        }

    /** The texture of the skin the mob has on Hypixel, for the models in the settings previews. */
    val skinUrl: String
        get() = "http://textures.minecraft.net/texture/" + when (this) {
            INQ -> "3e1a601b1ad6409049a5fdf48047cfa52a1a7797a8ac5ee93fb0a2b1bb3bcd32"
            MANTICORE -> "9e057e819907a638975760b9cd935cb8a57dbf2816954ac8d944196a4e8b02ca"
            KING -> "c84cd85a049fa9b3256baa34894ec07d858c4f324c30ebd80435f2c4ca9869d5"
            SPHINX -> "cbba3f3ae5e3577e0ae37c302e8bf838d344359a7c7698c236687b74bc573a1a"
        }

    /** The title shown when this mob spawns, also in the preview of Spawn Title. */
    val spawnTitle: String
        get() = when (this) {
            INQ -> "§r§6§l<§b§l§kO§6§l> §d§lINQUISITOR! §6§l<§b§l§kO§6§l>"
            MANTICORE -> "§r§6§l<§b§l§kO§6§l> §2§lMANTICORE! §6§l<§b§l§kO§6§l>"
            KING -> "§r§6§l<§b§l§kO§6§l> §6§lKING MINOS! §6§l<§b§l§kO§6§l>"
            SPHINX -> "§r§6§l<§b§l§kO§6§l> §9§lSPHINX! §6§l<§b§l§kO§6§l>"
        }

    companion object {
        /** Chat fields and tracker names must match exactly. Nametags can include prefixes and health. */
        fun fromDisplay(display: String): RareMob? = DianaMob.fromDisplay(display) as? RareMob

        fun fromName(name: String): RareMob? {
            // Avoids Iterator object allocation, small optimization.
            for (i in 0..<entries.size) {
                val mob = entries[i]
                if (name.contains(mob.display)) return mob
            }
            return null
        }
    }
}
