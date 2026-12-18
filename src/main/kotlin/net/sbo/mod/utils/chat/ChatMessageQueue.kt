package net.sbo.mod.utils.chat

import net.minecraft.client.player.LocalPlayer
import net.sbo.mod.SBO.mc
import net.sbo.mod.settings.categories.ChatSettings
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.events.impl.game.SentCommandEvent
import net.sbo.mod.utils.events.impl.game.SentMessageEvent
import java.util.ArrayDeque
import java.util.regex.Pattern

private fun String.isPartyChat(): Boolean {
    val command = removePrefix("/")
    return command.startsWith("pchat ", ignoreCase = true) || command.startsWith("pc ", ignoreCase = true)
}

@SboModule
object ChatMessageQueue {
    private const val DELAY_NANOS = 200_000_000L
    // A rejected or filtered message may never echo. This is only a fallback for that case.
    private const val PARTY_ECHO_TIMEOUT_NANOS = 2_000_000_000L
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
        private var partyReadyAt: Long? = null

        fun add(message: Message) {
            messages.addLast(message)
        }

        /** The send mixins see player input and other mods' sends too. */
        fun sent(now: Long, command: String? = null) {
            lastSentAt = now
            if (command?.isPartyChat() == true) partyReadyAt = now + PARTY_ECHO_TIMEOUT_NANOS
        }

        fun partyEcho(now: Long) {
            partyReadyAt = now + DELAY_NANOS
        }

        fun next(now: Long): Message? {
            if (messages.isEmpty() || lastSentAt?.let { now - it < DELAY_NANOS } == true) return null
            val partyCoolingDown = partyReadyAt?.let { now - it < 0 } == true
            val iterator = messages.iterator()
            while (iterator.hasNext()) {
                val message = iterator.next()
                // Keep party messages in order without holding up unrelated commands like /warp.
                if (partyCoolingDown && message.partyChat) continue
                iterator.remove()
                if (!message.sendIf()) continue
                return message
            }
            return null
        }
    }

    private val pending = PendingMessages()
    private val duplicatePattern: Pattern = Pattern.compile("^You cannot say the same message twice!$")
    // Match the blue party prefix in any Hypixel language. Stop at the first colon to exclude the message body.
    internal val partyEchoPattern: Pattern = Pattern.compile("^(?:§9[^§:>]+ §[0-9a-fk-or]|Party )> ([^:]+):")

    private var lastRetryable: Message? = null
    private var lastRetryableAt = 0L

    fun init() {
        Register.onTick { flush() }
        // Cancelable handlers also see party lines that SBO hides or replaces, such as kill and stats messages.
        Register.onChatMessageCancelable(partyEchoPattern) { _, match ->
            if (!Chat.isOwnMessage && isOwnPartySender(match.group(1), Player.getName())) {
                pending.partyEcho(System.nanoTime())
            }
            true
        }
        Register.onChatMessageCancelable(duplicatePattern, noFormatting = true) { _, _ -> !retryDuplicate() }
    }

    internal fun isOwnPartySender(sender: String, playerName: String?): Boolean =
        sender.removeFormatting().trim().substringAfterLast(' ').equals(playerName, ignoreCase = true)

    @SboEvent
    fun onMessageSent(event: SentMessageEvent) {
        pending.sent(System.nanoTime())
    }

    @SboEvent
    fun onCommandSent(event: SentCommandEvent) {
        pending.sent(System.nanoTime(), event.content)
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
        // The refusal replaces the expected echo. Allow the retry after the normal party delay.
        if (message.partyChat) pending.partyEcho(System.nanoTime())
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
