package net.sbo.mod.customizer.gui.editor

import net.sbo.mod.customizer.data.CharLook
import net.sbo.mod.customizer.data.PartColor

/** The text styles a part or a single letter can have. */
internal enum class TextStyle(val label: String) {
    BOLD("Bold"), ITALIC("Italic"), UNDERLINE("Underline"), STRIKE("Strike");

    fun of(color: PartColor): Boolean? = when (this) {
        BOLD -> color.bold
        ITALIC -> color.italic
        UNDERLINE -> color.underline
        STRIKE -> color.strike
    }

    fun of(look: CharLook): Boolean? = when (this) {
        BOLD -> look.bold
        ITALIC -> look.italic
        UNDERLINE -> look.underline
        STRIKE -> look.strike
    }

    fun set(look: CharLook, on: Boolean?): CharLook = when (this) {
        BOLD -> look.copy(bold = on)
        ITALIC -> look.copy(italic = on)
        UNDERLINE -> look.copy(underline = on)
        STRIKE -> look.copy(strike = on)
    }
}
