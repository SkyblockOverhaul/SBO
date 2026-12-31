package net.sbo.mod.diana.guesses

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.DustParticleOptions
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.phys.AABB
import net.sbo.mod.SBO
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.DianaState
import net.sbo.mod.diana.burrows.BurrowDetector
import net.sbo.mod.diana.burrows.BurrowParticleClock
import net.sbo.mod.diana.burrows.ChainTracker
import net.sbo.mod.diana.guesses.ArrowGuessRetry.Aim
import net.sbo.mod.settings.categories.Burrows
import net.sbo.mod.settings.categories.Debug
import net.sbo.mod.settings.categories.Performance
import net.sbo.mod.utils.HypixelModApi
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.collection.TimeLimitedSet
import net.sbo.mod.utils.events.DianaEvents
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.diana.BurrowDugEvent
import net.sbo.mod.utils.events.impl.game.TickEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import net.sbo.mod.utils.events.impl.packets.ParticleReceiveEvent
import net.sbo.mod.utils.game.ServerStats
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.hubcache.FakeChunk
import net.sbo.mod.utils.hubcache.HubIsland
import net.sbo.mod.utils.math.RaycastUtils
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.waypoint.Waypoint
import net.sbo.mod.utils.waypoint.WaypointKind.ARROW_GUESS
import net.sbo.mod.utils.waypoint.WaypointManager
import java.util.concurrent.TimeUnit
import java.util.function.BooleanSupplier
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

/**
 * A utility object to guess the location of Griffin Burrows based on arrow particle effects.
 *
 * The credits to this object go fully to "SidOfThe7Cs" who made this incredible logic in the Skyhanni Mod:
 *
 * https://github.com/hannibal002/SkyHanni/pull/4916
 */
object ArrowGuessBurrow {
    private const val SHAFT_LENGTH = 20
    private const val SHAFT_STEP = 0.1
    private const val HEAD_OFFSET = 0.08
    private const val PARTICLE_TOLERANCE = 0.005
    // One more representable squared distance can still round down to the tolerance under sqrt.
    private val shaftToleranceSq = (PARTICLE_TOLERANCE * PARTICLE_TOLERANCE).let {
        val next = Math.nextUp(it)
        if (sqrt(next) <= PARTICLE_TOLERANCE) next else it
    }
    // The old integer check accepted fractional distances up to the next whole block.
    private val CLOSE_RANGE = 0.0..<118.0
    private val MEDIUM_RANGE = 112.0..<283.0
    private val FAR_RANGE = 281.0..<601.0
    private const val REDRAW_SAMPLES = 8
    /** How far off the arrow a block can be per block of distance, its particles are rounded to floats. At most 0.0000044 was measured. */
    private const val MAX_LINE_ERROR = 0.00001
    /**
     * The Hub island. Guesses outside of it are never valid. The min is exclusive and the max inclusive.
     * Measured with /sbodebughubscan (Nov 2026). The fairy forest has grass up to x 203 since the Hub update.
     * The rest is where burrows were ever dug, from the backend (Dec 2026): x -281..203, y 71..100, z -206..192.
     * There is more grass than that, down to y 41 in the crypts. The max is one more because an arrow starts and
     * ends in the middle of a block. Before: x -283..175, y 60..105.
     */
    val HUB_BOUNDS = AABB(-282.0, 70.0, -207.0, 204.0, 101.0, 193.0)
    private val recentFoundArrows = TimeLimitedSet<RaycastUtils.Ray>(18.seconds)
    private val pendingRetries = mutableMapOf<SboVec, PendingArrow>()
    private val recentlyRetriedOrigins = TimeLimitedSet<SboVec>(4.seconds)
    private var lastArrowOrigin: SboVec? = null
    /** The guess the Use Spade title shows for and where its arrow starts, see [isTie]. */
    private var tie: Pair<GuessEntry, SboVec>? = null
    // An arrow comes at most 0.11 s after its dig (563 arrows), 0.5 to 1.4 s when particles queue up (/particlequality 5).
    //  Later than 3 s it's not from that dig, like when the dig message is hidden.
    private val LATE_ARROW_NANOS = 300_000_000L..3_000_000_000L
    private var lastDig = 0L
    private var lastDigEvent: BurrowDugEvent? = null
    /** The last arrow came late after its dig, so the burrow particles come late too and can't drop a guess. */
    private var particlesLate = false
    /** The arrow particles around each recently clicked block an arrow can start at. */
    private val arrowParticles = HashMap<SboVec, ArrowParticles>()
    val recentAttackedBlocks = TimeLimitedSet<SboVec>(4.seconds)
    val recentArrowOriginCandidates = TimeLimitedSet<SboVec>(4.seconds)
    val allGuesses = mutableListOf<GuessEntry>()
    private data class PendingRemoval(val chain: Int?, val condition: BooleanSupplier)
    private val toRemove = mutableMapOf<Waypoint, PendingRemoval>()
    private const val MAX_INVALID_CACHE_SIZE = 1_000_000

    private val invalidCache = mutableSetOf<SboVec>()

    private var invalidCacheCapWarningSent = false

    private data class ParticleSample(val range: OpenEndRange<Double>, val time: Long)

    private class ArrowParticles {
        val samples = linkedSetOf<SboVec>()
        val tips = mutableListOf<ArrowTip>()
        val diagnostics = if (Debug.chunkAndArrowDiagnostics) ParticleDiagnostics() else null
    }

    private class ParticleDiagnostics {
        private val samples = linkedMapOf<SboVec, ParticleSample>()
        private var duplicates = 0
        private var duplicatesInAnotherRange = 0

        fun record(point: SboVec, range: OpenEndRange<Double>) {
            val previous = samples[point]
            if (previous == null) {
                samples[point] = ParticleSample(range, System.nanoTime())
            } else {
                duplicates++
                if (range != previous.range) duplicatesInAnotherRange++
            }
        }

        fun describe(referenceTime: Long): String = samples.entries.joinToString(
            prefix = "unique=${samples.size} duplicates=$duplicates duplicatesInAnotherRange=$duplicatesInAnotherRange particles=[",
            postfix = "]"
        ) { (point, sample) -> "${(sample.time - referenceTime).nanoseconds} $point range=${sample.range}" }
    }

    private data class DrawnArrow(val block: SboVec, val aim: Aim, val particles: ArrowParticles, val time: Long)

    private class PendingArrow(
        val retry: ArrowGuessRetry,
        val particlesWereLate: Boolean,
        val diagnostics: RetryDiagnostics?
    )

    private class RetryDiagnostics(
        val initialDraw: String,
        val initialContext: String,
        firstFailure: String
    ) {
        val failures = mutableListOf(firstFailure)
        val redrawSamples = mutableListOf<String>()
        var redraws = 0
    }

    internal fun clearChainGuesses() {
        allGuesses.clear()
        toRemove.clear()
        resetArrowDetection()
    }

    internal fun resetArrowDetection() {
        arrowParticles.clear()
        recentAttackedBlocks.clear()
        recentArrowOriginCandidates.clear()
        recentFoundArrows.clear()
        pendingRetries.clear()
        recentlyRetriedOrigins.clear()
        lastArrowOrigin = null
        lastDig = 0L
        lastDigEvent = null
        particlesLate = false
        BurrowDetector.cancelSpade("failure")
        endTie()
    }

    fun invalidCacheSize(): String = "${invalidCache.size} / $MAX_INVALID_CACHE_SIZE"

    fun estimatedInvalidCacheMemoryBytes(): Long {
        val size = invalidCache.size
        if (size == 0) return 0L

        // LinkedHashSet's backing table uses a power-of-two capacity
        // and a default load factor of 0.75.
        var capacity = 16
        while (size > capacity * 0.75) {
            capacity *= 2
        }

        // Approximate:
        // SboVec: 40 bytes
        // LinkedHashMap entry: 40 bytes
        // Bucket reference: 4 bytes per table slot
        return size * 80L + capacity * 4L
    }

    fun clearInvalidCache() {
        invalidCache.clear()
        invalidCacheCapWarningSent = false
    }

    fun queueRemoval(waypoint: Waypoint, chain: Int?, condition: BooleanSupplier) {
        toRemove[waypoint] = PendingRemoval(chain, condition)
    }

    fun flushRemovals() {
        val iterator = toRemove.entries.iterator()
        while (iterator.hasNext()) {
            val (waypoint, pending) = iterator.next()
            if (!isPendingRemoval(waypoint, pending)) {
                iterator.remove()
            } else if (pending.condition.asBoolean) {
                WaypointManager.removeArrowWaypoint(waypoint.pos, ARROW_GUESS, pending.chain)
                iterator.remove()
            }
        }
    }

    private fun isPendingRemoval(waypoint: Waypoint, pending: PendingRemoval): Boolean =
        WaypointManager.getWaypointAt(waypoint.pos, ARROW_GUESS) === waypoint &&
            (pending.chain == null || pending.chain in waypoint.dianaChainIds)

    fun removeSubGuessFromInternalState(pos: SboVec) {
        allGuesses.forEach { it.removeSubGuess(pos) }
    }

    fun removeArrowGuessFromSubGuess(pos: SboVec) {
        val target = pos.roundLocationToBlock()
        val toRemove = allGuesses.filter {
            it.getRemaining().any { guess -> guess.roundLocationToBlock() == target}
        }
        toRemove.forEach { it.removeAllWaypoints() }
        allGuesses.removeAll(toRemove.toSet())
    }

    private fun guessesAt(pos: SboVec): List<GuessEntry> {
        val search = pos.roundLocationToBlock()
        return allGuesses.filter {
            val guess = it.getCurrent().roundLocationToBlock()
            guess.x == search.x && guess.y == search.y && guess.z == search.z
        }
    }

    fun removeFromInternalState(pos: SboVec) {
        val containList = guessesAt(pos)
        containList.forEach { it.removeAllWaypoints() }
        allGuesses.removeAll(containList.toSet())
    }

    fun removeOrMoveFromInternalState(pos: SboVec) {
        val containList = guessesAt(pos)
        val toRemove = mutableSetOf<GuessEntry>()
        containList.forEach {
            it.pruneSubGuesses(::isBlockValid)
            if (!it.moveToNext()) {
                toRemove.add(it)
                it.removeAllWaypoints()
            }
        }
        allGuesses.removeAll(toRemove)
    }

    @SboEvent
    fun onReceiveParticle(event: ParticleReceiveEvent) {
        if (!Burrows.arrowGuess || !World.isInHub()) return

        val packet = event.packet
        if (!packet.isRelevant()) return

        val range = getArrowRange(packet.xDist, packet.yDist, packet.zDist) ?: return
        val arrow = findArrow(SboVec(packet.x, packet.y, packet.z), range) ?: return
        val pending = pendingRetries[arrow.block]
        if (pending != null) {
            val queued = pending.retry.offerRedraw(arrow.aim)
            if (Debug.chunkAndArrowDiagnostics) pending.diagnostics?.let {
                it.redraws++
                if (queued || it.redrawSamples.size < REDRAW_SAMPLES) {
                    it.redrawSamples.add("queued=$queued ${describeDraw(arrow, pending.retry.startedAt)}")
                }
            }
            return
        }

        lastArrowOrigin = arrow.block
        val trace = if (Debug.chunkAndArrowDiagnostics) ArrowGuessSearchTrace(invalidCache.size, arrow.time) else null
        val particlesWereLate = arrow.time - lastDig in LATE_ARROW_NANOS
        val result = solveArrow(arrow.aim, particlesWereLate, trace)
        if (result == SearchResult.SOLVED) return

        val refitted = refitArrow(arrow.aim.ray, arrow.particles.samples)?.let { Aim(it, range) }
        val retry = ArrowGuessRetry(arrow.aim, refitted, arrow.time, recheckCachedBlocksFirst = result == SearchResult.CACHED_MISS)
        val diagnostics = trace?.let {
            RetryDiagnostics(
                "${describeDraw(arrow, arrow.time)} fittedRay=${refitted?.ray}",
                describeContext(arrow.time), describeFailure(0, "INITIAL", arrow.aim, arrow.time, it)
            )
        }
        pendingRetries[arrow.block] = PendingArrow(retry, particlesWereLate, diagnostics)
        recentlyRetriedOrigins.add(arrow.block)
    }

    @SboEvent
    fun onTick(event: TickEvent) {
        if (pendingRetries.isNotEmpty()) {
            if (Burrows.arrowGuess && World.isInHub()) retryArrows() else pendingRetries.clear()
        }
        toRemove.entries.removeIf { (waypoint, pending) -> !isPendingRemoval(waypoint, pending) }
        if (allGuesses.isNotEmpty() && World.isInHub()) updateGuesses()
        tie?.let { (guess, origin) -> if (guess !in allGuesses || !isTie(guess, origin)) endTie() }
    }

    @SboEvent
    fun onBurrowDug(event: BurrowDugEvent) {
        if (!Burrows.arrowGuess) return
        endTie()
        lastDig = System.nanoTime()
        lastDigEvent = if (Debug.chunkAndArrowDiagnostics) event else null
    }

    /** In-flight arrow detection belongs to the old lobby. Already solved guesses keep their chains and deadlines. */
    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) {
        // The old lobby can no longer acknowledge a dig. Keep guesses that recorded a first dig.
        flushRemovals()
        toRemove.clear()
        resetArrowDetection()
    }

    /**
     * Called when the spade guess is exact. A burrow on a block an arrow can point at is the one it points at.
     * @param pos The block the burrow is on.
     */
    fun onSpadeGuess(pos: SboVec) {
        for (guess in allGuesses) {
            if (guess.getRemaining().isEmpty() || pos !in guess.getVisibleChain()) continue
            guess.keepOnly(pos)
        }
    }

    /**
     * Whether the blocks the arrow likely points at (see [GuessEntry.getLikely]) are too far apart to tell by the burrow's
     * particles. The ones in range of them at the dug burrow are told right there.
     * @param origin Where the arrow starts.
     */
    private fun isTie(guess: GuessEntry, origin: SboVec): Boolean {
        val far = guess.getLikely().filter { it.distanceTo(origin) > BurrowParticleClock.SHOWN_RANGE }
        return far.any { it.distanceTo(far[0]) > BurrowParticleClock.SHOWN_RANGE }
    }

    /** The chance in percent of the guess at [pos] (see [GuessEntry.getChance]), null if two arrows point there. */
    internal fun chanceAt(pos: SboVec): Int? = allGuesses.singleOrNull { it.getCurrent() == pos }?.getChance()

    private fun endTie() {
        if (tie == null) return
        tie = null
        BurrowDetector.cancelSpade("tie")
    }

    private fun retryArrows() {
        val now = System.nanoTime()
        val iterator = pendingRetries.iterator()
        while (iterator.hasNext()) {
            val (block, pending) = iterator.next()
            val retry = pending.retry
            val attempt = retry.nextDue(now) ?: continue
            val diagnostics = if (Debug.chunkAndArrowDiagnostics) pending.diagnostics else null
            val trace = diagnostics?.let { ArrowGuessSearchTrace(invalidCache.size, now) }
            val solved = solveArrow(attempt.aim, pending.particlesWereLate, trace, recheckInvalidCache = true) == SearchResult.SOLVED
            if (!solved && trace != null) {
                diagnostics.failures.add(describeFailure(retry.attempts, attempt.source.name, attempt.aim, retry.startedAt, trace))
            }
            if (!solved && !retry.exhausted) continue

            iterator.remove()
            if (solved) {
                recentFoundArrows.add(attempt.aim.ray)
            } else {
                reportFailure(block, retry, diagnostics, now)
            }
            arrowParticles.remove(block)
        }
    }

    private fun reportFailure(block: SboVec, retry: ArrowGuessRetry, diagnostics: RetryDiagnostics?, now: Long) {
        val latestArrow = lastArrowOrigin == block
        val showTitle = latestArrow && Burrows.showTitleWhenFailure && Burrows.spadeGuess && DianaState.hasSpade
        if (diagnostics == null) {
            SBO.logger.warn("[SBO Arrow Guess] Retries exhausted after {} retries", retry.attempts)
        } else {
            val clickStillTracked = block in recentArrowOriginCandidates
            SBO.logger.warn(buildString {
                appendLine("[SBO Arrow Guess] Retries exhausted originBlock=$block attempts=${diagnostics.failures.size} " +
                    "elapsed=${(now - retry.startedAt).nanoseconds} redraws=${diagnostics.redraws} " +
                    "titleRequested=$showTitle latestArrow=$latestArrow clickStillTracked=$clickStillTracked")
                appendLine("Initial context ${diagnostics.initialContext}")
                appendLine("Initial draw ${diagnostics.initialDraw}")
                diagnostics.redrawSamples.forEach { appendLine("Redraw $it") }
                arrowParticles[block]?.diagnostics?.let { appendLine("Incomplete redraw ${it.describe(retry.startedAt)}") }
                diagnostics.failures.forEach { append(it) }
                append("Final context ${describeContext(System.nanoTime())}")
            })
        }
        if (showTitle) BurrowDetector.requestSpade("failure")
    }

    private fun describeDraw(arrow: DrawnArrow, startedAt: Long) =
        "at=${(arrow.time - startedAt).nanoseconds} aim=${arrow.aim} ${arrow.particles.diagnostics?.describe(startedAt)}"

    private fun describeContext(now: Long): String {
        val dig = lastDigEvent?.let { "${it.currentBurrow}/${it.maxBurrow} chainFinish=${it.fromChainFinish}" }
        val player = mc.player?.blockPosition()
        return "playerBlock=$player alpha=${HypixelModApi.isAlpha} bounds=$HUB_BOUNDS lineTolerance=$MAX_LINE_ERROR " +
            "lastDig=$dig digAge=${ageOf(now, lastDig)} lastWaypointClick=${DianaEvents.lastWaypointClicked} " +
            "confirmedDigBlock=${DianaEvents.confirmedDigBlock(now)} recentOriginBlocks=${recentArrowOriginCandidates.toList()} " +
            "recentAttacks=${recentAttackedBlocks.toList()} timePacketAge=${ageOf(now, ServerStats.lastPacket)} " +
            "chunkCache=${Performance.hubChunkCache} cacheHubIslandOnly=${Performance.chunkCacheHubIslandOnly} " +
            "renderHubIslandOnly=${Performance.chunkCacheRenderHubIslandOnly} " +
            "closeBurrowDetection=${Burrows.closeBurrowDetection} activeArrows=${allGuesses.size} " +
            "arrowFailTitle=${Burrows.showTitleWhenFailure} spadeGuess=${Burrows.spadeGuess} hasSpade=${DianaState.hasSpade}"
    }

    private fun ageOf(now: Long, time: Long) = if (time == 0L) null else (now - time).nanoseconds

    private fun describeFailure(
        attempt: Int, source: String, aim: Aim, startedAt: Long, trace: ArrowGuessSearchTrace
    ): String = buildString {
        val now = System.nanoTime()
        appendLine("Attempt $attempt source=$source elapsed=${(now - startedAt).nanoseconds} aim=$aim " +
            "recheckedInvalidCache=${attempt != 0} timePacketAge=${ageOf(now, ServerStats.lastPacket)}")
        append(trace.describe(invalidCache.size, ::describeBlock))
    }

    /** Adds the particle to the arrows it can be part of, an arrow starts exactly 2 blocks above a block the player hit. */
    internal fun findArrow(particle: SboVec): RaycastUtils.Ray? = findArrow(particle, CLOSE_RANGE)?.aim?.ray

    private fun findArrow(particle: SboVec, range: OpenEndRange<Double>): DrawnArrow? {
        arrowParticles.keys.removeIf { it !in recentArrowOriginCandidates }
        for (block in recentArrowOriginCandidates) {
            val start = block.add(0.5, 2.0, 0.5)
            val distance = particle.distanceTo(start)
            val length = SHAFT_STEP * (SHAFT_LENGTH - 1)
            if (distance > length + PARTICLE_TOLERANCE) continue

            val particles = arrowParticles.getOrPut(block) { ArrowParticles() }
            if (Debug.chunkAndArrowDiagnostics) particles.diagnostics?.record(particle, range)
            if (!particles.samples.add(particle)) continue
            if (abs(distance - length) <= PARTICLE_TOLERANCE) particles.tips.add(ArrowTip((particle - start).normalize()))
            if (particles.samples.size < SHAFT_LENGTH) continue
            val tip = particles.tips.firstOrNull { it.matches(start, particle, particles.samples) } ?: continue
            val ray = RaycastUtils.Ray(start.down(1.5), tip.direction)
            arrowParticles.remove(block)
            if (block in pendingRetries || block !in recentlyRetriedOrigins && recentFoundArrows.add(ray)) {
                return DrawnArrow(block, Aim(ray, range), particles, System.nanoTime())
            }
        }
        return null
    }

    // Samples only accumulate until the draw is consumed. A missing shaft point can only be
    // supplied by the newest sample. Resume from there, preserving the tip insertion order.
    private class ArrowTip(val direction: SboVec) {
        private var shaft = 0
        private var missing: SboVec? = null
        private var headCount = -1

        fun matches(start: SboVec, newest: SboVec?, samples: Set<SboVec>): Boolean {
            missing?.let {
                if (newest == null || newest.distanceSq(it) > shaftToleranceSq) return false
                missing = null
                shaft++
            }
            while (shaft < SHAFT_LENGTH) {
                val point = start + direction * (SHAFT_STEP * shaft)
                if (samples.none { it.distanceSq(point) <= shaftToleranceSq }) {
                    missing = point
                    return false
                }
                shaft++
            }
            // Without a head, another arrow pointing at this block could match.
            val neck = start + direction * (SHAFT_STEP * (SHAFT_LENGTH - 2))
            if (headCount < 0) {
                headCount = samples.count { abs(it.distanceTo(neck) - HEAD_OFFSET) <= PARTICLE_TOLERANCE }
            } else if (newest != null && abs(newest.distanceTo(neck) - HEAD_OFFSET) <= PARTICLE_TOLERANCE) {
                headCount++
            }
            return headCount >= 2
        }
    }

    /** Fits the direction to the observed shaft with the origin held fixed. A noisy tip gets less weight. */
    internal fun refitArrow(ray: RaycastUtils.Ray, particles: Set<SboVec>): RaycastUtils.Ray? {
        val start = ray.origin.up(1.5)
        var fit = SboVec.ZERO
        for (i in 1 until SHAFT_LENGTH) {
            val point = start + ray.direction * (SHAFT_STEP * i)
            val observed = particles.minByOrNull { it.distanceSq(point) } ?: return null
            if (observed.distanceSq(point) > shaftToleranceSq) return null
            fit += (observed - start) * i.toDouble()
        }
        val direction = fit.normalize()
        if (direction.distanceSq(ray.direction) < 1e-14 || !ArrowTip(direction).matches(start, null, particles)) return null
        return RaycastUtils.Ray(ray.origin, direction)
    }

    // Cached misses change retry order even when diagnostics are disabled.
    private enum class SearchResult { SOLVED, MISS, CACHED_MISS }

    private fun solveArrow(aim: Aim, particlesWereLate: Boolean, trace: ArrowGuessSearchTrace?, recheckInvalidCache: Boolean = false): SearchResult {
        val (ray, range) = aim
        val bounds = HUB_BOUNDS
        if (!bounds.isInside(ray.origin)) {
            trace?.stopReason = "ray origin outside Hub bounds"
            return SearchResult.MISS
        }

        val endPoint = RaycastUtils.intersectAABBWithRay(bounds, ray)?.second
        if (endPoint == null) {
            trace?.stopReason = "ray never intersects Hub bounds"
            return SearchResult.MISS
        }
        trace?.exit = endPoint
        val diff = endPoint.minus(ray.origin).toDoubleArray()
        val axisIndex = diff.withIndex()
            .filter { (_, value) -> abs(value) > 0.9 }
            .minByOrNull { (_, value) -> abs(value) }
            ?.index
        if (axisIndex == null) {
            trace?.stopReason = "ray exits before reaching a block center on any axis"
            return SearchResult.MISS
        }
        trace?.axis = axisIndex

        // Each whole step reaches the next block center along this axis before the ray exits the bounds.
        val iterations = abs(diff[axisIndex]).toInt()
        trace?.steps = iterations
        var cachedMiss = false
        val candidates = mutableMapOf<SboVec, Double>()
        forEachRayStep(ray, axisIndex, iterations) { candidatePoint ->
            if (candidatePoint == null) return@forEachRayStep
            val candidateBlock = candidatePoint.roundLocationToBlock()
            val blockCenter = candidateBlock.center()
            val centerDistance = blockCenter.distanceTo(ray.origin)
            if (centerDistance !in range) return@forEachRayStep
            val distanceToRay = RaycastUtils.findDistanceToRay(ray, blockCenter)
            val distanceFromOrigin = candidatePoint.distance(ray.origin)
            if (distanceToRay > distanceFromOrigin * MAX_LINE_ERROR) return@forEachRayStep
            val validity = blockValidity(candidateBlock, cacheInvalid = true, recheckInvalidCache = recheckInvalidCache)
            if (!validity.valid) {
                if (validity == BlockValidity.CACHED_INVALID) cachedMiss = true
                trace?.invalid(candidateBlock, centerDistance, distanceToRay / distanceFromOrigin,
                    validity.name, validity == BlockValidity.CACHED_INVALID)
                return@forEachRayStep
            }
            candidates[candidateBlock] = distanceToRay * 500000 / distanceFromOrigin
        }

        val bestScore = candidates.values.minOrNull()
        if (bestScore == null) {
            if (trace != null) recordRejectedGeometry(aim, axisIndex, iterations, trace, recheckInvalidCache)
            return if (cachedMiss) SearchResult.CACHED_MISS else SearchResult.MISS
        }
        val best = candidates.filterValues { abs(it - bestScore) <= 1e-6 }.keys.toList()
        // Blocks that aren't loaded yet have to be spots burrows can be on, unless none of them is
        val likely = best.filter { it.isInLoadedChunk() || SpadeGuessOptimizer.isSpot(it) }.ifEmpty { best }
        // The block burrows spawn on most often is the best guess, not the nearest one
        addGuess(ray.origin, likely.sortedByDescending { SpadeGuessOptimizer.frequencyAt(it) }, particlesWereLate)
        return SearchResult.SOLVED
    }

    private inline fun forEachRayStep(ray: RaycastUtils.Ray, axis: Int, steps: Int, visit: (SboVec?) -> Unit) {
        val start = ray.origin.toDoubleArray()[axis]
        val step = sign(ray.direction.toDoubleArray()[axis])
        for (i in 1..steps) visit(RaycastUtils.findPointOnRay(ray, axis, start + i * step))
    }

    /** Replays the geometry on a miss and checks what the older, looser solver could have picked without changing the cache. */
    private fun recordRejectedGeometry(
        aim: Aim, axis: Int, steps: Int, trace: ArrowGuessSearchTrace, recheckInvalidCache: Boolean
    ) {
        val (ray, range) = aim
        forEachRayStep(ray, axis, steps) { point ->
            if (point == null) {
                trace.missingPoints++
                return@forEachRayStep
            }
            val block = point.roundLocationToBlock()
            val center = block.center()
            val distance = center.distanceTo(ray.origin)
            val distanceToRay = RaycastUtils.findDistanceToRay(ray, center)
            val stepDistance = point.distance(ray.origin)
            val aligned = distanceToRay <= stepDistance * MAX_LINE_ERROR
            if (distance !in range) {
                trace.outsideRange(block, distance, distanceToRay / stepDistance, aligned)
            } else if (!aligned) {
                val validity = blockValidity(block, cacheInvalid = false, recheckInvalidCache = recheckInvalidCache)
                trace.offLine(block, distance, distanceToRay / stepDistance, validity.valid)
            }
        }
    }

    private fun addGuess(origin: SboVec, candidates: List<SboVec>, particlesWereLate: Boolean) {
        val chain = ChainTracker.onArrowGuess(origin, candidates)
        val entry = GuessEntry(candidates.toMutableList(), chain)

        if (allGuesses.any { (chain == null || it.chainId == chain) && it.isEquivalentTo(entry) }) return

        allGuesses.add(entry)
        particlesLate = particlesWereLate

        WaypointManager.addArrowGuess(entry.getCurrent(), chain, entry.observationDeadline)

        // Dig tracking also uses these waypoints when their display is disabled.
        entry.getRemaining().forEach { WaypointManager.addArrowSubGuess(it, chain, entry.observationDeadline) }

        if (Burrows.showTitleWhenFailure && isTie(entry, origin)) {
            tie = entry to origin
            BurrowDetector.requestSpade("tie")
        }
    }

    private fun updateGuesses() {
        val advance = Burrows.arrowGuess
        // Missing particles only rule out guesses when the burrow detector is tracking them.
        val checkParticles = advance && Burrows.closeBurrowDetection && !particlesLate
        val burrowLocations by lazy {
            BurrowDetector.burrows.values.asSequence().map { it.waypoint?.pos ?: SboVec.ZERO }.toHashSet()
        }
        val shownRangeSq = BurrowParticleClock.SHOWN_RANGE * BurrowParticleClock.SHOWN_RANGE
        val toRemove = mutableSetOf<GuessEntry>()

        // Entries can overlap. Reuse block checks across them for this tick.
        val validity = if (allGuesses.size > 1) HashMap<SboVec, Boolean>() else null
        fun isValid(pos: SboVec): Boolean = validity?.getOrPut(pos) { isBlockValid(pos) } ?: isBlockValid(pos)

        for (guess in allGuesses) {
            val shownFrom = if (checkParticles) BurrowParticleClock.shownFrom(guess.time) else null
            fun isViable(pos: SboVec): Boolean = isValid(pos) &&
                (shownFrom == null || pos.distanceSq(shownFrom) > shownRangeSq || pos in burrowLocations)

            // Prune before moving so only the first viable alternative can become the main waypoint.
            guess.pruneSubGuesses(::isViable)
            if (advance && !isViable(guess.getCurrent()) && !guess.moveToNext()) {
                toRemove.add(guess)
            }
        }

        allGuesses.removeAll(toRemove)
    }

    private fun getArrowRange(offsetX: Float, offsetY: Float, offsetZ: Float): OpenEndRange<Double>? {
        if (offsetX == 0f && offsetY == 128f && offsetZ == 0f) return CLOSE_RANGE
        if (offsetX == 255f && offsetY == 255f && offsetZ == 0f) return MEDIUM_RANGE
        if (offsetX == 255f && offsetY == 0f && offsetZ == 0f) return FAR_RANGE
        return null
    }

    private enum class BlockValidity(val valid: Boolean) {
        OUTSIDE_HUB_BOUNDS(false), OUTSIDE_HUB_ISLAND(false), CACHED_INVALID(false),
        NOT_GROUND(false), COVERED(false), ABOVE_BUILD_HEIGHT(false), UNVERIFIED(true), VALID_GROUND(true)
    }

    internal fun isBlockValid(pos: SboVec): Boolean = blockValidity(pos, cacheInvalid = true).valid

    /** [isBlockValid] without adding to the invalid block cache, the spade guess checks many blocks per particle. */
    internal fun isBlockValidNoCache(pos: SboVec): Boolean = blockValidity(pos, cacheInvalid = false).valid

    private fun blockValidity(pos: SboVec, cacheInvalid: Boolean, recheckInvalidCache: Boolean = false): BlockValidity {
        if (!HUB_BOUNDS.isInside(pos)) return BlockValidity.OUTSIDE_HUB_BOUNDS
        val blockPos = pos.toBlockPos()
        val chunkX = blockPos.x shr 4
        val chunkZ = blockPos.z shr 4
        // With "Render Hub Island Only", guesses outside the island would never load and would float in the air.
        if (!HubIsland.contains(chunkX, chunkZ)) return BlockValidity.OUTSIDE_HUB_ISLAND
        val cached = pos in invalidCache
        if (cached && !recheckInvalidCache) return BlockValidity.CACHED_INVALID

        val level = mc.level
        val chunk = level?.takeIf { it.isInValidBounds(blockPos) }?.chunkSource?.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false)
        val validity = if (level != null && chunk != null) groundValidity(pos, blockPos, chunk, level) else BlockValidity.UNVERIFIED
        if (validity.valid) {
            if (cached && cacheInvalid) invalidCache.remove(pos)
            return validity
        }
        if (cached || !cacheInvalid) return validity

        // If the server stopped sending packets, a locally broken grass block can outlive our recent attack record.
        val lastPacket = ServerStats.lastPacket
        if (lastPacket != 0L && System.nanoTime() - lastPacket < TimeUnit.SECONDS.toNanos(4L) && invalidCache.size < MAX_INVALID_CACHE_SIZE) {
            invalidCache.add(pos)

            if (invalidCache.size >= MAX_INVALID_CACHE_SIZE && !invalidCacheCapWarningSent) {
                invalidCacheCapWarningSent = true

                Chat.chat("§6[SBO] §eThe Arrow Guess invalid-block cache has reached its limit of $MAX_INVALID_CACHE_SIZE entries. This is harmless, but please report it to the developers so we can investigate whether some code is calling isBlockValid excessively or for too many unique blocks.")
            }
        }

        return validity
    }

    private fun groundValidity(pos: SboVec, blockPos: BlockPos, chunk: LevelChunk, level: ClientLevel): BlockValidity {
        val block = chunk.getBlockState(blockPos).block
        val isGround = block == Blocks.GRASS_BLOCK || block == Blocks.AIR && pos in recentAttackedBlocks
        if (!isGround) return BlockValidity.NOT_GROUND

        val above = blockPos.above()
        if (!level.isInValidBounds(above)) return BlockValidity.ABOVE_BUILD_HEIGHT
        return if (chunk.getBlockState(above).block == Blocks.AIR) BlockValidity.VALID_GROUND else BlockValidity.COVERED
    }

    private fun describeBlock(pos: SboVec): String {
        val level = mc.level
        val block = pos.toBlockPos()
        val above = block.above()
        val chunkX = block.x shr 4
        val chunkZ = block.z shr 4
        val chunk = level?.takeIf { it.isInValidBounds(block) }?.chunkSource?.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false)
        val chunkSource = when (chunk) {
            null -> "unavailable"
            is FakeChunk -> "Hub snapshot"
            else -> "loaded"
        }
        val ground = chunk?.getBlockState(block)
        val aboveState = chunk?.takeIf { level.isInValidBounds(above) }?.getBlockState(above)
        return "chunk=($chunkX,$chunkZ) chunkSource=$chunkSource onHubIsland=${HubIsland.contains(chunkX, chunkZ)} " +
            "ground=$ground above=$aboveState recentAttack=${pos in recentAttackedBlocks} cachedInvalid=${pos in invalidCache} " +
            "burrowSpot=${SpadeGuessOptimizer.isSpot(pos)} knownBurrow=${BurrowDetector.hasKnownBurrowAt(pos)}"
    }

    /** True if [pos] is inside [HUB_BOUNDS]. */
    fun isInHubBounds(pos: SboVec): Boolean = HUB_BOUNDS.isInside(pos)

    private fun AABB.isInside(vec: SboVec): Boolean {
        return vec.x > this.minX && vec.x <= this.maxX &&
                vec.y > this.minY && vec.y <= this.maxY &&
                vec.z > this.minZ && vec.z <= this.maxZ
    }

    private fun ClientboundLevelParticlesPacket.isRelevant() : Boolean {
        if (this.particle.type != ParticleTypes.DUST) return false
        if (this.count != 0) return false
        if (this.maxSpeed != 1.0f) return false
        val parameters = this.particle
        return parameters is DustParticleOptions
    }
}
