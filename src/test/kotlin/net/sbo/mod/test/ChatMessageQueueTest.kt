package net.sbo.mod.test

import net.sbo.mod.utils.chat.ChatMessageQueue.Message
import net.sbo.mod.utils.chat.ChatMessageQueue.PendingMessages
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit

class ChatMessageQueueTest {
    private val pending = PendingMessages()

    private fun enqueue(text: String, sendIf: () -> Boolean = { true }) {
        pending.add(Message(text, sendIf, onSent = {}))
    }

    private fun nextAt(ms: Long) = pending.next(TimeUnit.MILLISECONDS.toNanos(ms))?.text

    @Test
    fun spacesDropKillAndDamageFromTheActualSendTimes() {
        val drop = "/pchat [SBO] RARE DROP! Chimera"
        val kill = "/pchat [SBO] Took 3.2s to kill the Minos Inquisitor!"
        val damage = "/pchat Dealt 12.5m damage"
        enqueue(drop)
        assertEquals(drop, nextAt(0))
        enqueue(kill)
        assertNull(nextAt(200))
        assertNull(nextAt(1_000))

        // A late tick or another submission must not let damage overtake the kill.
        enqueue(damage)
        assertEquals(kill, nextAt(1_250))
        assertNull(nextAt(2_200))
        assertEquals(damage, nextAt(2_350))
        assertNull(nextAt(4_000))
    }

    @Test
    fun unrelatedCommandsDoNotResetOrWaitForThePartyCooldown() {
        enqueue("/pchat drop")
        enqueue("/pchat kill")
        enqueue("/warp hub")
        assertEquals("/pchat drop", nextAt(0))
        assertNull(nextAt(199))
        assertEquals("/warp hub", nextAt(200))
        assertNull(nextAt(400))
        assertEquals("/pchat kill", nextAt(1_100))
    }

    @Test
    fun skipsCancelledMessagesWithoutConsumingTheNextSlot() {
        pending.sent(0L, partyChat = true)
        var sameParty = true
        enqueue("/pchat old party") { sameParty }
        assertNull(nextAt(500))
        sameParty = false
        enqueue("/pc new party")
        assertEquals("/pc new party", nextAt(1_100))
        enqueue("/pchat next")
        assertNull(nextAt(1_500))
        assertEquals("/pchat next", nextAt(2_200))
    }
}
