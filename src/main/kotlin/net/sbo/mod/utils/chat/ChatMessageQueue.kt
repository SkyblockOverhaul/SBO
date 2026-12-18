package net.sbo.mod.utils.chat

import net.minecraft.client.player.LocalPlayer
import net.sbo.mod.SBO.mc
import net.sbo.mod.settings.categories.ChatSettings
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.SentCommandEvent
import net.sbo.mod.utils.events.impl.game.SentMessageEvent
import java.util.ArrayDeque
import java.util.regex.Pattern

private fun String.isPartyChat(): Boolean {
    val command = removePrefix("/")
    return command.startsWith("pchat ", ignoreCase = true) || command.startsWith("pc ", ignoreCase = true)
}

object ChatMessageQueue {
    private const val DELAY_NANOS = 200_000_000L
    // Leave room for network jitter when a drop, kill time and damage report arrive together.
    private const val PARTY_DELAY_NANOS = 1_100_000_000L
    private const val DUPLICATE_WINDOW_NANOS = 2_000_000_000L
    private const val MAX_RETRIES = 2

    /**
     * @property retry the text of a retry after Hypixel refused the message as the same message twice, gets the
     * number of the retry. Null for messages that are not sent again.
     */
    internal class Message(
        val text: String,
        val sendIf: () -> Boolean,
        val onSent: () -> Unit,
        val retry: ((Int) -> String)? = null,
        val attempt: Int = 0
    ) {
        val partyChat = text.startsWith("/") && text.isPartyChat()
    }

    internal class PendingMessages {
        private val messages = ArrayDeque<Message>()
        private var lastSentAt: Long? = null
        private var lastPartyAt: Long? = null

        fun add(message: Message) {
            messages.addLast(message)
        }

        fun sent(now: Long, partyChat: Boolean) {
            lastSentAt = now
            if (partyChat) lastPartyAt = now
        }

        fun next(now: Long): Message? {
            if (messages.isEmpty() || lastSentAt?.let { now - it < DELAY_NANOS } == true) return null
            val partyCoolingDown = lastPartyAt?.let { now - it < PARTY_DELAY_NANOS } == true
            val iterator = messages.iterator()
            while (iterator.hasNext()) {
                val message = iterator.next()
                // Keep party messages in order without holding up unrelated commands like /warp.
                if (partyCoolingDown && message.partyChat) continue
                iterator.remove()
                if (!message.sendIf()) continue
                sent(now, message.partyChat)
                return message
            }
            return null
        }
    }

    private val pending = PendingMessages()
    private val duplicatePattern: Pattern = Pattern.compile("^You cannot say the same message twice!$")

    private var lastRetryable: Message? = null
    private var lastRetryableAt = 0L

    init {
        Register.onTick { flush() }
        Register.onChatMessageCancelable(duplicatePattern, noFormatting = true) { _, _ -> !retryDuplicate() }
    }

    @SboEvent
    fun onMessageSent(event: SentMessageEvent) {
        pending.sent(System.nanoTime(), partyChat = false)
    }

    @SboEvent
    fun onCommandSent(event: SentCommandEvent) {
        pending.sent(System.nanoTime(), event.content.isPartyChat())
    }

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
        pending.add(message)
        flush()
    }

    private fun flush() {
        val player = mc.player ?: return
        val message = pending.next(System.nanoTime()) ?: return
        send(player, message)
    }
}
