package net.sbo.mod.utils.chat

import it.unimi.dsi.fastutil.objects.ObjectArrayFIFOQueue
import net.minecraft.client.player.LocalPlayer
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.SentCommandEvent
import net.sbo.mod.utils.events.impl.game.SentMessageEvent

object ChatMessageQueue {
    private const val DELAY_NANOS = 200_000_000L
    private class Message(val text: String, val sendIf: () -> Boolean, val onSent: () -> Unit)
    private val queue = ObjectArrayFIFOQueue<Message>(1)

    private var lastSentAt = 0L

    init {
        Register.onTick { flush() }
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
        message.onSent()
    }

    fun queue(text: String, sendIf: () -> Boolean = { true }, onSent: () -> Unit = {}) {
        if (!sendIf()) return
        val message = Message(text, sendIf, onSent)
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
