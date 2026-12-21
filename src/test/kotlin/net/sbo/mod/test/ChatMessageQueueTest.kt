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
        val message = pending.next(now) ?: return null
        pending.sent(now, message.text.takeIf { it.startsWith("/") }?.drop(1), message)
        return message.text
    }

    private fun receive(ms: Long, line: String) {
        val match = ChatMessageQueue.partyEchoPattern.matcher(line)
        if (match.find() && ChatMessageQueue.isOwnPartySender(match.group(1), "Alice")) {
            pending.partyEcho(TimeUnit.MILLISECONDS.toNanos(ms), match.group(2))
        }
    }

    private fun retryable(text: String) {
        pending.add(Message(text, { true }, {}, retry = { "$text ~tag$it" }))
    }

    private fun refused(ms: Long, enabled: Boolean = true): Message? =
        pending.retryDuplicate(TimeUnit.MILLISECONDS.toNanos(ms), enabled)

    private fun lateEcho() {
        enqueue("/pchat A")
        retryable("/pchat B")
        enqueue("/pchat C")
        assertEquals("/pchat A", nextAt(0))
        assertEquals("/pchat B", nextAt(2_000))
        receive(2_050, "Party > Alice: A")
        assertNull(nextAt(2_250))
    }

    @Test
    fun lateEchoDoesNotReleaseNextMessageUntilCurrentEchoPlusDelay() {
        lateEcho()
        receive(2_300, "Party > Alice: B")
        assertNull(nextAt(2_499))
        assertEquals("/pchat C", nextAt(2_500))
    }

    @Test
    fun lateEchoAndAmbiguousRefusalKeepCurrentTimeout() {
        lateEcho()
        assertNull(refused(2_300))
        assertNull(nextAt(3_999))
        assertEquals("/pchat C", nextAt(4_000))
    }

    @Test
    fun repeatedIdenticalMessagesCannotBeDisambiguatedAfterTimeout() {
        enqueue("/pc same")
        retryable("/pchat same")
        enqueue("/pc next")
        assertEquals("/pc same", nextAt(0))
        assertEquals("/pchat same", nextAt(2_000))
        receive(2_050, "Party > Alice: same")
        assertNull(refused(2_060))
        assertNull(nextAt(3_999))
        assertEquals("/pc next", nextAt(4_000))
    }

    @Test
    fun duplicateEchoCannotConfirmASubsequentIdenticalSend() {
        enqueue("/pc same")
        retryable("/pchat same")
        assertEquals("/pc same", nextAt(0))
        receive(50, "Party > Alice: same")
        assertEquals("/pchat same", nextAt(250))
        receive(290, "Party > Alice: same")
        enqueue("/pc after")
        assertNull(nextAt(490))
        assertEquals("/pchat same ~tag1", refused(500)?.text)
        assertNull(nextAt(699))
        assertEquals("/pc after", nextAt(700))
    }

    @Test
    fun expiredRefusalAndEchoCannotPostponeTheNextSend() {
        retryable("/pc expired")
        enqueue("/pc next")
        assertEquals("/pc expired", nextAt(0))
        assertNull(refused(2_000))
        receive(2_050, "Party > Alice: expired")
        assertEquals("/pc next", nextAt(2_050))
    }

    @Test
    fun onlyTheExactCurrentBodyCountsAndOnlyOnce() {
        pending.sent(0L, "pc older")
        pending.sent(10_000_000L, "/PCHAT value: 42")
        enqueue("/pc next")
        receive(20, "Party > Alice: older")
        receive(30, "Party > Alice: value: 420")
        receive(40, "Party > Alice: unrelated")
        assertNull(nextAt(300))
        receive(310, "§9Party §8> §bAlice§f: §avalue: §b42")
        receive(390, "Party > Alice: value: 42")
        assertNull(nextAt(509))
        assertEquals("/pc next", nextAt(510))
    }

    @Test
    fun refusalOnlyReleasesItsOwnSendAndTaggedRetriesNeedTheirOwnEcho() {
        retryable("/pc drop")
        assertEquals("/pc drop", nextAt(0))
        pending.add(requireNotNull(refused(50)))
        assertNull(refused(55))
        assertNull(nextAt(249))
        assertEquals("/pc drop ~tag1", nextAt(250))
        enqueue("/pc next")
        receive(275, "Party > Alice: drop")
        assertNull(nextAt(475))
        receive(500, "Party > Alice: drop ~tag1")
        assertNull(refused(550))
        assertNull(nextAt(699))
        assertEquals("/pc next", nextAt(700))
    }

    @Test
    fun anotherModsSendInvalidatesTheRetryAndPreservesItsOwnDeadline() {
        retryable("/pc drop")
        assertEquals("/pc drop", nextAt(0))
        pending.sent(100_000_000L, "pc manual")
        assertNull(refused(150))
        enqueue("/pc next")
        assertNull(nextAt(350))
        receive(360, "Party > Alice: manual")
        assertEquals("/pc next", nextAt(560))
    }

    @Test
    fun refusalsRespectTheRetryBudgetAndUnrelatedChatDelay() {
        retryable("/achat drop")
        assertEquals("/achat drop", nextAt(0))
        pending.add(requireNotNull(refused(10)))
        assertEquals("/achat drop ~tag1", nextAt(200))
        pending.add(requireNotNull(refused(210)))
        assertEquals("/achat drop ~tag2", nextAt(400))
        assertNull(refused(410))
        retryable("/pc drop")
        assertEquals("/pc drop", nextAt(600))
        assertNull(refused(610, enabled = false))
        enqueue("/pc next")
        assertNull(nextAt(810))
        assertEquals("/pc next", nextAt(2_600))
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
