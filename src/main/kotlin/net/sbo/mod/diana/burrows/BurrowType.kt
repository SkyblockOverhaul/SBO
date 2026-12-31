package net.sbo.mod.diana.burrows

/** The legacy text field in chain snapshots and pending hits stores [savedId]. */
enum class BurrowType(val savedId: String, val displayName: String = savedId) {
    START("Start"),
    MOB("Mob"),
    TREASURE("Treasure"),
    UNKNOWN("Guess");

    companion object {
        fun fromSavedId(id: String): BurrowType = entries.firstOrNull { it.savedId == id } ?: UNKNOWN
    }
}
