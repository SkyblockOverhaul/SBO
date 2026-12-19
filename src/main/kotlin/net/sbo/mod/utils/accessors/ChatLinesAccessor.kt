package net.sbo.mod.utils.accessors

import net.minecraft.client.gui.components.ChatComponent
import net.minecraft.client.multiplayer.chat.GuiMessage

/**
 * Interface to inject via Mixin
 */
internal interface ChatLinesAccessor {
    fun `sbo$remainingRows`(): Int
    fun `sbo$allMessages`(): MutableList<GuiMessage>
}

/**
 * Removes the chat lines at the indices [pick] returns and redraws the chat. The list [pick] gets is newest first.
 * Does nothing when the mixin could not apply.
 */
fun ChatComponent.removeLines(pick: (lines: List<GuiMessage>) -> Collection<Int>) {
    val lines = (this as? ChatLinesAccessor)?.`sbo$allMessages`() ?: return
    val doomed = pick(lines).filter { it in lines.indices }.toSortedSet()
    if (doomed.isEmpty()) return
    doomed.reversed().forEach { lines.removeAt(it) }
    rescaleChat()
}
