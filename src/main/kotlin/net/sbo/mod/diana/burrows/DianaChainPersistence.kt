package net.sbo.mod.diana.burrows

import com.google.gson.Gson
import com.google.gson.JsonObject
import net.sbo.mod.diana.guesses.ArrowGuessBurrow
import net.sbo.mod.diana.guesses.GuessEntry
import net.sbo.mod.utils.HypixelModApi
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.NewerDataVersion
import net.sbo.mod.utils.data.SkyBlockProfile
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.waypoint.Waypoint
import net.sbo.mod.utils.waypoint.WaypointKind.ARROW_GUESS
import net.sbo.mod.utils.waypoint.WaypointKind.ARROW_SUB_GUESS
import net.sbo.mod.utils.waypoint.WaypointKind.KNOWN_BURROW
import net.sbo.mod.utils.waypoint.WaypointKind.SPADE_GUESS
import net.sbo.mod.utils.waypoint.WaypointManager
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Future

/** The local restart snapshot. The diagnostic and waypoint trackers each restore their own evidence. */
internal object DianaChainPersistence {
    // Order also determines which marker wins during pending first-hit recovery.
    val waypointKinds = listOf(KNOWN_BURROW, SPADE_GUESS, ARROW_GUESS, ARROW_SUB_GUESS)
    private val kindsById = waypointKinds.associateBy { it.id }
    private const val VERSION = 1
    private val logger = LoggerFactory.getLogger("sbo")
    private val recoveryFormat = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT)

    internal data class SavedWaypoint(
        val type: String,
        val text: String,
        val pos: SboVec,
        val timesDug: Int,
        val confirmedByParticles: Boolean,
        val owners: Set<Int>,
        val observationExpiry: Long
    ) {
        val burrowType: BurrowType get() = BurrowType.fromSavedId(text)
    }

    internal data class SavedArrow(val candidates: List<SboVec>, val owner: Int?, val observationExpiry: Long)

    internal data class Snapshot(
        val version: Int,
        val started: StartedChainTracker.Snapshot,
        val waypointChains: ChainTracker.Snapshot,
        val waypoints: List<SavedWaypoint>,
        val arrows: List<SavedArrow>
    )

    internal data class Scope(val account: String, val profile: String, val alpha: Boolean) {
        val fileName get() = "diana-active-chains/${if (alpha) "alpha" else "main"}/$profile.json"
    }

    internal data class Network(val account: String, val alpha: Boolean) {
        val directory get() = "diana-active-chains/${if (alpha) "alpha" else "main"}/pending"
    }

    internal data class Record(val version: Int, val network: Network, val name: String?, val progress: PendingChains.Recovery)

    // Gson can create Kotlin objects with missing non-null members. Validate before presenting
    // a recovery button or touching any live solver state, including on the second read at click time.
    internal fun <T : Any> decode(gson: Gson, tree: JsonObject, type: Class<T>): T {
        val version = tree.get("version").asInt
        if (version > VERSION) throw NewerDataVersion("Newer Diana chain version $version")
        require(version == VERSION)
        val result = gson.fromJson(tree, type)
        when (result) {
            is Snapshot -> {
                result.started.possibilities.forEach { chains ->
                    chains.forEach { chain -> chain.targets.forEach { it.checkPosition() } }
                }
                validate(result.waypointChains, result.waypoints, result.arrows)
            }
            is Record -> {
                require(tree.getAsJsonObject("network").getAsJsonPrimitive("alpha").isBoolean)
                require(result.network.account.isNotBlank())
                val progress = result.progress
                require(progress.startedAt > 0)
                progress.events.forEach { event ->
                    requireNotNull(event.kind)
                    if (event.kind == PendingChains.Kind.DIG) {
                        requireNotNull(event.owner)
                        require(event.step in 1..requireNotNull(event.total))
                    }
                    event.block?.checkPosition()
                    event.targets.forEach { it.checkPosition() }
                }
                validate(progress.chains, progress.waypoints, progress.arrows)
            }
        }
        return result
    }

    private fun SboVec.checkPosition() {
        require(x.isFinite() && y.isFinite() && z.isFinite())
    }

    private fun validate(chains: ChainTracker.Snapshot, points: List<SavedWaypoint>, arrows: List<SavedArrow>) {
        chains.deadlines.forEach { (id, deadline) -> requireNotNull(id); requireNotNull(deadline) }
        chains.steps.forEach { step -> step.positions.forEach { it.checkPosition() } }
        points.forEach { point ->
            requireNotNull(point.type)
            requireNotNull(point.text)
            point.pos.checkPosition()
            point.owners.forEach { requireNotNull(it) }
        }
        arrows.forEach { arrow -> arrow.candidates.forEach { it.checkPosition() } }
    }

    private val session = Session(
        read = { DataManager.readDianaChains(it.account, it.fileName, Snapshot::class.java) },
        write = { scope, snapshot -> DataManager.writeDianaChains(scope.account, scope.fileName, snapshot) },
        archive = { path, record -> DataManager.writeDianaChains(record.network.account, path, record) },
        removeAfter = { account, path, result -> DataManager.removePendingChains(account, path, result) }
    )
    internal var pending: PendingChains? = null
        private set

    fun onProfile() {
        val id = SkyBlockProfile.id ?: return
        session.join(Scope(DataManager.dataDir, id, HypixelModApi.isAlpha))
    }

    fun awaitingProfile(isolate: Boolean, name: String?) {
        session.begin(Network(DataManager.dataDir, HypixelModApi.isAlpha), isolate, name)
    }

    fun disconnect() = session.disconnect()
    fun switchAccount() {
        disconnect()
        session.forget()
    }

    fun save() = session.save()

    internal fun recoveryTime(startedAt: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(startedAt).atZone(zone).format(recoveryFormat)

    /** Never infer the owner of an interrupted lookup from a subsequent login or a profile name. */
    fun recover() {
        val id = SkyBlockProfile.id ?: return Chat.chat("§e[SBO] Wait for a confirmed profile ID first.")
        val scope = Scope(DataManager.dataDir, id, HypixelModApi.isAlpha)
        val network = Network(scope.account, scope.alpha)
        val paths = DataManager.pendingChains(network.account, network.directory)
        if (paths.isEmpty()) return Chat.chat("§e[SBO] No pending Diana chains on this account and network.")
        val destination = DataManager.profileName(id) ?: id
        Chat.chat("§e[SBO] Recover only progress you recognize as belonging to $destination.")
        for (path in paths) {
            val record = DataManager.readDianaChains(network.account, path, Record::class.java) ?: continue
            if (record.network != network || record.version != VERSION) continue
            val time = recoveryTime(record.progress.startedAt)
            val warning = if (record.progress.cleared) " §cIncludes a clear!" else ""
            Chat.clickableChat(
                "§6${record.name ?: "Unknown profile"} §7$time, ${record.progress.events.size} events.$warning §a[Recover]",
                "Apply to $destination only if you played on that profile at this time."
            ) {
                if (SkyBlockProfile.id != id || DataManager.dataDir != scope.account || HypixelModApi.isAlpha != scope.alpha) {
                    return@clickableChat Chat.chat("§e[SBO] Switch back to $destination first.")
                }
                val available = DataManager.pendingChains(network.account, network.directory)
                val saved = if (path in available) DataManager.readDianaChains(scope.account, path, Record::class.java) else null
                if (saved == null || !session.recover(scope, path, saved)) {
                    Chat.chat("§c[SBO] Recovery unavailable, expired, or superseded by newer progress.")
                } else Chat.chat("§a[SBO] Applied pending chains to $destination.")
            }
        }
    }

    /** A pending session has no writable profile. Its journal belongs to exactly one lookup. */
    internal class Session(
        private val read: (Scope) -> Snapshot?,
        private val write: (Scope, Snapshot) -> Future<Boolean>,
        private val archive: (String, Record) -> Future<Boolean> = { _, _ -> error("No recovery store") },
        private val removeAfter: (String, String, Future<Boolean>) -> Unit = { _, _, _ -> }
    ) {
        private var scope: Scope? = null
        private val suspended = mutableMapOf<Scope, Snapshot>()
        private var lastSnapshot: Snapshot? = null
        private var lastWrite: Future<Boolean>? = null
        private var writeBlocked = false
        private var clock = DianaChainClock()
        private var waiting: Network? = null
        // Only unresolved commits need cleanup on a subsequent successful retry.
        private val committing = mutableMapOf<Scope, MutableMap<String, Future<Boolean>>>()
        private var previous: Scope? = null
        private var hint: String? = null
        private var path: String? = null
        private var checkpoint: Record? = null
        internal var journal: PendingChains? = null
            private set

        fun begin(network: Network, isolate: Boolean, name: String? = null, now: DianaChainClock = DianaChainClock()) {
            // A rapid warp can interrupt an idle lookup. Keep the original clock and live solver
            // only when there is no progress that could belong to the intervening server.
            if (!isolate && name == null && waiting == network && previous != null && path == null &&
                journal?.canRetain(capture(clock, now.nanoTime)) == true) return
            if (waiting != null) disconnect()
            val old = scope
            val retain = !isolate && old != null && old.account == network.account && old.alpha == network.alpha
            freeze()
            previous = old.takeIf { retain }
            if (!retain) BurrowDetector.clearChainState()
            waiting = network
            hint = name
            clock = now
            journal = PendingChains(if (retain) capture(clock, now.nanoTime) else null, now)
            pending = journal
        }

        private fun freeze() {
            val old = scope ?: return
            save()
            lastSnapshot?.let { suspended[old] = it }
            scope = null
            lastSnapshot = null
            lastWrite = null
            writeBlocked = false
        }

        fun join(next: Scope, now: DianaChainClock = DianaChainClock()) {
            if (scope == next) return
            if (scope != null || waiting?.let { it.account != next.account || it.alpha != next.alpha } == true) disconnect()
            val retained = previous != null
            val same = previous == next
            val saved = suspended.remove(next) ?: read(next)
            val changes = journal?.checkpoint(capture(clock, now.nanoTime))
            // Queue any remaining changes before replay. If a write fails or the process
            // exits during confirmation, the isolated recovery still contains the whole interval.
            if (changes != null) checkpoint(changes)
            val pendingPath = path
            if (saved != null && saved.version != VERSION) {
                logger.warn("Unsupported Diana chain snapshot version ${saved.version}")
                if (saved.version > VERSION) {
                    writeBlocked = true
                }
            }
            endLookup()
            scope = next
            clock = now
            try {
                val valid = saved?.takeIf { it.version == VERSION }
                when {
                    same -> Unit // Keep live arrows, in-flight digs and solver state intact.
                    changes != null && (valid != null || retained) && !changes.cleared -> changes.applyTo(valid, clock)
                    changes == null && valid != null -> restore(valid, clock)
                    changes == null -> BurrowDetector.clearChainState()
                }
                if (changes != null || pendingPath != null) {
                    save()
                    if (pendingPath != null) lastWrite?.let { cleanupAfter(next, pendingPath, it) }
                }
            } catch (e: RuntimeException) {
                logger.warn("Could not restore the saved Diana chains", e)
                writeBlocked = true
                BurrowDetector.clearChainState()
            }
        }

        private fun endLookup() {
            waiting = null
            if (pending === journal) pending = null
            journal = null
            previous = null
            checkpoint = null
            path = null
            hint = null
            lastWrite = null
        }

        fun disconnect() {
            if (waiting != null) save() else freeze()
            endLookup()
            BurrowDetector.clearChainState()
        }

        fun forget() {
            suspended.clear()
            committing.clear()
        }

        private fun cleanupAfter(target: Scope, file: String, result: Future<Boolean>) {
            committing.getOrPut(target) { mutableMapOf() }[file] = result
            removeAfter(target.account, file, result)
        }

        fun recover(target: Scope, file: String, record: Record): Boolean {
            if (scope != target || writeBlocked || record.version != VERSION || file in committing[target].orEmpty() ||
                record.network != Network(target.account, target.alpha)) return false
            val before = capture(clock)
            val now = DianaChainClock()
            try {
                if (!record.progress.canRecover(before, now)) return false
                record.progress.applyTo(before, now)
                clock = now
                save()
                val result = lastWrite ?: return false
                cleanupAfter(target, file, result)
                return true
            } catch (e: RuntimeException) {
                restore(before, now)
                logger.warn("Could not recover pending Diana chains", e)
                return false
            }
        }

        private fun checkpoint(progress: PendingChains.Recovery) {
            val network = waiting ?: return
            val record = Record(VERSION, network, hint, progress)
            if (record == checkpoint && lastWrite.succeededOrPending()) return
            val file = path ?: "${network.directory}/${UUID.randomUUID()}.json".also { path = it }
            checkpoint = record
            lastWrite = archive(file, record)
        }

        fun save() {
            val location = scope
            if (location == null) {
                journal?.checkpoint(capture(clock))?.let(::checkpoint)
                return
            }
            if (writeBlocked) return
            val snapshot = capture(clock)
            if (snapshot == lastSnapshot && lastWrite.succeededOrPending()) return
            lastSnapshot = snapshot
            val result = write(location, snapshot)
            lastWrite = result
            val files = committing[location] ?: return
            files.entries.removeIf { (_, prior) -> prior.isDone && prior.succeededOrPending() }
            if (files.isEmpty()) committing.remove(location)
            else for (file in files.keys) cleanupAfter(location, file, result)
        }

        private fun Future<Boolean>?.succeededOrPending() =
            this != null && (!isDone || runCatching { get() }.getOrDefault(false))
    }

    internal fun capture(clock: DianaChainClock, now: Long = System.nanoTime()): Snapshot {
        val started = BurrowDetector.startedChains
        started.estimate(now)
        ChainTracker.expire(now)
        val waypoints = waypointKinds.flatMap { kind ->
            WaypointManager.getWaypointsOfKind(kind).mapNotNull { waypoint ->
                val deadline = waypoint.observationDeadline()
                if (waypoint.dianaChainIds.isEmpty() && now - deadline >= 0) return@mapNotNull null
                SavedWaypoint(kind.id, waypoint.burrowType?.savedId ?: waypoint.text, waypoint.pos, waypoint.timesDug,
                    kind == KNOWN_BURROW && BurrowDetector.isParticleConfirmed(waypoint.pos),
                    waypoint.dianaChainIds, clock.save(deadline))
            }
        }
        val arrows = ArrowGuessBurrow.allGuesses.mapNotNull { arrow ->
            if (arrow.chainId == null && now - arrow.observationDeadline >= 0) return@mapNotNull null
            SavedArrow(arrow.getVisibleChain().toList(), arrow.chainId, clock.save(arrow.observationDeadline))
        }
        return Snapshot(VERSION, started.snapshot(clock), ChainTracker.snapshot(clock), waypoints, arrows)
    }

    internal fun restore(saved: Snapshot, clock: DianaChainClock) {
        BurrowDetector.clearChainState()
        BurrowDetector.startedChains.restore(saved.started, clock)
        ChainTracker.restore(saved.waypointChains, clock)

        restoreObservations(saved.waypoints, saved.arrows, clock)
    }

    internal fun restoreObservations(waypoints: List<SavedWaypoint>, arrows: List<SavedArrow>, clock: DianaChainClock) {
        for (entry in waypoints) {
            val kind = kindsById[entry.type] ?: continue
            val owners = entry.owners.filterTo(mutableSetOf(), ChainTracker::isActive)
            if (entry.owners.isNotEmpty() && owners.isEmpty()) continue
            val deadline = clock.restore(entry.observationExpiry)
            if (owners.isEmpty() && deadline == null) continue
            val pos = entry.pos
            val text = if (kind == ARROW_SUB_GUESS) WaypointManager.SUB_GUESS_LABEL else entry.text
            val existing = WaypointManager.getWaypointAt(pos, kind)
            if (existing != null) {
                existing.dianaChainIds += owners
                existing.timesDug = maxOf(existing.timesDug, entry.timesDug)
                if (kind == KNOWN_BURROW && entry.confirmedByParticles) BurrowDetector.restoreBurrow(existing, true)
                continue
            }
            val waypoint = if (kind == KNOWN_BURROW) Waypoint(entry.burrowType, pos.x, pos.y, pos.z)
            else Waypoint(text, pos.x, pos.y, pos.z, kind)
            waypoint.dianaChainIds = owners
            waypoint.dianaObservationDeadline = deadline
            waypoint.timesDug = entry.timesDug
            WaypointManager.addWaypoint(waypoint, playSound = false)
            if (kind == KNOWN_BURROW) BurrowDetector.restoreBurrow(waypoint, entry.confirmedByParticles)
        }

        for (entry in arrows) {
            val first = entry.candidates.firstOrNull() ?: continue
            if (entry.owner != null && !ChainTracker.isActive(entry.owner)) continue
            val deadline = clock.restore(entry.observationExpiry)
            if (entry.owner == null && deadline == null) continue
            val marker = WaypointManager.getWaypointAt(first, ARROW_GUESS) ?: continue
            val candidates = listOf(first) + entry.candidates.drop(1).filter {
                WaypointManager.getWaypointAt(it, ARROW_SUB_GUESS) != null
            }
            ArrowGuessBurrow.allGuesses.add(GuessEntry(candidates.toMutableList(), entry.owner,
                deadline ?: marker.creationNs))
        }
    }
}
