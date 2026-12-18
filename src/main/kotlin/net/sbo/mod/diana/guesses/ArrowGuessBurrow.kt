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
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.burrows.BurrowDetector
import net.sbo.mod.diana.burrows.BurrowParticleClock
import net.sbo.mod.diana.burrows.ChainTracker
import net.sbo.mod.settings.categories.Burrows
import net.sbo.mod.utils.collection.TimeLimitedSet
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.diana.BurrowDugEvent
import net.sbo.mod.utils.events.impl.game.TickEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import net.sbo.mod.utils.events.impl.packets.ParticleReceiveEvent
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.game.ServerStats
import net.sbo.mod.utils.hubcache.HubIsland
import net.sbo.mod.utils.math.RaycastUtils
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.waypoint.Waypoint
import net.sbo.mod.utils.waypoint.WaypointManager
import net.sbo.mod.utils.chat.Chat
import java.util.*
import java.util.function.BooleanSupplier
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.sign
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
    /**
     * The last arrow with no block to point at. It is drawn again and then solved again, see [onReceiveParticle]. The
     * next dig starts over, so a failed arrow of the next burrow shows the Use Spade title again.
     */
    private var failedArrow: RaycastUtils.Ray? = null
    /** The guess the Use Spade title shows for and where its arrow starts, see [isTie]. */
    private var tie: Pair<GuessEntry, SboVec>? = null
    // An arrow comes at most 0.11 s after its dig (563 arrows), 0.5 to 1.4 s when particles queue up (/particlequality 5).
    //  Later than 3 s it's not from that dig, like when the dig message is hidden.
    private val LATE_ARROW_NANOS = 300_000_000L..3_000_000_000L
    private var lastDig = 0L
    /** The last arrow came late after its dig, so the burrow particles come late too and can't drop a guess. */
    private var particlesLate = false
    /** The arrow particles around each recently clicked block an arrow can start at. */
    private val arrowParticles = HashMap<SboVec, MutableSet<SboVec>>()
    val recentClickedBlocks = TimeLimitedSet<SboVec>(4.seconds)
    val allGuesses = mutableListOf<GuessEntry>()
    private val toRemove = mutableMapOf<Waypoint, BooleanSupplier>()
    private const val MAX_INVALID_CACHE_SIZE = 1_000_000

    private val invalidCache = mutableSetOf<SboVec>()

    private var invalidCacheCapWarningSent = false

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

    fun queueRemoval(waypoint: Waypoint, condition: BooleanSupplier) {
        toRemove[waypoint] = condition
    }

    fun flushRemovals() {
        val iterator = toRemove.entries.iterator()
        while (iterator.hasNext()) {
            val (waypoint, condition) = iterator.next()
            if (condition.asBoolean) {
                WaypointManager.removeWaypoint(waypoint)
                iterator.remove()
            }
        }
    }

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
        val arrow = findArrow(SboVec(packet.x, packet.y, packet.z)) ?: return
        if (findClosestValidBlockToRayNew(arrow, range) == null) recentFoundArrows.remove(arrow)
    }

    @SboEvent
    fun onTick(event: TickEvent) {
        if (allGuesses.isNotEmpty() && World.isInHub()) updateGuesses()
        tie?.let { (guess, origin) -> if (guess !in allGuesses || !isTie(guess, origin)) endTie() }
    }

    @SboEvent
    fun onBurrowDug(event: BurrowDugEvent) {
        failedArrow = null
        if (!Burrows.arrowGuess) return
        endTie()
        lastDig = System.nanoTime()
    }

    /**
     * After a lobby swap the spade no longer points at the burrow the arrow points at.
     * The new server has its own lag. So a late arrow from the old one no longer stops the drops.
     */
    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) {
        endTie()
        lastDig = 0L
        particlesLate = false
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
     * Whether the blocks the arrow can point at are too far apart to tell by the burrow's particles. The ones in range of
     * them at the dug burrow are told right there.
     * @param origin Where the arrow starts.
     */
    private fun isTie(guess: GuessEntry, origin: SboVec): Boolean {
        val far = guess.getVisibleChain().filter { it.distanceTo(origin) > BurrowParticleClock.SHOWN_RANGE }
        return far.any { it.distanceTo(far[0]) > BurrowParticleClock.SHOWN_RANGE }
    }

    private fun endTie() {
        if (tie == null) return
        tie = null
        BurrowDetector.cancelSpade("tie")
    }

    /** Adds the particle to the arrows it can be part of, an arrow starts exactly 2 blocks above a block the player hit. */
    private fun findArrow(particle: SboVec): RaycastUtils.Ray? {
        arrowParticles.keys.removeIf { it !in recentClickedBlocks }
        for (block in recentClickedBlocks) {
            val start = block.add(0.5, 2.0, 0.5)
            if (particle.distanceTo(start) > SHAFT_STEP * (SHAFT_LENGTH - 1) + PARTICLE_TOLERANCE) continue

            val particles = arrowParticles.getOrPut(block) { mutableSetOf() }
            if (!particles.add(particle)) continue

            val arrow = detectArrow(start, particles) ?: continue
            particles.clear()
            if (recentFoundArrows.add(arrow)) return arrow
        }
        return null
    }

    private fun detectArrow(start: SboVec, particles: Set<SboVec>): RaycastUtils.Ray? {
        if (particles.size < SHAFT_LENGTH) return null

        for (tip in particles) {
            if (abs(tip.distanceTo(start) - SHAFT_STEP * (SHAFT_LENGTH - 1)) > PARTICLE_TOLERANCE) continue

            val direction = tip.minus(start).normalize()
            val hasShaft = (0 until SHAFT_LENGTH).all { i ->
                val point = start + direction * (SHAFT_STEP * i)
                particles.any { it.distanceTo(point) <= PARTICLE_TOLERANCE }
            }
            if (!hasShaft) continue

            // Without its head, the shaft of another arrow that points at this block would count as one starting here
            val neck = start + direction * (SHAFT_STEP * (SHAFT_LENGTH - 2))
            val headParticles = particles.count { abs(it.distanceTo(neck) - HEAD_OFFSET) <= PARTICLE_TOLERANCE }
            if (headParticles >= 2) return RaycastUtils.Ray(start.down(1.5), direction)
        }
        return null
    }

    private fun findClosestValidBlockToRayNew(ray: RaycastUtils.Ray, range: IntRange): SboVec? {
        val bounds = HUB_BOUNDS
        if (!bounds.isInside(ray.origin)) return null

        val endPoint = RaycastUtils.intersectAABBWithRay(bounds, ray)?.second ?: return null
        val diff = endPoint.minus(ray.origin).toDoubleArray()
        val axisIndex = diff.withIndex()
            .filter { (_, value) -> abs(value) > 0.9 }
            .minByOrNull { (_, value) -> abs(value) }
            ?.index
            ?: return null

        val candidates = mutableMapOf<SboVec, Pair<Double, Double>>()

        val endPointArray = endPoint.toDoubleArray()
        val originArray = ray.origin.toDoubleArray()
        val directionArray = ray.direction.toDoubleArray()

        val iterations = abs(endPointArray[axisIndex] - originArray[axisIndex]).toInt()
        for (i in 1..iterations) {
            val axisValue = originArray[axisIndex] + i * sign(directionArray[axisIndex])
            val candidatePoint = RaycastUtils.findPointOnRay(ray, axisIndex, axisValue) ?: continue
            val candidateBlock = candidatePoint.roundLocationToBlock()
            if (!isBlockValid(candidateBlock)) continue
            val blockCenter = candidateBlock.add(0.5, 0.5, 0.5)
            val distanceToRay = RaycastUtils.findDistanceToRay(ray, blockCenter)

            val distanceFromOrigin = candidatePoint.distance(ray.origin)
            if (distanceToRay > distanceFromOrigin * MAX_LINE_ERROR) continue

            val scaledDistance = distanceToRay * 500000 / distanceFromOrigin

            candidates[candidateBlock] = scaledDistance to distanceFromOrigin
        }

        val bestScore = candidates.values.minOfOrNull { it.first } ?: 0.0
        val possibilities = candidates.filterValues { abs(it.first - bestScore) <= 1e-6 }
        val inRange = possibilities.filterValues { it.second.toInt() in range }.map { it.key }
        // Blocks that aren't loaded yet have to be spots burrows can be on, unless none of them is
        val withinRange = inRange.filter { it.isInLoadedChunk() || SpadeGuessOptimizer.isSpot(it) }.ifEmpty { inRange }

        val first = withinRange.firstOrNull()
        val hasOne = first != null

        if (hasOne) {
            val entry = GuessEntry(withinRange.toMutableList())

            if (allGuesses.any { it.isEquivalentTo(entry) }) {
                return first
            }

            allGuesses.add(entry)
            particlesLate = entry.time - lastDig in LATE_ARROW_NANOS
            ChainTracker.onArrowGuess(ray.origin, withinRange)

            WaypointManager.addArrowGuess(entry.getCurrent())

            // Dig tracking also uses these waypoints when their display is disabled.
            entry.getRemaining().forEach(WaypointManager::addArrowSubGuess)

            if (Burrows.showTitleWhenFailure && isTie(entry, ray.origin)) {
                tie = entry to ray.origin
                BurrowDetector.requestSpade("tie")
            }
        }

        if (Burrows.showTitleWhenFailure) {
            if (!hasOne && failedArrow == null) BurrowDetector.requestSpade("failure")
            if (hasOne && failedArrow == ray) BurrowDetector.cancelSpade("failure")
        }
        failedArrow = if (hasOne) null else ray
        // The block it points at was turned down before
        if (!hasOne) clearInvalidCache()

        return first
    }

    private fun updateGuesses() {
        val advance = Burrows.arrowGuess
        val burrowLocations by lazy { BurrowDetector.burrows.values.asSequence().map { it.waypoint?.pos ?: SboVec.ZERO }.toHashSet() }
        val shownRangeSq = BurrowParticleClock.SHOWN_RANGE * BurrowParticleClock.SHOWN_RANGE
        val toRemove = mutableSetOf<GuessEntry>()

        // Entries can overlap. Reuse block checks across them for this tick.
        val validity = if (allGuesses.size > 1) HashMap<SboVec, Boolean>() else null
        fun isValid(pos: SboVec): Boolean = validity?.getOrPut(pos) { isBlockValid(pos) } ?: isBlockValid(pos)

        for (guess in allGuesses) {
            guess.pruneSubGuesses(::isValid)
            if (!advance) continue

            val current = guess.getCurrent()
            if (!isValid(current)) {
                if (!guess.moveToNext()) {
                    toRemove.add(guess)
                }
                continue
            }
            // Where the spade's burrow particles have shown around since the arrow, see BurrowParticleClock
            val shownFrom = if (particlesLate) null else BurrowParticleClock.shownFrom(guess.time)
            if (shownFrom != null) {
                val isKnownBurrow = current in burrowLocations
                if (!isKnownBurrow && current.distanceSq(shownFrom) <= shownRangeSq && !guess.moveToNext()) {
                    toRemove.add(guess)
                }
            }
        }

        allGuesses.removeAll(toRemove)
    }

    private fun getArrowRange(offsetX: Float, offsetY: Float, offsetZ: Float): IntRange? {
        if (offsetX == 0f && offsetY == 128f && offsetZ == 0f) return 0..117 //Yellow Close
        if (offsetX == 255f && offsetY == 255f && offsetZ == 0f) return 112..282 //Red Medium
        if (offsetX == 255f && offsetY == 0f && offsetZ == 0f) return 281..600 //Black Far
        return null
    }

    internal fun isBlockValid(pos: SboVec): Boolean = isBlockValid(pos, cacheInvalid = true)

    /** [isBlockValid] without adding to the invalid block cache, the spade guess checks many blocks per particle. */
    internal fun isBlockValidNoCache(pos: SboVec): Boolean = isBlockValid(pos, cacheInvalid = false)

    private fun isBlockValid(pos: SboVec, cacheInvalid: Boolean): Boolean {
        if (!HUB_BOUNDS.isInside(pos)) return false
        val blockPos = pos.toBlockPos()
        val chunkX = blockPos.x shr 4
        val chunkZ = blockPos.z shr 4
        // With "Render Hub Island Only", guesses outside the island would never load and would float in the air.
        if (!HubIsland.contains(chunkX, chunkZ) || pos in invalidCache) return false

        val level = mc.level ?: return true
        if (!level.isInValidBounds(blockPos)) return true
        val chunk = level.chunkSource.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false) ?: return true
        val valid = isGroundBlock(pos, blockPos, chunk, level)
        if (!cacheInvalid) return valid

        // Second condition is for an edge case where you would mine an arrow guess block and your network goes off - recentClickedBlocks would stop having the block after 4 seconds, and since network went off the server will not be able to put grass block back in again. So we check that server connection is healthy before proceeding to cache it as invalid.
        if (!valid && System.nanoTime() - ServerStats.lastPacket < TimeUnit.SECONDS.toNanos(4L) && invalidCache.size < MAX_INVALID_CACHE_SIZE) {
            invalidCache.add(pos)

            if (invalidCache.size >= MAX_INVALID_CACHE_SIZE && !invalidCacheCapWarningSent) {
                invalidCacheCapWarningSent = true

                Chat.chat("§6[SBO] §eThe Arrow Guess invalid-block cache has reached its limit of $MAX_INVALID_CACHE_SIZE entries. This is harmless, but please report it to the developers so we can investigate whether some code is calling isBlockValid excessively or for too many unique blocks.")
            }
        }

        return valid
    }

    private fun isGroundBlock(pos: SboVec, blockPos: BlockPos, chunk: LevelChunk, level: ClientLevel): Boolean {
        val block = chunk.getBlockState(blockPos).block
        val isGround = block == Blocks.GRASS_BLOCK || block == Blocks.AIR && pos in recentClickedBlocks
        if (!isGround) return false

        val above = blockPos.above()
        return level.isInValidBounds(above) && chunk.getBlockState(above).block == Blocks.AIR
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
