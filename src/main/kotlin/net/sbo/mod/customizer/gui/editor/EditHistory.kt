package net.sbo.mod.customizer.gui.editor

import net.sbo.mod.customizer.data.CustomizerSettings

/** The looks before and after the one in the editor, for Undo and Redo. */
internal class EditHistory {
    private val before = ArrayDeque<CustomizerSettings>()
    private val after = ArrayDeque<CustomizerSettings>()
    private var lastKey: String? = null
    private var lastAt = 0L

    val canUndo: Boolean get() = before.isNotEmpty()
    val canRedo: Boolean get() = after.isNotEmpty()

    /** Remembers [old] before a change. Changes with the same [key] shortly after each other are one step, like a dragged color. */
    fun push(old: CustomizerSettings, key: String?) {
        val now = System.nanoTime()
        if (key == null || key != lastKey || now - lastAt > MERGE_NANOS) before.addLast(old)
        if (before.size > LIMIT) before.removeFirst()
        lastKey = key
        lastAt = now
        after.clear()
    }

    fun undo(current: CustomizerSettings): CustomizerSettings? = step(before, after, current)

    fun redo(current: CustomizerSettings): CustomizerSettings? = step(after, before, current)

    fun clear() {
        before.clear()
        after.clear()
        lastKey = null
    }

    private fun step(from: ArrayDeque<CustomizerSettings>, to: ArrayDeque<CustomizerSettings>, current: CustomizerSettings): CustomizerSettings? {
        val next = from.removeLastOrNull() ?: return null
        to.addLast(current)
        lastKey = null
        return next
    }

    private companion object {
        const val MERGE_NANOS = 1_200_000_000L
        const val LIMIT = 100
    }
}
