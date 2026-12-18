package net.sbo.mod.test

import net.sbo.mod.partyfinder.EventRecord
import net.sbo.mod.partyfinder.EventRecord.Counts
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64

class EventRecordTest {
    private val accountA = "a".repeat(32)
    private val accountB = "b".repeat(32)
    private val record = mapOf("p1" to mapOf(529 to Counts(1200, 3_600_000), 528 to Counts(50, 600_000)), "p2" to mapOf(529 to Counts(3, 1000)))

    @Test
    fun `a saved record reads back the same, for the same account only`() {
        val text = EventRecord.encode(accountA, record)
        assertEquals(record, EventRecord.decode(text, accountA))
        // Sent to a friend: the other account starts over
        assertNull(EventRecord.decode(text, accountB))
    }

    @Test
    fun `the file starts with a notice and hides its numbers`() {
        val text = EventRecord.encode(accountA, record)
        assertTrue(text.startsWith("SBO event record. Do not edit, move or copy this file.\n"))
        assertTrue("1200" !in text)
    }

    @Test
    fun `a broken or empty file counts as none`() {
        val text = EventRecord.encode(accountA, record)
        assertNull(EventRecord.decode("", accountA))
        assertNull(EventRecord.decode("SBO event record.\n---\nnot base64 at all!", accountA))
        assertNull(EventRecord.decode(text.substringBefore("---"), accountA))
        val notJson = "x\n---\n" + Base64.getEncoder().encodeToString("[1,2".toByteArray())
        assertNull(EventRecord.decode(notJson, accountA))
        // Negative counts are dropped, the rest stays
        val body = """{"uuid":"$accountA","profiles":{"p1":{"529":{"burrows":-5,"playtimeMs":10},"528":{"burrows":2,"playtimeMs":3}}}}"""
        val edited = "x\n---\n" + Base64.getEncoder().encodeToString(body.toByteArray())
        assertEquals(mapOf("p1" to mapOf(528 to Counts(2, 3))), EventRecord.decode(edited, accountA))
    }

    @Test
    fun `playtime counts from one activity to the next, never across a long break`() {
        val limit = EventRecord.GAP_LIMIT_MS
        assertEquals(0L, EventRecord.addedPlaytime(null, 1000, limit))
        assertEquals(10_000L, EventRecord.addedPlaytime(0, 10_000, limit))
        assertEquals(limit, EventRecord.addedPlaytime(0, limit, limit))
        assertEquals(0L, EventRecord.addedPlaytime(0, limit + 1, limit))
        // A clock that goes back adds nothing
        assertEquals(0L, EventRecord.addedPlaytime(5000, 1000, limit))
    }

    @Test
    fun `the higher count wins, they are never added up`() {
        assertEquals(Counts(100, 50), EventRecord.higher(Counts(100, 50), Counts(90, 900)))
        assertEquals(Counts(120, 10), EventRecord.higher(Counts(100, 50), Counts(120, 10)))
        assertEquals(Counts(100, 60), EventRecord.higher(Counts(100, 50), Counts(100, 60)))
    }

    @Test
    fun `play counted from zero before the server copy arrived goes on top of it, a file's counts never do`() {
        assertEquals(Counts(55, 1100), EventRecord.merged(Counts(5, 100), Counts(50, 1000), startedHere = true))
        assertEquals(Counts(50, 1000), EventRecord.merged(Counts(5, 100), Counts(50, 1000), startedHere = false))
        assertEquals(Counts(60, 900), EventRecord.merged(Counts(60, 900), Counts(50, 1000), startedHere = false))
    }

    @Test
    fun `only the current and the last mayor term are kept`() {
        val all = mapOf("p1" to mapOf(527 to Counts(1, 1), 528 to Counts(2, 2), 529 to Counts(3, 3)), "p2" to mapOf(520 to Counts(4, 4)))
        assertEquals(mapOf("p1" to mapOf(528 to Counts(2, 2), 529 to Counts(3, 3))), EventRecord.prune(all, 529))
    }

    @Test
    fun `burrows are split by the rarity of the summoned griffin, mobs and drops add only playtime`() {
        var c = Counts()
        c = EventRecord.added(c, 1, 0, "MYTHIC")
        c = EventRecord.added(c, 0, 4000, "MYTHIC")
        c = EventRecord.added(c, 1, 3000, "LEGENDARY")
        c = EventRecord.added(c, 1, 2000, EventRecord.NO_GRIFFIN)
        c = EventRecord.added(c, 1, 2000, EventRecord.UNKNOWN_GRIFFIN)
        assertEquals(Counts(4, 11000, mapOf("MYTHIC" to 1L, "LEGENDARY" to 1L, "COMMON" to 1L, "UNKNOWN" to 1L)), c)
    }

    @Test
    fun `the griffin split and the mob burrows read back, a file of an older version has none`() {
        val split = mapOf("p1" to mapOf(529 to Counts(30, 60_000, mapOf("MYTHIC" to 25L, "UNKNOWN" to 5L), mapOf("MYTHIC" to 18L))))
        assertEquals(split, EventRecord.decode(EventRecord.encode(accountA, split), accountA))
        val old = "x\n---\n" + Base64.getEncoder().encodeToString("""{"uuid":"$accountA","profiles":{"p1":{"529":{"burrows":3,"playtimeMs":9}}}}""".toByteArray())
        assertEquals(mapOf("p1" to mapOf(529 to Counts(3, 9))), EventRecord.decode(old, accountA))
    }

    @Test
    fun `the split and mob burrows of play from zero go on top of the server copy's`() {
        val local = Counts(5, 100, mapOf("MYTHIC" to 5L), mapOf("MYTHIC" to 3L))
        val server = Counts(50, 1000, mapOf("MYTHIC" to 40L, "LEGENDARY" to 10L), mapOf("LEGENDARY" to 7L))
        assertEquals(
            Counts(55, 1100, mapOf("MYTHIC" to 45L, "LEGENDARY" to 10L), mapOf("MYTHIC" to 3L, "LEGENDARY" to 7L)),
            EventRecord.merged(local, server, startedHere = true),
        )
    }
}
