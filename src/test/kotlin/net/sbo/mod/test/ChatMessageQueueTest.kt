package net.sbo.mod.test

import net.sbo.mod.utils.chat.ChatMessageQueue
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

    // Simulate the synchronous sendCommand/sendChat mixin after dequeueing.
    private fun nextAt(ms: Long): String? {
        val now = TimeUnit.MILLISECONDS.toNanos(ms)
        val text = pending.next(now)?.text ?: return null
        pending.sent(now, text.takeIf { it.startsWith("/") }?.drop(1))
        return text
    }

    private fun receive(ms: Long, line: String) {
        val match = ChatMessageQueue.partyEchoPattern.matcher(line)
        if (match.find() && ChatMessageQueue.isOwnPartySender(match.group(1), "Alice")) {
            pending.partyEcho(TimeUnit.MILLISECONDS.toNanos(ms))
        }
    }

    @Test
    fun spacesDropKillAndDamageFromOwnEchoEvenWithVariableLatency() {
        val drop = "/pchat [SBO] RARE DROP! Chimera"
        val kill = "/pchat [SBO] Took 3.2s to kill the Minos Inquisitor!"
        val damage = "/pchat Dealt 12.5m damage"
        enqueue(drop)
        assertEquals(drop, nextAt(0))
        enqueue(kill)
        enqueue(damage)
        receive(40, "§9Party §8> §b[MVP§d+§b] Alice§f: [SBO] RARE DROP! Chimera")
        assertNull(nextAt(239))
        assertEquals(kill, nextAt(240))
        assertNull(nextAt(540))
        receive(580, "Party > Alice: [SBO] Took 3.2s to kill the Minos Inquisitor!")
        assertNull(nextAt(779))
        assertEquals(damage, nextAt(780))
        assertNull(nextAt(1_000))
    }

    @Test
    fun doubleDropDoesNotWaitAnExtraSecondOrResetOnSomeoneElsesMessage() {
        enqueue("/pchat Manti-core")
        enqueue("/pchat Fateful Stinger")
        assertEquals("/pchat Manti-core", nextAt(0))
        receive(60, "§9Party §8> §7Alice§f: Manti-core")
        receive(175, "Party > Bob: Alice: hello")
        receive(200, "Guild > Alice: hello")
        assertEquals("/pchat Fateful Stinger", nextAt(260))
    }

    @Test
    fun unrelatedCommandsDoNotResetOrWaitForThePartyCooldown() {
        enqueue("/pchat drop")
        enqueue("/pchat kill")
        enqueue("/warp hub")
        assertEquals("/pchat drop", nextAt(0))
        assertNull(nextAt(199))
        assertEquals("/warp hub", nextAt(200))
        receive(350, "Party > Alice: drop")
        assertNull(nextAt(400))
        assertEquals("/pchat kill", nextAt(550))
    }

    @Test
    fun preservesCooldownForOtherModsAndManualInput() {
        pending.sent(0L, "/PC hello")
        enqueue("/pchat kill")
        receive(40, "Party > Alice2: hello")
        assertNull(nextAt(300))
        receive(320, "Party > Alice: hello")
        pending.sent(TimeUnit.MILLISECONDS.toNanos(450), "warp hub")
        assertNull(nextAt(520))
        pending.sent(TimeUnit.MILLISECONDS.toNanos(600))
        assertNull(nextAt(799))
        assertEquals("/pchat kill", nextAt(800))
    }

    @Test
    fun skipsCancelledMessagesWithoutConsumingTheNextSlot() {
        pending.sent(0L, "pchat missing echo")
        var sameParty = true
        enqueue("/pchat old party") { sameParty }
        assertNull(nextAt(500))
        sameParty = false
        enqueue("/pc new party")
        assertEquals("/pc new party", nextAt(2_000))
        enqueue("/pchat next")
        receive(2_030, "Party > Alice: new party")
        assertNull(nextAt(2_229))
        assertEquals("/pchat next", nextAt(2_230))
    }
}
