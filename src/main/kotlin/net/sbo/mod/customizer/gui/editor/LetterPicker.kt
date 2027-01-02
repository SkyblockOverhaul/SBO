package net.sbo.mod.customizer.gui.editor

/** Which letters a press or a drag picks. Ctrl adds or removes one, Shift picks up to the last pressed one. */
internal class LetterPicker {
    private var anchor = 0
    private var dragging = false

    /** The picked letters after a press on [letter]. A press on the only picked one goes back to the whole name. */
    fun press(picked: Set<Int>, letter: Int, ctrl: Boolean, shift: Boolean): Set<Int> {
        dragging = false
        if (shift && !ctrl && picked.isNotEmpty()) return upTo(letter)
        anchor = letter
        if (ctrl) return if (letter in picked) picked - letter else picked + letter
        if (picked == setOf(letter)) return emptySet()
        dragging = true
        return setOf(letter)
    }

    /** The letters a drag covers with the mouse on [letter], null while nothing is dragged. */
    fun enter(letter: Int): Set<Int>? = if (dragging) upTo(letter) else null

    fun release() {
        dragging = false
    }

    private fun upTo(letter: Int): Set<Int> = (minOf(anchor, letter)..maxOf(anchor, letter)).toSet()
}
