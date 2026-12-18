package net.sbo.mod.diana.sphinx

import java.util.regex.Pattern
import net.minecraft.client.multiplayer.chat.GuiMessage
import net.sbo.mod.SBO.mc
import net.sbo.mod.settings.categories.ChatSettings
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.accessors.removeLines
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboModule

/**
 * Sphinx in Hide Messages. Once the question is answered the answer message is hidden and the question block is
 * taken out of the chat: the Question header, the question, the A B C lines (or the ones of the Sphinx Solver), the
 * click hint of Hypixel and the one of the solver. The question stays readable until then.
 */
@SboModule
object SphinxChatHider {
    private const val HEADER = "Question"
    private const val FOOTER = "Click your response to answer!"
    private const val SOLVER_HINT = "[SBO] Click anywhere on the screen to answer while the chat is open."

    /** Newest chat lines searched for the end of the block. */
    private const val SEARCH_LINES = 30

    /** Lines from the end of the block back to the header. A header further back belongs to another question. */
    private const val MAX_BLOCK_LINES = 15

    private val answerLine = Regex("^ {3}[ABC]\\) .*")
    private val answered = Pattern.compile("^(Right|Wrong) answer!", Pattern.DOTALL)

    fun init() {
        Register.onChatMessageCancelable(answered, noFormatting = true) { _, _ ->
            if (ChatSettings.HiddenMessage.SPHINX !in ChatSettings.hideMessages) return@onChatMessageCancelable true
            mc.execute(::removeQuestionBlock)
            false
        }
    }

    private fun removeQuestionBlock() {
        //#if MC >= 26.2
        val chat = mc.gui.hud.chat
        //#else
        //$$ val chat = mc.gui.chat
        //#endif
        chat.removeLines(::blockLines)
    }

    /** Indices of the newest question block, newest first like [lines]. Empty when the block is not in chat. */
    private fun blockLines(lines: List<GuiMessage>): List<Int> {
        val text = { index: Int -> lines.getOrNull(index)?.content()?.string?.removeFormatting() }
        val footer = (0 until minOf(SEARCH_LINES, lines.size)).firstOrNull { text(it)?.trim() == FOOTER } ?: return emptyList()
        val header = (footer until minOf(footer + MAX_BLOCK_LINES, lines.size)).firstOrNull { text(it)?.trim() == HEADER }
            ?: return emptyList()
        val inBlock = (footer..header).filter { index ->
            val line = text(index).orEmpty()
            index == header - 1 || line.isBlank() || line.trim() == HEADER || line.trim() == FOOTER || answerLine.matches(line)
        }
        val newer = (0 until footer).filter { index ->
            val line = text(index).orEmpty()
            line.trim() == SOLVER_HINT || answerLine.matches(line)
        }
        val edges = listOf(footer - 1, header + 1).filter { text(it)?.isBlank() == true }
        return inBlock + newer + edges
    }
}
