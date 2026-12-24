package net.sbo.mod.test

import com.google.gson.Gson
import net.sbo.mod.diana.burrows.BurrowDetector
import net.sbo.mod.diana.burrows.ChainTracker
import net.sbo.mod.diana.burrows.DianaChainClock
import net.sbo.mod.diana.burrows.DianaChainPersistence
import net.sbo.mod.diana.burrows.DianaChainPersistence.Network
import net.sbo.mod.diana.burrows.DianaChainPersistence.Record
import net.sbo.mod.diana.burrows.DianaChainPersistence.Scope
import net.sbo.mod.diana.burrows.DianaChainPersistence.Session
import net.sbo.mod.diana.burrows.DianaChainPersistence.Snapshot
import net.sbo.mod.diana.burrows.PendingChains
import net.sbo.mod.diana.burrows.BurrowType
import net.sbo.mod.diana.guesses.ArrowGuessBurrow
import net.sbo.mod.diana.guesses.GuessEntry
import net.sbo.mod.utils.data.pendingChainFiles
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.waypoint.WaypointKind.KNOWN_BURROW
import net.sbo.mod.utils.waypoint.WaypointKind.SPADE_GUESS
import net.sbo.mod.utils.waypoint.WaypointManager
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.ResourceLock
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.UUID
import java.util.concurrent.CompletableFuture

@ResourceLock("Diana waypoint chains")
class PendingChainsTest {
    private val network = Network("account", false)
    private val orange = Scope("account", "orange", false)
    private val apple = orange.copy(profile = "apple")
    private val a = SboVec(10.0, 75.0, 10.0)
    private val b = SboVec(100.0, 75.0, 10.0)
    private val files = mutableMapOf<Scope, Snapshot>()
    private val records = mutableMapOf<String, Record>()
    private var fail = false
    private var writes = 0
    private fun open() = Session(files::get, { scope, snapshot ->
        writes++
        if (!fail) files[scope] = snapshot
        CompletableFuture.completedFuture(!fail)
    }, { path, record ->
        val gson = Gson()
        records[path] = gson.fromJson(gson.toJson(record), Record::class.java)
        CompletableFuture.completedFuture(true)
    }, { _, path, committed -> if (committed.get()) records.remove(path) })
    private var session = open()

    @AfterEach
    fun cleanup() = session.disconnect()

    private fun dig(pos: SboVec, step: Int = 1, total: Int = 4) {
        val now = System.nanoTime()
        BurrowDetector.startedChains.onDig(step, total, pos, now)
        ChainTracker.onBurrowDug(step, total, pos, now)?.let(ChainTracker::retire)
    }

    private fun start(pos: SboVec, total: Int = 4) {
        dig(pos, total = total)
        WaypointManager.addSpadeGuess(pos, ChainTracker.onSpadeGuess(pos))
    }

    @Test
    fun `idle transfers keep live guesses until confirmation without renewing deadlines`() {
        session.join(orange)
        start(a)
        val original = WaypointManager.getWaypointAt(a, SPADE_GUESS)!!
        val clock = DianaChainClock()
        val deadlines = ChainTracker.snapshot(clock).deadlines
        repeat(3) {
            session.begin(network, false)
            assertSame(original, WaypointManager.getWaypointAt(a, SPADE_GUESS))
        }
        session.join(orange)
        assertSame(original, WaypointManager.getWaypointAt(a, SPADE_GUESS))
        assertEquals(deadlines, ChainTracker.snapshot(clock).deadlines)
        assertTrue(records.isEmpty())
    }

    @Test
    fun `expiring an observation between rapid transfers keeps unrelated guesses visible`() {
        session.join(orange)
        start(a)
        val original = WaypointManager.getWaypointAt(a, SPADE_GUESS)!!
        val now = DianaChainClock()
        WaypointManager.addArrowGuess(b, null, now.nanoTime + 1_000_000_000L)
        session.begin(network, false, now = now)
        session.begin(network, false, now = DianaChainClock(now.nanoTime + 2_000_000_000L, now.epochMillis + 2000))
        assertSame(original, WaypointManager.getWaypointAt(a, SPADE_GUESS))
        assertTrue(records.isEmpty())
    }

    @Test
    fun `profile change or network boundary ends idle retention immediately`() {
        for (next in listOf(network, network.copy(alpha = true), network.copy(account = "other"))) {
            session.join(orange)
            start(a)
            session.begin(network, false)
            assertTrue(WaypointManager.getWaypointAt(a, SPADE_GUESS) != null)
            if (next == network) session.begin(next, true, "Apple") else session.begin(next, false)
            assertNull(WaypointManager.getWaypointAt(a, SPADE_GUESS))
            session.disconnect()
        }
    }

    @Test
    fun `different confirmation after idle transfers only receives new progress`() {
        session.join(orange)
        start(a)
        repeat(3) { session.begin(network, false) }
        val frozen = files.getValue(orange)
        start(b)
        session.join(apple)
        assertEquals(frozen, files[orange])
        assertEquals(listOf(b), files.getValue(apple).waypoints.map { it.pos })
        assertNull(WaypointManager.getWaypointAt(a, SPADE_GUESS))
    }

    @Test
    fun `interrupted progress stays unassigned even with a retained profile`() {
        session.join(orange)
        start(a)
        session.begin(network, false)
        start(b)
        session.begin(network, false)
        session.join(apple)
        session.save()
        assertEquals(listOf(b), records.values.single().progress.waypoints.map { it.pos })
        assertTrue(files.getValue(apple).waypoints.isEmpty())
        assertEquals(listOf(a), files.getValue(orange).waypoints.map { it.pos })
    }

    @Test
    fun `same profile keeps live objects and confirmed saves never journal`() {
        session.join(orange)
        start(a)
        session.save()
        val original = WaypointManager.getWaypointAt(a, SPADE_GUESS)!!
        assertNull(DianaChainPersistence.pending)
        session.begin(network, false)
        session.save()
        assertTrue(records.isEmpty())
        start(b)
        session.save()
        assertEquals(1, files.getValue(orange).waypoints.size)
        assertEquals(1, records.size)
        session.join(orange)
        assertSame(original, WaypointManager.getWaypointAt(a, SPADE_GUESS))
        assertEquals(2, files.getValue(orange).waypoints.size)
        assertNull(DianaChainPersistence.pending)
        assertTrue(records.isEmpty())
        val count = writes
        repeat(3) { session.save() }
        assertEquals(count, writes)
    }

    @Test
    fun `different confirmation never carries the previous profile into an empty destination`() {
        session.join(orange)
        start(a)
        session.begin(network, false)
        val frozen = files.getValue(orange)
        start(b)
        session.save()
        assertEquals(listOf(b), records.values.single().progress.waypoints.map { it.pos })
        session.join(apple)
        assertEquals(frozen, files[orange])
        assertEquals(listOf(b), files.getValue(apple).waypoints.map { it.pos })
        assertEquals(1, BurrowDetector.startedChains.estimate().max)
    }

    @Test
    fun `explicit switch immediately isolates and remaps colliding chain IDs`() {
        session.join(apple)
        start(a)
        session.join(orange)
        start(b)
        session.begin(network, true, "Apple")
        assertTrue(WaypointManager.getWaypointsOfKind(SPADE_GUESS).isEmpty())
        start(b)
        session.join(apple)
        val snapshot = files.getValue(apple)
        assertEquals(2, snapshot.waypointChains.deadlines.size)
        assertEquals(2, snapshot.waypoints.map { it.owners.single() }.distinct().size)
        assertEquals(2, BurrowDetector.startedChains.estimate().max)
    }

    @Test
    fun `middle dig replaces previous generation with original deadline and arrow ownership`() {
        session.join(apple)
        start(a)
        session.disconnect()
        session.begin(network, true)
        dig(a, 2)
        val now = System.nanoTime()
        val expiry = now + DianaChainClock.LIFETIME_NANOS
        val candidates = listOf(b, b.copy(x = 105.0))
        val owner = ChainTracker.latestGeneration()
        session.journal!!.record(PendingChains.Kind.ARROW, a, now, owner = owner, targets = candidates)
        WaypointManager.addArrowGuess(b, owner, expiry)
        WaypointManager.addArrowSubGuess(candidates.last(), owner, expiry)
        ArrowGuessBurrow.allGuesses.add(GuessEntry(candidates.toMutableList(), owner, expiry))
        session.save()
        val deadline = records.values.single().progress.chains.deadlines.values.single()
        session.join(apple)
        val snapshot = files.getValue(apple)
        assertEquals(deadline, snapshot.waypointChains.deadlines.values.single())
        assertEquals(candidates, snapshot.arrows.single().candidates)
        assertEquals(snapshot.arrows.single().owner, snapshot.waypoints.first().owners.single())
        assertEquals(1, BurrowDetector.startedChains.estimate().max)
    }

    @Test
    fun `finish while awaiting cannot resurrect a saved chain`() {
        session.join(apple)
        start(a, 2)
        session.disconnect()
        session.begin(network, false)
        ChainTracker.onFinish(null, a)
        session.join(apple)
        assertTrue(files.getValue(apple).waypoints.isEmpty())
        assertEquals(0, BurrowDetector.startedChains.estimate().max)
    }

    @Test
    fun `pending death affects only its exact target`() {
        session.join(apple)
        start(a)
        start(b)
        session.disconnect()
        session.begin(network, false)
        session.journal!!.record(PendingChains.Kind.FAILURE, a)
        session.join(apple)
        assertEquals(listOf(b), files.getValue(apple).waypoints.map { it.pos })
    }

    @Test
    fun `Diana reset while waiting targets only the eventually confirmed profile`() {
        session.join(apple)
        start(b)
        session.join(orange)
        start(a)
        session.begin(network, false)
        start(b)
        BurrowDetector.onBurrowsReset()
        session.save()
        val progress = records.values.single().progress
        assertTrue(progress.cleared)
        assertTrue(progress.events.isEmpty())
        session.join(apple)
        assertTrue(files.getValue(apple).waypoints.isEmpty())
        assertTrue(files.getValue(apple).waypointChains.deadlines.isEmpty())
        assertEquals(a, files.getValue(orange).waypoints.single().pos)
    }

    @Test
    fun `only new digs survive a Diana reset during lookup and a restart`() {
        session.join(apple)
        start(a)
        session.begin(network, false)
        BurrowDetector.onBurrowsReset()
        start(b)
        session.join(apple)
        session.disconnect()
        session = open()
        session.join(apple)
        assertNull(WaypointManager.getWaypointAt(a, SPADE_GUESS))
        val guess = requireNotNull(WaypointManager.getWaypointAt(b, SPADE_GUESS))
        assertEquals(2, ChainTracker.stepAt(guess)?.step)
        assertEquals(1, BurrowDetector.startedChains.estimate().max)
    }

    @Test
    fun `failed destination write keeps pending record through restart until explicit recovery`() {
        session.begin(network, true)
        start(a)
        session.save()
        fail = true
        session.join(apple)
        session.disconnect()
        val (path, record) = records.entries.single()
        fail = false
        session = open()
        session.join(orange)
        assertEquals(0, BurrowDetector.startedChains.estimate().max)
        assertFalse(session.recover(apple, path, record))
        session.join(apple)
        assertFalse(session.recover(apple, path, record.copy(network = network.copy(alpha = true))))
        assertFalse(session.recover(apple, path, record.copy(network = network.copy(account = "other"))))
        assertTrue(session.recover(apple, path, record))
        assertTrue(records.isEmpty())
        assertEquals(a, files.getValue(apple).waypoints.single().pos)
    }

    @Test
    fun `unconfirmed disconnect and rapid second warp stay separately recoverable`() {
        session.begin(network, false)
        start(a)
        session.begin(network, false)
        start(b)
        session.disconnect()
        session.disconnect()
        assertEquals(0, writes)
        assertEquals(setOf(a, b), records.values.map { it.progress.waypoints.single().pos }.toSet())
    }

    @Test
    fun `shutdown checkpoint before first regular save never writes to last known profile`() {
        session.begin(network, false)
        start(a)
        session.save()
        session.save()
        assertEquals(0, writes)
        assertEquals(1, records.size)
        session.disconnect()
        session = open()
        session.join(orange)
        assertTrue(WaypointManager.getWaypointsOfKind(SPADE_GUESS).isEmpty())
        assertEquals(1, records.size)
    }

    @Test
    fun `expiry during pending lookup cannot restart the lifetime`() {
        session.join(apple)
        start(a)
        session.disconnect()
        val clock = DianaChainClock()
        session.begin(network, false, now = clock)
        start(b)
        val future = DianaChainClock(clock.nanoTime + 1_860_000_000_000L, clock.epochMillis + 1_860_000L)
        session.join(apple, future)
        assertTrue(files.getValue(apple).waypoints.isEmpty())
        assertEquals(0, BurrowDetector.startedChains.estimate(future.nanoTime).max)
    }

    @Test
    fun `manual replay rejects old clear after newer gameplay and expired recovery`() {
        session.begin(network, false)
        session.journal!!.clear()
        session.disconnect()
        val (path, record) = records.entries.single()
        session.join(orange)
        val now = DianaChainClock()
        val old = record.copy(progress = record.progress.copy(startedAt = now.epochMillis - 1_860_000L))
        assertFalse(session.recover(orange, path, old))
        start(b)
        val earlier = record.copy(progress = record.progress.copy(startedAt = now.epochMillis - 1000))
        assertFalse(session.recover(orange, path, earlier))
        assertEquals(b, WaypointManager.getWaypointsOfKind(SPADE_GUESS).single().pos)
    }

    @Test
    fun `first hit during confirmation promotes a saved guess without playing sound`() {
        session.join(apple)
        start(a)
        session.disconnect()
        session.begin(network, false)
        session.journal!!.record(PendingChains.Kind.FIRST_HIT, a, type = BurrowType.MOB)
        session.join(apple)
        val burrow = WaypointManager.getWaypointAt(a, KNOWN_BURROW)!!
        assertEquals(1, burrow.timesDug)
        assertEquals(BurrowType.MOB, burrow.burrowType)
        assertEquals("Mob", burrow.text)
        assertEquals(0, burrow.dianaChainIds.single())
        assertNull(WaypointManager.getWaypointAt(a, SPADE_GUESS))
    }

    @Test
    fun `failed old profile save survives switch to a different confirmed profile`() {
        session.join(orange)
        start(a)
        fail = true
        session.begin(network, true)
        fail = false
        start(b)
        session.join(apple)
        session.join(orange)
        assertEquals(a, WaypointManager.getWaypointsOfKind(SPADE_GUESS).single().pos)
    }

    @Test
    fun `unknown snapshot version is never overwritten on confirmation`() {
        session.join(apple)
        start(a)
        session.disconnect()
        val newer = files.getValue(apple).copy(version = 99)
        files[apple] = newer
        session = open()
        session.begin(network, false)
        start(b)
        session.join(apple)
        session.save()
        session.disconnect()
        assertEquals(newer, files.getValue(apple))
        assertEquals(1, records.size)
    }

    @Test
    fun `retry after failed confirmation retires the recovery only after commit`() {
        session.begin(network, false)
        start(a)
        fail = true
        session.join(apple)
        val (file, record) = records.entries.single()
        assertFalse(session.recover(apple, file, record))
        assertTrue(files.isEmpty())
        fail = false
        session.save()
        assertTrue(records.isEmpty())
        assertEquals(a, files.getValue(apple).waypoints.single().pos)
    }

    @Test
    fun `pending cleanup expires only old recovery files`(@TempDir folder: File) {
        val current = File(folder, "${UUID.randomUUID()}.json").apply { writeText("{}") }
        val old = File(folder, "${UUID.randomUUID()}.json").apply { writeText("{}") }
        val unrelated = File(folder, "settings.json").apply { writeText("{}") }
        val cutoff = current.lastModified() - 1_860_000L
        assertTrue(old.setLastModified(cutoff))
        assertTrue(unrelated.setLastModified(cutoff))
        assertEquals(listOf(current), pendingChainFiles(folder))
        assertFalse(old.exists())
        assertTrue(unrelated.exists())
    }

    @Test
    fun `a network change archives unresolved progress without applying it to Alpha`() {
        session.begin(network, false)
        start(a)
        session.join(orange.copy(alpha = true))
        session.save()
        assertTrue(files.values.single().waypoints.isEmpty())
        assertEquals(network, records.values.single().network)
        assertEquals(a, records.values.single().progress.waypoints.single().pos)
    }

    @Test
    fun `overlapping waypoint shares both remapped owners without duplicate markers`() {
        session.join(orange)
        start(a)
        session.disconnect()
        session.begin(network, false)
        start(a)
        session.join(orange)
        val point = files.getValue(orange).waypoints.single()
        assertEquals(setOf(0, 1), point.owners)
        ChainTracker.retire(0)
        assertEquals(setOf(1), WaypointManager.getWaypointAt(a, SPADE_GUESS)!!.dianaChainIds)
    }
    @Test
    fun `first confirmation restores progress collected during its lookup`() {
        session.begin(network, true, "Orange")
        start(a)
        session.join(orange)
        assertTrue(WaypointManager.getWaypointAt(a, SPADE_GUESS) != null)
        assertEquals(listOf(a), files.getValue(orange).waypoints.map { it.pos })
        assertTrue(records.isEmpty())
    }

    @Test
    fun `limbo restores confirmed progress while leaving uncertain progress isolated`() {
        session.join(orange)
        start(a)
        session.begin(network, false)
        start(b)
        session.disconnect()
        session.begin(network, false)
        session.join(orange)
        assertTrue(WaypointManager.getWaypointAt(a, SPADE_GUESS) != null)
        assertNull(WaypointManager.getWaypointAt(b, SPADE_GUESS))
        assertTrue(records.values.any { record -> record.progress.waypoints.any { it.pos == b } })
    }

}
