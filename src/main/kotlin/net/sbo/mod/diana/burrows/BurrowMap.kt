package net.sbo.mod.diana.burrows

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.sbo.mod.SBO
import net.sbo.mod.settings.categories.Debug
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.collection.TimeLimitedSet
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.GameCloseEvent
import net.sbo.mod.utils.http.Http.getBoolean
import net.sbo.mod.utils.http.SboApi
import net.sbo.mod.utils.hubcache.HubIsland
import net.sbo.mod.utils.math.SboVec
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.floor
import kotlin.time.Duration.Companion.hours
import net.sbo.mod.utils.events.annotations.SboModule

/**
 * Sends the blocks this player dug a particle-confirmed burrow from to the SBO backend, which adds them to one count
 * per block (no player data) to map where burrows spawn. Finished chains go along with all their blocks in order.
 * Only while the backend collects, it is switched on for one Diana mayor term; nothing is kept on disk.
 */
@SboModule
object BurrowMap {
    private const val SEND_TICKS = 20 * 60
    /** BURROW_UPLOAD_MAX_DIGS of the backend. */
    private const val MAX_PER_UPLOAD = 30
    private const val MAX_QUEUED = 300
    /** BURROW_UPLOAD_MAX_CHAINS of the backend. */
    private const val MAX_CHAINS_PER_UPLOAD = 5
    private const val MAX_QUEUED_CHAINS = 50
    /** A "not collecting" answer is asked again after this, so collection can start while the game runs. */
    private val RECHECK_NANOS = TimeUnit.MINUTES.toNanos(15)
    /** A burrow lives far shorter; its block is released earlier when it is dug, see [forget]. */
    private val COUNTED_FOR = 1.hours
    private const val MAX_FAILURES = 3

    @Serializable
    private data class Dig(val x: Int, val y: Int, val z: Int)

    /** The random id lets the backend ignore a chain that is sent again after a lost answer. */
    @Serializable
    private data class Chain(val id: String, val burrows: List<Dig>)

    @Serializable
    private data class Upload(val digs: List<Dig> = emptyList(), val chains: List<Chain> = emptyList())

    private enum class State { UNKNOWN, ASKING, ON, OFF }

    private val json = Json
    private var state = State.UNKNOWN
    private var checkedAtNanos: Long? = null
    private var sending = false
    private var failures = 0
    private val queue = ArrayDeque<Dig>()
    private val chainQueue = ArrayDeque<Chain>()
    /** Blocks counted, so the same burrow seen again (lobby switch, walking away and back) isn't counted twice. */
    private val counted = TimeLimitedSet<Dig>(COUNTED_FOR)

    fun init() {
        Register.onTick(SEND_TICKS) { send() }
    }

    /** Queues a burrow its particles confirmed, or says why it isn't (for the debug message). */
    fun record(pos: SboVec): String? {
        if (!Debug.sendBurrowSpots) return "Send Burrow Spots is off"
        val dig = digOf(pos)
        if (!dig.isOnHub()) return "outside the Hub island"
        if (dig in counted) return "already counted"
        if (!mayCollect()) return "the server is not collecting"
        if (queue.size >= MAX_QUEUED) return "queue full"
        queue.addLast(dig)
        counted.add(dig)
        return null
    }

    /** Queues the blocks of a finished chain in the order they were dug, or says why not (for the debug message). */
    fun recordChain(path: List<SboVec>): String? {
        if (!Debug.sendBurrowSpots) return "Send Burrow Spots is off"
        val burrows = path.map(::digOf)
        if (!burrows.all { it.isOnHub() }) return "outside the Hub island"
        if (!mayCollect()) return "the server is not collecting"
        if (chainQueue.size >= MAX_QUEUED_CHAINS) return "queue full"
        chainQueue.addLast(Chain(UUID.randomUUID().toString(), burrows))
        return null
    }

    /** False only after the backend said no. Until it answers everything is queued. */
    private fun mayCollect(): Boolean {
        val checked = checkedAtNanos
        val recheck = checked == null || System.nanoTime() - checked >= RECHECK_NANOS
        if (state == State.OFF && !recheck) return false
        if (state == State.UNKNOWN || state == State.OFF) askCollecting()
        return true
    }

    private fun Dig.isOnHub() = y in 0..255 && HubIsland.contains(x shr 4, z shr 4)

    /** The burrow on this block was dug or is gone, a burrow there later is a new one. */
    fun forget(pos: SboVec) {
        counted.remove(digOf(pos))
    }

    /** New burrows can reuse any block. Keep the observations already queued for upload. */
    internal fun forgetAll() = counted.clear()

    private fun digOf(pos: SboVec) = Dig(floor(pos.x).toInt(), floor(pos.y).toInt(), floor(pos.z).toInt())

    @SboEvent
    fun onGameClose(event: GameCloseEvent) {
        send()
    }

    private fun askCollecting() {
        state = State.ASKING
        SboApi.burrowsCollecting()
            .toJsonObject { body -> SBO.mc.execute { answered(body.getBoolean("collecting")) } }
            .error { SBO.mc.execute { answered(false) } }
    }

    private fun answered(collecting: Boolean) {
        state = if (collecting) State.ON else State.OFF
        checkedAtNanos = System.nanoTime()
        if (!collecting) clearQueues()
    }

    private fun clearQueues() {
        queue.clear()
        chainQueue.clear()
    }

    private fun send() {
        // Turned off with digs still queued: they stay on this client
        if (!Debug.sendBurrowSpots) return clearQueues()
        if (state != State.ON || sending || queue.isEmpty() && chainQueue.isEmpty()) return
        val batch = List(minOf(MAX_PER_UPLOAD, queue.size)) { queue.removeFirst() }
        val chains = List(minOf(MAX_CHAINS_PER_UPLOAD, chainQueue.size)) { chainQueue.removeFirst() }
        sending = true
        SboApi.burrowUpload(json.encodeToString(Upload(batch, chains)))
            .toJsonObject { body ->
                SBO.mc.execute {
                    sending = false
                    failures = 0
                    // Collection ended, or the key was refused: stop until the next check
                    if (!body.getBoolean("Success") || !body.getBoolean("collecting")) answered(false)
                }
            }
            .error {
                SBO.mc.execute {
                    sending = false
                    // Backend down or refusing the batch: stop until the next check instead of sending it every minute
                    if (++failures >= MAX_FAILURES) {
                        failures = 0
                        answered(false)
                    } else if (state == State.ON) {
                        // Offline or the cooldown, tried again with the next send
                        batch.asReversed().forEach { if (queue.size < MAX_QUEUED) queue.addFirst(it) }
                        chains.asReversed().forEach { if (chainQueue.size < MAX_QUEUED_CHAINS) chainQueue.addFirst(it) }
                    }
                }
            }
    }
}
