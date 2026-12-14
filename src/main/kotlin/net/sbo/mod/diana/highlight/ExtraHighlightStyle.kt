package net.sbo.mod.diana.highlight

import net.sbo.mod.config.OffOption
import net.sbo.mod.config.Option

/** @property edgePart How much of each edge is drawn from either end. */
enum class ExtraHighlightStyle(override val label: String, override val description: String, val filled: Boolean, val outlined: Boolean, val edgePart: Float = 1f) : Option {
    FILLED_OUTLINE("Filled + Outline", "A filled box with its edges.", filled = true, outlined = true),
    FILLED("Filled", "Only the filled box.", filled = true, outlined = false),
    OUTLINE("Outline", "Only the edges, you see the whole mob.", filled = false, outlined = true),
    CORNERS("Corners", "Only the corners of the edges.", filled = false, outlined = true, edgePart = 0.22f),
}

enum class ExtraHighlightTracers(override val label: String, override val description: String = "") : Option {
    @OffOption OFF("Off"),
    NEAREST("Nearest", "Only to the closest mob that isn't right next to you."),
    ALL("All", "To every mob with a box."),
}
