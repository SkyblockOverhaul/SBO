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

private fun String.partyBody(): String? {
    val command = removePrefix("/")
    if (!command.startsWith("pchat ", ignoreCase = true) && !command.startsWith("pc ", ignoreCase = true)) return null
    return command.substringAfter(' ').removeFormatting().trim()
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
        val partyChat = text.startsWith("/") && text.partyBody() != null
    }

    internal class PendingMessages {
        private val messages = ArrayDeque<Message>()
        private var lastSentAt: Long? = null
        private var partyReadyAt: Long? = null
        private var expectedBody: String? = null
        private val recentBodies = mutableMapOf<String, Long>()
        private var ambiguousRefusalUntil: Long? = null
        private var retryable: Message? = null

        fun add(message: Message) {
            messages.addLast(message)
        }

        /** The send mixins see player input and other mods' sends too. */
        fun sent(now: Long, command: String? = null, queued: Message? = null) {
            lastSentAt = now
            retryable = queued?.takeIf { it.retry != null }
            val body = command?.partyBody() ?: return
            val previous = expectedBody
            if (previous != null) {
                val expires = checkNotNull(partyReadyAt) + PARTY_ECHO_TIMEOUT_NANOS
                recentBodies[previous] = expires
                ambiguousRefusalUntil = expires
            }
            recentBodies.entries.removeIf { now - it.value >= 0 }
            expectedBody = body
            partyReadyAt = now + PARTY_ECHO_TIMEOUT_NANOS
        }

        fun partyEcho(now: Long, body: String) {
            val expected = expectedBody ?: return
            if (expected.isEmpty() || expected in recentBodies || body.removeFormatting().trim() != expected) return
            if (now - checkNotNull(partyReadyAt) >= 0) return
            recentBodies[expected] = now + PARTY_ECHO_TIMEOUT_NANOS
            if (retryable?.partyChat == true) retryable = null
            finishPartySend(now)
        }

        private fun finishPartySend(now: Long) {
            expectedBody = null
            partyReadyAt = now + DELAY_NANOS
        }

        fun retryDuplicate(now: Long, enabled: Boolean): Message? {
            val message = retryable ?: return null
            retryable = null
            val retry = message.retry ?: return null
            if (!enabled || message.attempt >= MAX_RETRIES || now - checkNotNull(lastSentAt) > DUPLICATE_WINDOW_NANOS) return null
            if (ambiguousRefusalUntil?.let { now - it < 0 } == true) return null
            if (message.partyChat) {
                if (expectedBody != message.text.partyBody() || now - checkNotNull(partyReadyAt) >= 0) return null
                // The refusal replaces the expected echo. Allow the retry after the normal party delay.
                finishPartySend(now)
            } else if (expectedBody != null && now - checkNotNull(partyReadyAt) < PARTY_ECHO_TIMEOUT_NANOS) {
                return null
            }
            val attempt = message.attempt + 1
            return Message(retry(attempt), message.sendIf, message.onSent, retry, attempt)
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
    internal val partyEchoPattern: Pattern = Pattern.compile("^(?:§9[^§:>]+ §[0-9a-fk-or]|Party )> ([^:]+):(.*)$")

    private var sending: Message? = null

    fun init() {
        Register.onTick { flush() }
        // Cancelable handlers also see party lines that SBO hides or replaces, such as kill and stats messages.
        Register.onChatMessageCancelable(partyEchoPattern) { _, match ->
            if (!Chat.isOwnMessage && isOwnPartySender(match.group(1), Player.getName())) {
                pending.partyEcho(System.nanoTime(), match.group(2))
            }
            true
        }
        Register.onChatMessageCancelable(duplicatePattern, noFormatting = true) { _, _ -> Chat.isOwnMessage || !retryDuplicate() }
    }

    internal fun isOwnPartySender(sender: String, playerName: String?): Boolean =
        sender.removeFormatting().trim().substringAfterLast(' ').equals(playerName, ignoreCase = true)

    @SboEvent
    fun onMessageSent(event: SentMessageEvent) {
        pending.sent(System.nanoTime(), queued = sending?.takeUnless { it.text.startsWith("/") })
    }

    @SboEvent
    fun onCommandSent(event: SentCommandEvent) {
        pending.sent(System.nanoTime(), event.content, sending?.takeIf { it.text == "/" + event.content.removePrefix("/") })
    }

    private fun send(player: LocalPlayer, message: Message) {
        sending = message
        try {
            if (message.text.startsWith("/")) {
                player.connection.sendCommand(message.text.substring(1))
            } else {
                player.connection.sendChat(message.text)
            }
        } finally {
            sending = null
        }
        message.onSent()
    }

    /**
     * Sends the last message again with its retry text when Hypixel refused it. The refusal is hidden then.
     * Only the last sent message can be the refused one, and only right after it was sent.
     */
    private fun retryDuplicate(): Boolean {
        val retry = pending.retryDuplicate(System.nanoTime(), ChatSettings.resendRefusedMessages) ?: return false
        submit(retry)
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
