package net.sbo.mod.utils.chat

import it.unimi.dsi.fastutil.objects.ObjectArrayFIFOQueue
import net.minecraft.client.player.LocalPlayer
import net.sbo.mod.SBO.mc
import net.sbo.mod.settings.categories.ChatSettings
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.SentCommandEvent
import net.sbo.mod.utils.events.impl.game.SentMessageEvent
import java.util.regex.Pattern

object ChatMessageQueue {
    private const val DELAY_NANOS = 200_000_000L
    private const val DUPLICATE_WINDOW_NANOS = 2_000_000_000L
    private const val MAX_RETRIES = 2

    /**
     * @property retry the text of a retry after Hypixel refused the message as the same message twice, gets the
     * number of the retry. Null for messages that are not sent again.
     */
    private class Message(
        val text: String,
        val sendIf: () -> Boolean,
        val onSent: () -> Unit,
        val retry: ((Int) -> String)? = null,
        val attempt: Int = 0
    )
    private val queue = ObjectArrayFIFOQueue<Message>(1)
    private val duplicatePattern: Pattern = Pattern.compile("^You cannot say the same message twice!$")

    private var lastSentAt = 0L
    private var lastRetryable: Message? = null
    private var lastRetryableAt = 0L

    init {
        Register.onTick { flush() }
        Register.onChatMessageCancelable(duplicatePattern, noFormatting = true) { _, _ -> !retryDuplicate() }
    }

    @SboEvent
    fun onMessageSent(event: SentMessageEvent) {
        onCommandOrMessageSent()
    }

    @SboEvent
    fun onCommandSent(event: SentCommandEvent) {
        onCommandOrMessageSent()
    }

    private fun onCommandOrMessageSent() {
        lastSentAt = System.nanoTime()
    }

    private fun canSend(): Boolean = 0L == lastSentAt || System.nanoTime() - lastSentAt > DELAY_NANOS

    private fun send(player: LocalPlayer, message: Message) {
        if (message.text.startsWith("/")) {
            player.connection.sendCommand(message.text.substring(1))
        } else {
            player.connection.sendChat(message.text)
        }
        lastRetryable = message.takeIf { it.retry != null }
        lastRetryableAt = System.nanoTime()
        message.onSent()
    }

    /**
     * Sends the last message again with its retry text when Hypixel refused it. The refusal is hidden then.
     * Only the last sent message can be the refused one, and only right after it was sent.
     */
    private fun retryDuplicate(): Boolean {
        val message = lastRetryable ?: return false
        lastRetryable = null
        val retry = message.retry ?: return false
        if (!ChatSettings.resendRefusedMessages) return false
        if (message.attempt >= MAX_RETRIES || System.nanoTime() - lastRetryableAt > DUPLICATE_WINDOW_NANOS) return false
        val attempt = message.attempt + 1
        submit(Message(retry(attempt), message.sendIf, message.onSent, retry, attempt))
        return true
    }

    /**
     * Sends [text] now or after the delay between messages.
     *
     * @param retry the text of each retry after Hypixel refused the message as the same message twice, see [RetryTag]
     */
    fun queue(text: String, sendIf: () -> Boolean = { true }, onSent: () -> Unit = {}, retry: ((Int) -> String)? = null) {
        submit(Message(text, sendIf, onSent, retry))
    }

    private fun submit(message: Message) {
        if (!message.sendIf()) return
        val player = mc.player

        if (null != player && canSend()) { // if player is null we queue so that no messages are lost
            send(player, message)
            return
        }

        queue.enqueue(message)
    }

    private fun flush() {
        val player = mc.player ?: return

        if (!canSend()) return

        while (!queue.isEmpty) {
            val message = queue.dequeue()
            if (!message.sendIf()) continue
            send(player, message)
            return
        }
    }
}
