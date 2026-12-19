package net.sbo.mod.test

import net.sbo.mod.diana.LootshareNotification
import net.sbo.mod.diana.LootshareParty.Status
import net.sbo.mod.diana.PartyNames
import net.sbo.mod.diana.PendingSpawns
import net.sbo.mod.diana.RareMob
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class LootsharePartyTest {
    private val pending = PendingSpawns(30L)

    @Test
    fun consumesOnlyTheLatestMatchingAnnouncementOnce() {
        pending.record(RareMob.INQ, "Alice", 1)
        pending.record(RareMob.INQ, "Bob", 2)
        pending.record(RareMob.SPHINX, "Charlie", 3)
        assertNull(pending.consume(RareMob.KING, 4))
        assertEquals("Bob", pending.consume(RareMob.INQ, 5))
        assertNull(pending.consume(RareMob.INQ, 6))
        assertEquals("Charlie", pending.consume(RareMob.SPHINX, 7))
    }

    @Test
    fun acceptsLateChatAndDiscardsExpiredAndClearedAnnouncements() {
        assertNull(pending.consume(RareMob.KING, 0))
        pending.record(RareMob.KING, "Alice", 1)
        pending.record(RareMob.INQ, "Bob", 1)
        assertEquals("Alice", pending.consume(RareMob.KING, 31))
        assertNull(pending.consume(RareMob.INQ, 32))
        pending.record(RareMob.SPHINX, "Charlie", 33)
        pending.clear()
        assertNull(pending.consume(RareMob.SPHINX, 34))
    }

    @Test
    fun showsSilentMembersAndIgnoresDepartedLookups() {
        val self = UUID.randomUUID()
        val local = UUID.randomUUID()
        val remote = UUID.randomUUID()
        val gone = UUID.randomUUID()
        val requests = mutableListOf<UUID>()
        val profiles = mapOf(remote to CompletableFuture<String?>(), gone to CompletableFuture<String?>())
        val names = PartyNames({ if (it == local) "Alice" else null }) {
            requests.add(it)
            profiles.getValue(it)
        }
        val party = listOf(self, local, remote).map(UUID::toString)
        names.update(party + gone.toString(), self, 0)
        assertEquals(listOf("Me", "Alice", "[${remote.toString().take(8)}]", "[${gone.toString().take(8)}]"), names.members("Me"))
        names.update(party, self, 1)
        profiles.getValue(remote).complete("Bob")
        profiles.getValue(gone).complete("Charlie")
        names.update(party, self, 2)
        assertEquals(listOf("Me", "Alice", "Bob"), names.members("Me"))
        assertEquals(listOf(remote, gone), requests)
        names.clear()
        assertEquals(listOf("Me"), names.members("Me"))
    }

    @Test
    fun failedLookupBacksOffAndTabCanResolveImmediately() {
        val self = UUID.randomUUID()
        val party = listOf(UUID.randomUUID().toString())
        var tab: String? = null
        var calls = 0
        val names = PartyNames({ tab }) {
            calls++
            CompletableFuture.failedFuture(IllegalStateException())
        }
        names.update(party, self, 0)
        names.update(party, self, 1)
        names.update(party, self, TimeUnit.SECONDS.toNanos(30))
        assertEquals(1, calls)
        tab = "Bob"
        names.update(party, self, TimeUnit.SECONDS.toNanos(31))
        assertEquals(listOf("Me", "Bob"), names.members("Me"))
    }

    @Test
    fun notifiesOncePerEncounterAndDefersOnlyTheTitleForSpade() {
        val notification = LootshareNotification()
        val alerts = mutableListOf<String>()
        val full = listOf("Owner" to Status.SPAWNED) + List(5) { "Member$it" to Status.SHARED }
        fun update(id: Long, rows: List<Pair<String, Status>>, spade: Boolean = false) {
            notification.update(id, rows, spade, { alerts.add("sound") }, { alerts.add("title") })
        }
        update(1, full.takeLast(1))
        update(1, full + ("Other" to Status.MISSING))
        assertEquals(emptyList<String>(), alerts)
        repeat(2) { update(1, full, true) }
        assertEquals(listOf("sound"), alerts)
        repeat(2) { update(1, full) }
        assertEquals(listOf("sound", "title"), alerts)
        update(2, full.drop(1))
        update(1, full)
        assertEquals(listOf("sound", "title", "sound", "title"), alerts)
    }
}
