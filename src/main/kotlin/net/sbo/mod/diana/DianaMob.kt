package net.sbo.mod.diana

import net.sbo.mod.diana.tracker.toItemId

sealed interface DianaMob {
    val display: String
    val itemId: String
    val bestiaryId: String
    val shortLabel: String?
    val trackerLabel: String

    // The saved hide and sort keys predate the full counter names.
    val trackerKey: String

    companion object {
        val entries: List<DianaMob> = RareMob.entries + CommonMob.entries
        private val byDisplay = entries.associateBy { it.display }

        /** Exact spawn names only. Entity nametags can have prefixes, health and individual lynx names. */
        fun fromDisplay(name: String): DianaMob? = byDisplay[name]
    }
}

enum class CommonMob(
    override val display: String,
    override val shortLabel: String? = null,
    bestiaryKey: String? = null,
    override val trackerLabel: String = display,
    savedKey: String? = null
) : DianaMob {
    MINOS_HUNTER("Minos Hunter"),
    MINOS_CHAMPION("Minos Champion", "Champ", trackerLabel = "Champion", savedKey = "CHAMPION"),
    MINOTAUR("Minotaur", "Mino"),
    HARPY("Harpy"),
    CRETAN_BULL("Cretan Bull"),
    STRANDED_NYMPH("Stranded Nymph"),
    GAIA_CONSTRUCT("Gaia Construct"),
    SIAMESE_LYNXES("Siamese Lynxes", bestiaryKey = "siamese_lynx");

    override val itemId = display.toItemId()
    override val trackerKey = savedKey ?: itemId
    override val bestiaryId = bestiaryKey ?: itemId.lowercase()

    companion object {
        // Body matching must distinguish the two cats even though they share one spawn counter.
        private val bodyNames = entries.map { if (it == SIAMESE_LYNXES) "Siamese Lynx" else it.display }
            .plus(listOf("Bagheera", "Azrael")).toTypedArray()

        internal fun bodyName(name: String): String? = bodyNames.firstOrNull { it in name }
    }
}
