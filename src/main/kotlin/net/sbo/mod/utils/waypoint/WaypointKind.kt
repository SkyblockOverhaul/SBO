package net.sbo.mod.utils.waypoint

/** Stable IDs keep existing Diana chain snapshots readable across enum renames. */
enum class WaypointKind(val id: String) {
    KNOWN_BURROW("burrow"),
    SPADE_GUESS("guess"),
    ARROW_GUESS("arrow"),
    ARROW_SUB_GUESS("subGuess"),
    DIANA_RARE_MOB("rareMob"),
    OTHER_CHAT_COORDINATES("world"),
    DEBUG_WAYPOINT("debug"),
    SPADE_SPOT("spadeSpot");

    val isBurrowTarget: Boolean
        get() = this == KNOWN_BURROW || this == ARROW_GUESS || this == SPADE_GUESS
}
