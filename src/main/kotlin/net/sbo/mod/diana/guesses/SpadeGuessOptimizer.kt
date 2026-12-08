package net.sbo.mod.diana.guesses

import net.minecraft.world.level.ChunkPos
import net.sbo.mod.SBOKotlin
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.diana.burrows.BurrowDetector
import net.sbo.mod.diana.burrows.BurrowParticleClock
import net.sbo.mod.settings.categories.Burrows
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.math.SboVec.Companion.toSboVec
import net.sbo.mod.utils.waypoint.Waypoint
import net.sbo.mod.utils.waypoint.WaypointManager
import java.io.DataInputStream
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sqrt
import net.sbo.mod.diana.DianaState
import net.sbo.mod.utils.events.annotations.SboModule

/**
 * The Spade Guess Optimizer: places to stand and use the spade to find a new chain.
 *
 * Look For Max Chains: after starting the game and /sboclearburrows it shows the best place across the Hub, one after
 * another, until [STARTUP_CHAINS] burrows are known, or until [STARTUP_REPEATS] spade uses in a row point at burrows already
 * known (no new chain is left near enough). Those come before any burrow.
 *
 * After that, every time a chain is finished the spade is used where it was finished first. Only when that finds no new
 * chain (its guess points at a burrow known before it, or no guess comes within [NO_GUESS_NANOS]) it shows the best
 * place within [detourFor] blocks of where the chain was finished, however many chains are going. A spade use that finds
 * a new chain removes it till the next chain is finished. It comes before any burrow, but the warp key doesn't warp to it.
 *
 * Before any dig and after a chain is finished the spade points at the nearest burrow, so from a place it only finds a
 * new chain closer than every known burrow and guess (its reach). After any other dig it points at the next burrow of
 * that chain however far it is, so nothing is shown until the chain is finished or you swap lobbies.
 *
 * Every block a burrow can be on in the Hub is shipped in [SPOTS_RESOURCE]. A block counts as searched when:
 * - its burrow particles would have shown while you held the spade: within [BurrowParticleClock.SHOWN_RANGE] of
 *   [BurrowParticleClock.shownFrom]. Only with Close Burrow Detection, without it a burrow there is never found
 * - a spade guess pointed farther away than the block, seen from where the spade was used while it points at the
 *   nearest burrow
 *
 * Near a finished chain a place is as good as the amount of unsearched blocks within its reach. Across the Hub it is as
 * good as the chance of a new chain (see [chanceOf]) for how far you have to go. A place can be on a searched block, what
 * counts is what a spade use there still finds. It stays until under [MIN_COVERED_SHARE] of the unsearched blocks is
 * within its reach, then the next one is picked.
 *
 * The shown place only moves after a spade use or when a burrow is found within [HOLD_SEARCH_RADIUS] blocks of it, holding
 * the spade while walking up to it doesn't move it. It goes away when the spade is used, the next one shows right away,
 * see [predictThrow]. A use that gets nothing back from the server failed (like without mana) and does not count, the
 * place comes back. Searched blocks are cleared when a chain finishes (a new chain starts anywhere) and on
 * /sboclearburrows. A lobby swap keeps them, the burrows stay the same.
 */
@SboModule
object SpadeGuessOptimizer {
    /** Every block a burrow can be on in the Hub, see [loadSpots] for the format. */
    private const val SPOTS_RESOURCE = "/assets/sbo/diana/hub_spots.bin.gz"
    /** The waypoint type of the shown place, colored by [Burrows.SpadeGuessOptimizerColor]. */
    private const val WAYPOINT_TYPE = "spadeSpot"
    /** How far around where you held the spade every burrow showed, and the least reach a place needs. */
    private const val HOLD_SEARCH_RADIUS = BurrowParticleClock.SHOWN_RANGE
    /** Holding the spade only searches again after moving this far. */
    private const val HOLD_MOVE_DISTANCE = 2.0
    /** A burrow just as far as the guessed one could have been the one pointed at, so this much less is searched. */
    private const val THROW_DISTANCE_MARGIN = 3.0
    /** The spade guess is final when it did not move for this long (the particles come every 0.1 seconds), till then it moving undoes it. */
    private val THROW_SETTLE_NANOS = TimeUnit.SECONDS.toNanos(1)
    /** Waypoints this close are the same burrow, like a guess and the burrow found at it. */
    private const val SAME_BURROW_DISTANCE = 3.0
    /** With no known burrow, how far around a place its unsearched blocks count. */
    private const val QUALITY_RADIUS = 85.0
    /** The most chains, Look For Max Chains shows places until that many burrows are known. */
    private const val STARTUP_CHAINS = 7
    /** What stopping for a spade use costs in blocks of flying, Look For Max Chains adds it to a place's distance. */
    private const val SPADE_USE_DISTANCE = 100.0
    /** How much farther from a finished chain places may be for every chain under [STARTUP_CHAINS] you have going. */
    private const val DETOUR_PER_MISSING_CHAIN = 5.0
    /** How close you have to be to the place, ignoring height, for the Use Spade title. */
    private const val USE_SPADE_DISTANCE = 5.0
    /** Spade uses in a row pointing at a known burrow that end the startup. */
    private const val STARTUP_REPEATS = 4
    /** A spade guess this close to a burrow known before the spade use points at it, arrow guesses are up to ~10 off. */
    private const val KNOWN_BURROW_DISTANCE = 10.0
    /** The same for the old spade guess, it is less precise and merged with burrows this close. */
    private const val OLD_GUESS_KNOWN_BURROW_DISTANCE = 30.0
    /** A spade use with no spade guess this long after it found nothing, the first guess comes within ~350 ms almost always. */
    private val NO_GUESS_NANOS = TimeUnit.MILLISECONDS.toNanos(500)
    /** The same for the old spade guess, it needs 4 particles (~420 ms) for its first guess. */
    private val OLD_GUESS_NO_GUESS_NANOS = TimeUnit.MILLISECONDS.toNanos(800)
    /** A place is only worth going to with this share of all unsearched blocks within its reach. */
    private const val MIN_COVERED_SHARE = 0.03
    /** The most places near a finished chain that are tried, evenly out of all of them. */
    private const val MAX_TRIED_SPOTS = 400
    /** The waypoint types that are a burrow, found or guessed. */
    private val BURROW_TYPES = listOf("burrow", "arrow", "guess")

    /** Every spot's block, one array per axis: a spot is its index in them. */
    private var spotX = IntArray(0)
    private var spotY = IntArray(0)
    private var spotZ = IntArray(0)
    /** Whether each spot was searched since the last chain finished. */
    private var searched = BooleanArray(0)
    /** The spots in each chunk by [ChunkPos.pack]. */
    private val spotsByChunk = HashMap<Long, IntArray>()
    /** Whether [loadSpots] ran, the spots load the first time you're in the Hub with a spade. */
    private var spotsLoaded = false
    /** Goes up every time a spot gets searched or the searched spots are cleared. */
    private var searchVersion = 0
    /** The unsearched spots per chunk, their middle and their total, counted by [countUnsearched] at [unsearchedVersion]. */
    private var unsearchedByChunk = HashMap<Long, Int>()
    private var middleByChunk = HashMap<Long, SboVec>()
    private var unsearchedTotal = 0
    /** The [searchVersion] the unsearched spots were last counted at. */
    private var unsearchedVersion = -1

    /** Where holding the spade last searched from, see [HOLD_MOVE_DISTANCE]. */
    private var lastHoldSearch: SboVec? = null

    /** The eye position of the last spade use, searched from till its guess settles. */
    private var throwFrom: SboVec? = null
    /** The burrow the last spade use's guess points at. */
    private var throwGuess: SboVec? = null
    /** When the last spade guess moved, it settles after [THROW_SETTLE_NANOS]. */
    private var throwGuessTime = 0L
    /** The spots the spade use that did not settle yet searched, unsearched again when its guess moves. */
    private val throwSearched = mutableListOf<Int>()
    /** [chainEnd] and [waitingForSpade] before the spade use that did not settle yet, null without one. */
    private var beforeThrow: Pair<SboVec?, Boolean>? = null
    /** Whether the last spade use had no guess yet and is taken to point at the nearest known burrow, see [predictThrow]. */
    private var predicted = false
    /** Whether the spade points at the nearest burrow, which is before any dig and after a finished chain or a lobby swap. */
    private var pointsAtNearest = true
    /** Whether Look For Max Chains is still looking: [STARTUP_CHAINS] burrows were not known yet since starting the game or /sboclearburrows. */
    private var startup = true
    /** Spade uses in a row at startup that pointed at a burrow already known. */
    private var startupRepeats = 0
    /** The known burrows on the last update. */
    private var lastKnownBurrows = emptyList<SboVec>()
    /** The known burrows when the current spade use started, a guess near none of them found a new chain. */
    private var knownBeforeThrow = emptyList<SboVec>()

    /** The picked spots, each removed once it is searched or a burrow is found within [HOLD_SEARCH_RADIUS] blocks of it. */
    private val picked = mutableListOf<Int>()
    /** The picked spot nearest to you, the one shown. */
    private var shown: Int? = null
    /** The shown spot when the spade was used, shown again when the use turns out to have failed. */
    private var shownBeforeUse: Int? = null
    /** The place the Use Spade title was last shown for, it is shown once per place. */
    private var titled: Int? = null
    /** Where the last chain was finished, places are picked within [detourFor] blocks of it. */
    private var chainEnd: SboVec? = null
    /** Whether the spade was not used yet where the last chain was finished, no place is shown till it finds nothing new there. */
    private var waitingForSpade = false
    /** When the spade was last used, 0 once it got a spade guess or none in time. */
    private var spadeUseTime = 0L
    /** Whether a spade use was searched since the last update, only then the shown place can move. */
    private var spadeUsed = false
    /** Goes up every time a spade use is searched, part of [lastPickKey]. */
    private var spadeUseCount = 0
    /** Whether the shown place went away for a spade use and the next one is not picked yet. */
    private var hiddenForUse = false
    /** The waypoint of the shown place, empty while none is shown. */
    private val waypoints = mutableListOf<Waypoint>()
    /**
     * What the last pick was made with: known burrows, [spadeUseCount], startup, chain end and detour. Picking again with
     * the same finds the same. Not [searchVersion], holding the spade while walking searches every few blocks and picking
     * across the Hub that often is too much.
     */
    private var lastPickKey: Any? = null
    /** The [searchVersion], shown place, startup and detour the picked spots were last checked with, see [update]. */
    private var checkedSearchVersion = -1
    private var checkedShown: Int? = null
    private var checkedStartup = true
    private var checkedDetour = 0.0

    /** Registers the tick that searches, picks and shows the place. */
    fun init() {
        Register.onTick { tick() }
    }

    /**
     * Clears all searched spots, called when a chain is finished and on /sboclearburrows.
     * @param chainFinished Whether a chain was finished, otherwise Look For Max Chains starts again. The spade still
     *  points at the next burrow of the chain you were digging then.
     */
    fun reset(chainFinished: Boolean = false) {
        searched.fill(false)
        searchVersion++
        lastHoldSearch = null
        picked.clear()
        lastPickKey = null
        clearThrow()
        chainEnd = null
        titled = null
        spadeUsed = false
        spadeUseTime = 0L
        hiddenForUse = false
        waitingForSpade = chainFinished
        if (chainFinished) {
            pointsAtNearest = true
            chainEnd = mc.player?.let { SboVec(it.x, it.y, it.z) }
        } else {
            startup = true
            startupRepeats = 0
        }
    }

    /**
     * Called when dying fails a chain: like a finished chain, but you respawn far from it, so no place is shown near
     * where you died. The next finished chain shows one again.
     */
    fun onDeath() {
        reset(chainFinished = true)
        chainEnd = null
        waitingForSpade = false
    }

    /**
     * A lobby swap keeps your burrows, only a spade use cut off by it is dropped. The spade forgets the chain you were
     * digging and points at the nearest burrow again. A chain finished before that dig is left behind.
     */
    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) {
        undoThrow()
        clearThrow()
        spadeUseTime = 0L
        if (pointsAtNearest) return
        pointsAtNearest = true
        chainEnd = null
        waitingForSpade = false
    }

    /** Called when a burrow of a chain is dug that is not its last one. */
    fun onChainDig() {
        settleThrow()
        pointsAtNearest = false
    }

    /**
     * Called every time the spade is used, the shown place goes away and the next one is picked.
     * A spade use still settling is settled first, even when both were used from the same place.
     */
    fun onUseSpade() {
        settleThrow()
        // A use after a failed one is still for the place shown before that one
        if (spadeUseTime == 0L) shownBeforeUse = shown
        knownBeforeThrow = lastKnownBurrows
        spadeUseTime = System.nanoTime()
        if (shown != null) {
            show(null)
            hiddenForUse = true
        }
        predictThrow()
    }

    /**
     * Till its first guess, a spade use is taken to point at the nearest known burrow: a spade use that finds nothing new
     * does, so the next place shows right away. The first guess undoes it, a new chain then hides the place again.
     */
    private fun predictThrow() {
        if (!isActive() || !pointsAtNearest || !World.isInHub()) return
        val eye = mc.player?.eyePosition?.toSboVec() ?: return
        throwGuess = lastKnownBurrows.minByOrNull { it.distanceTo(eye) } ?: return
        throwFrom = eye
        predicted = true
        searchThrow()
    }

    /**
     * Called every time the spade guess changes.
     * @param from The eye position the spade was used from.
     * @param guess The burrow the spade guess points at.
     */
    fun onSpadeGuess(from: SboVec, guess: SboVec) {
        undoThrow()
        predicted = false
        spadeUseTime = 0L
        throwFrom = from
        throwGuess = guess
        throwGuessTime = System.nanoTime()
        searchThrow()
    }

    /** Called when a spade use failed or pointed at an expired chain: it counts for nothing and the place stays. */
    fun onUseFailed() {
        undoThrow()
        clearThrow()
        spadeUseTime = 0L
        shownBeforeUse?.let { if (it !in picked) picked.add(it) }
    }

    /**
     * Whether places to use the spade are shown: always with the optimizer, without it only while Look For Max Chains is
     * looking. Never without Spade Guess, spade uses are not seen then.
     */
    private fun isActive() = Burrows.spadeGuess && (Burrows.spadeGuessOptimizer || Burrows.lookForMaxChains && startup)

    /**
     * Settles spade uses, searches around where the held spade's particles showed and updates the shown place. Shows the
     * Use Spade title once per place when you get within [USE_SPADE_DISTANCE] of it.
     */
    private fun tick() {
        if (!isActive()) {
            picked.clear()
            lastPickKey = null
            undoThrow()
            clearThrow()
            spadeUseTime = 0L
            hiddenForUse = false
            if (shown != null) show(null)
            return
        }
        // The picked spots stay, the place shows again when you're back in the Hub with a spade
        if (!World.isInHub() || !DianaState.hasSpade) {
            if (shown != null) show(null)
            return
        }
        if (!spotsLoaded) loadSpots()
        if (spotX.isEmpty()) return
        val player = mc.player ?: return

        if (throwFrom != null && !predicted && System.nanoTime() - throwGuessTime > THROW_SETTLE_NANOS) settleThrow()
        val noGuessNanos = if (Burrows.curveSpadeGuess) NO_GUESS_NANOS else OLD_GUESS_NO_GUESS_NANOS
        if (spadeUseTime != 0L && System.nanoTime() - spadeUseTime > noGuessNanos) {
            undoThrow()
            clearThrow()
            spadeUseTime = 0L
            if (PreciseGuessBurrow.spadeAnswered) {
                // No guess from a spade use: nothing new at the chain end, and the shown place is used
                waitingForSpade = false
                spadeUsed = true
                spadeUseCount++
            } else {
                onUseFailed()
            }
        }

        val shownFrom = if (Burrows.closeBurrowDetection) BurrowParticleClock.shownFrom() else null
        if (shownFrom != null) {
            val last = lastHoldSearch
            if (last == null || last.distanceTo(shownFrom) >= HOLD_MOVE_DISTANCE) {
                lastHoldSearch = shownFrom
                search(shownFrom, HOLD_SEARCH_RADIUS)
            }
        }

        update(SboVec(player.x, player.y, player.z))

        val spot = shown ?: return
        if (spot == titled) return
        val dx = spotX[spot] + 0.5 - player.x
        val dz = spotZ[spot] + 0.5 - player.z
        if (dx * dx + dz * dz <= USE_SPADE_DISTANCE * USE_SPADE_DISTANCE) {
            titled = spot
            BurrowDetector.requestSpade("spot")
        }
    }

    /**
     * Searches everything closer than the burrow the last spade guess points at, if the spade points at the nearest burrow.
     * A guess pointing at no burrow known before the spade use found a new chain: after a finished chain no place is
     * needed anymore then. It is done on the first guess, so the next place shows right away, and done again if it moves.
     */
    private fun searchThrow() {
        val from = throwFrom ?: return
        val guess = throwGuess ?: return
        spadeUsed = true
        spadeUseCount++
        if (!pointsAtNearest) return
        beforeThrow = chainEnd to waitingForSpade
        val radius = from.distanceTo(SboVec(guess.x + 0.5, guess.y + 1.0, guess.z + 0.5)) - THROW_DISTANCE_MARGIN
        if (radius > 0) search(from, radius, throwSearched)
        if (!startup && !wasKnown(guess)) chainEnd = null
        waitingForSpade = false
    }

    /**
     * The spade guess did not move for [THROW_SETTLE_NANOS], or a new spade use or dig came: what it searched stays and
     * it counts for the startup. A spade use without a guess is undone instead.
     */
    private fun settleThrow() {
        val guess = throwGuess
        if (predicted) {
            undoThrow()
        } else if (guess != null && pointsAtNearest) {
            val known = wasKnown(guess)
            if (startup) {
                // Too close to the known burrow to search anything, like a place it was just found next to
                val from = throwFrom
                val tooClose = from != null && from.distanceTo(guess) - THROW_DISTANCE_MARGIN < HOLD_SEARCH_RADIUS
                if (!known) startupRepeats = 0 else if (!tooClose) startupRepeats++
                if (startupRepeats >= STARTUP_REPEATS) startup = false
            } else if (!known) {
                chainEnd = null
            }
        }
        clearThrow()
    }

    /** The spade guess moved before it settled: what it searched is unsearched again, and what it changed goes back. */
    private fun undoThrow() {
        val (end, waiting) = beforeThrow ?: return
        for (spot in throwSearched) searched[spot] = false
        if (throwSearched.isNotEmpty()) searchVersion++
        throwSearched.clear()
        // Holding the spade skips spots that are searched already, so it searches here again
        lastHoldSearch = null
        beforeThrow = null
        chainEnd = end
        waitingForSpade = waiting
    }

    /** Forgets the last spade use, what it searched stays. */
    private fun clearThrow() {
        throwFrom = null
        throwGuess = null
        throwSearched.clear()
        beforeThrow = null
        predicted = false
    }

    /**
     * Whether a spade guess points at a burrow known before the spade use.
     * @param guess The burrow the spade guess points at.
     */
    private fun wasKnown(guess: SboVec): Boolean {
        val knownDistance = if (Burrows.curveSpadeGuess) KNOWN_BURROW_DISTANCE else OLD_GUESS_KNOWN_BURROW_DISTANCE
        return knownBeforeThrow.any { it.distanceTo(guess) <= knownDistance }
    }

    /**
     * Marks every spot within [radius] blocks of [center] as searched.
     * @param center Where the search is from, the eye position or where you stand.
     * @param radius How far it reaches.
     * @param into Gets every spot this search marked.
     */
    private fun search(center: SboVec, radius: Double, into: MutableList<Int>? = null) {
        val radiusSq = radius * radius
        val chunkRadius = (radius.toInt() shr 4) + 1
        val centerChunkX = floor(center.x).toInt() shr 4
        val centerChunkZ = floor(center.z).toInt() shr 4
        var changed = false
        for (chunkX in centerChunkX - chunkRadius..centerChunkX + chunkRadius) {
            for (chunkZ in centerChunkZ - chunkRadius..centerChunkZ + chunkRadius) {
                val spots = spotsByChunk[ChunkPos.pack(chunkX, chunkZ)] ?: continue
                for (spot in spots) {
                    if (searched[spot]) continue
                    val dx = spotX[spot] + 0.5 - center.x
                    val dy = spotY[spot] + 1.0 - center.y
                    val dz = spotZ[spot] + 0.5 - center.z
                    if (dx * dx + dy * dy + dz * dz <= radiusSq) {
                        searched[spot] = true
                        into?.add(spot)
                        changed = true
                    }
                }
            }
        }
        if (changed) searchVersion++
    }

    /**
     * Every known burrow: found burrows, arrow guesses and spade guesses, each burrow counted once. An arrow guess is up
     * to [KNOWN_BURROW_DISTANCE] off, so it is the same burrow as anything that close to it.
     */
    private fun knownBurrows(): List<SboVec> {
        val burrows = mutableListOf<SboVec>()
        val arrows = mutableListOf<SboVec>()
        for (type in BURROW_TYPES) {
            for (waypoint in WaypointManager.getWaypointsOfType(type)) {
                if (waypoint.hidden) continue
                val pos = waypoint.pos
                val sameDistance = if (type == "arrow") KNOWN_BURROW_DISTANCE else SAME_BURROW_DISTANCE
                if (burrows.any { it.distanceTo(pos) <= sameDistance }) continue
                if (arrows.any { it.distanceTo(pos) <= KNOWN_BURROW_DISTANCE }) continue
                burrows.add(pos)
                if (type == "arrow") arrows.add(pos)
            }
        }
        return burrows
    }

    /**
     * Shows or hides the place to use the spade.
     * @param playerPos Where you are.
     */
    private fun update(playerPos: SboVec) {
        val usingSpade = spadeUseTime != 0L && !predicted
        if (!usingSpade) hiddenForUse = false
        val burrows = knownBurrows()
        val burrowsChanged = burrows != lastKnownBurrows
        lastKnownBurrows = burrows
        if (startup && (!Burrows.lookForMaxChains || burrows.size >= STARTUP_CHAINS)) startup = false
        if (!isActive()) return
        val center = chainEnd
        if (!pointsAtNearest || !startup && (center == null || waitingForSpade)) {
            spadeUsed = false
            if (picked.isNotEmpty() || waypoints.isNotEmpty()) {
                picked.clear()
                show(null)
            }
            return
        }

        if (usingSpade) {
            if (shown != null) show(null)
            return
        }

        val detour = detourFor(burrows.size)
        // A new chain end clears the picked spots, so it's not checked here
        val changed = burrowsChanged || searchVersion != checkedSearchVersion || startup != checkedStartup ||
            detour != checkedDetour || shown != checkedShown
        checkedSearchVersion = searchVersion
        checkedShown = shown
        checkedStartup = startup
        checkedDetour = detour
        // The shown place stays till the spade is used, whatever got searched meanwhile, unless a burrow is found next to it
        val removed = (changed || spadeUsed) && picked.removeAll { spot ->
            if (spot == shown && !spadeUsed) reachOf(spot, burrows) < HOLD_SEARCH_RADIUS
            else !worthIt(spot, burrows) || !startup && center != null && distanceSq(spot, center) > detour * detour
        }
        spadeUsed = false
        val pickKey = if (picked.isEmpty()) listOf(burrows.mapTo(HashSet()) { it.roundLocationToBlock() }, spadeUseCount, startup, center, detour) else null
        val pick = pickKey != null && pickKey != lastPickKey
        if (pick) {
            lastPickKey = pickKey
            val best = if (startup) pickSpot(burrows, playerPos) else center?.let { pickSpot(burrows, it, detour) }
            best?.let { picked.add(it) }
        }
        val nearest = picked.minByOrNull { distanceSq(it, playerPos) }
        if (removed || pick || nearest != shown) show(nearest)
    }

    /** The shown place to use the spade, it comes before any burrow. */
    fun shownSpot(): Waypoint? {
        if (shown == null) return null
        return waypoints.firstOrNull()?.takeIf { !it.hidden }
    }

    /**
     * Whether nothing but the place to use the spade is led to (line, warp): while it is shown, and after a spade use there
     * till the next one is picked. Only in the Hub with a spade, like the place itself.
     */
    fun hidesBurrows(): Boolean =
        (shown != null || hiddenForUse) && isActive() && World.isInHub() && DianaState.hasSpade

    /** Whether [waypoint] is a place the optimizer picked near a finished chain, those are close enough to never warp to. */
    fun isNearChainEnd(waypoint: Waypoint): Boolean = !startup && waypoint in waypoints

    /**
     * How far from the finished chain places are picked: [Burrows.optimizerDetour], and [DETOUR_PER_MISSING_CHAIN] more
     * for every chain under [STARTUP_CHAINS] you have going. The chain the spade is about to find replaces the finished
     * one, so it counts as going.
     * @param chains The other chains going, one per known burrow.
     */
    private fun detourFor(chains: Int): Double = Burrows.optimizerDetour + DETOUR_PER_MISSING_CHAIN * (STARTUP_CHAINS - 1 - chains).coerceAtLeast(0)

    /**
     * How far a spade use at [spot] finds a new chain: it points at the nearest burrow, so up to the nearest known one.
     * [QUALITY_RADIUS] with no known burrow.
     * @param spot The spot the spade is used at.
     * @param burrows The known burrows.
     */
    private fun reachOf(spot: Int, burrows: List<SboVec>): Double {
        if (burrows.isEmpty()) return QUALITY_RADIUS
        return sqrt(burrows.minOf { distanceSq(spot, it) }) - THROW_DISTANCE_MARGIN
    }

    /** Counts the unsearched spots per chunk again if any got searched since. */
    private fun countUnsearched() {
        if (unsearchedVersion == searchVersion) return
        unsearchedVersion = searchVersion
        unsearchedByChunk = HashMap()
        middleByChunk = HashMap()
        unsearchedTotal = 0
        for ((chunk, spots) in spotsByChunk) {
            var unsearched = 0
            var x = 0.0
            var y = 0.0
            var z = 0.0
            for (spot in spots) {
                if (searched[spot]) continue
                unsearched++
                x += spotX[spot]
                y += spotY[spot]
                z += spotZ[spot]
            }
            if (unsearched == 0) continue
            unsearchedByChunk[chunk] = unsearched
            middleByChunk[chunk] = SboVec(x / unsearched, y / unsearched, z / unsearched)
            unsearchedTotal += unsearched
        }
    }

    /** The least unsearched spots a place has to have within its reach, see [MIN_COVERED_SHARE]. */
    private fun minCovered(): Int = ceil(unsearchedTotal * MIN_COVERED_SHARE).toInt().coerceAtLeast(1)

    /**
     * Whether a spade use at [spot] is still worth it: a reach (see [reachOf]) of at least [HOLD_SEARCH_RADIUS] blocks
     * with enough unsearched spots within it.
     * @param spot The spot the spade is used at.
     * @param burrows The known burrows.
     */
    private fun worthIt(spot: Int, burrows: List<SboVec>): Boolean {
        val reach = reachOf(spot, burrows)
        if (reach < HOLD_SEARCH_RADIUS) return false
        countUnsearched()
        return coveredBy(spot, reach) >= minCovered()
    }

    /**
     * How many unsearched spots are within [reach] of [spot], by the middle of each chunk's, see [countUnsearched].
     * @param spot The spot the spade is used at.
     * @param reach How far it finds a new chain.
     */
    private fun coveredBy(spot: Int, reach: Double): Int {
        var covered = 0
        for ((chunk, middle) in middleByChunk) {
            if (distanceSq(spot, middle) <= reach * reach) covered += unsearchedByChunk.getValue(chunk)
        }
        return covered
    }

    /**
     * The chance a spade use finds a new chain with [covered] unsearched spots within its reach: the chains not known yet
     * are anywhere on the unsearched spots.
     * @param covered The unsearched spots within the reach of the place.
     * @param burrows The known burrows.
     */
    private fun chanceOf(covered: Int, burrows: List<SboVec>): Double {
        val unknownChains = (STARTUP_CHAINS - burrows.size).coerceAtLeast(1)
        return 1 - (1 - covered.toDouble() / unsearchedTotal).pow(unknownChains)
    }

    /**
     * Picks the best spot: with a reach (see [reachOf]) of at least [HOLD_SEARCH_RADIUS] blocks and at least [minCovered]
     * unsearched spots within it. The spot itself may be searched. Spots are counted per chunk, by the middle of its
     * unsearched spots.
     * @param burrows The known burrows.
     * @param center Where the chain was finished, or where you are without a [radius].
     * @param radius Only spots within this of [center] are tried and the one with the most unsearched spots within its
     * reach is picked, the nearest of equally good ones. With null one spot per chunk of the Hub is tried and the one with
     * the best [chanceOf] for its distance is picked.
     */
    private fun pickSpot(burrows: List<SboVec>, center: SboVec, radius: Double? = null): Int? {
        countUnsearched()
        val minCovered = minCovered()

        val standable = mutableListOf<Int>()
        if (radius != null) {
            val minChunkX = floor(center.x - radius).toInt() shr 4
            val maxChunkX = floor(center.x + radius).toInt() shr 4
            val minChunkZ = floor(center.z - radius).toInt() shr 4
            val maxChunkZ = floor(center.z + radius).toInt() shr 4
            for (chunkX in minChunkX..maxChunkX) {
                for (chunkZ in minChunkZ..maxChunkZ) {
                    val spots = spotsByChunk[ChunkPos.pack(chunkX, chunkZ)] ?: continue
                    for (spot in spots) if (distanceSq(spot, center) <= radius * radius) standable.add(spot)
                }
            }
        } else for (spots in spotsByChunk.values) {
            if (spots.isNotEmpty()) {
                val middleX = (spotX[spots[0]] shr 4) * 16 + 8
                val middleZ = (spotZ[spots[0]] shr 4) * 16 + 8
                standable.add(spots.minBy { (spotX[it] - middleX) * (spotX[it] - middleX) + (spotZ[it] - middleZ) * (spotZ[it] - middleZ) })
            }
        }
        // Some spots are only there on the Alpha Network
        standable.removeAll { !ArrowGuessBurrow.isInHubBounds(SboVec(spotX[it].toDouble(), spotY[it].toDouble(), spotZ[it].toDouble())) }
        val step = if (radius == null) 1 else (standable.size + MAX_TRIED_SPOTS - 1) / MAX_TRIED_SPOTS

        var best: Int? = null
        var bestScore = 0.0
        var bestDistanceSq = Double.MAX_VALUE
        for (index in standable.indices step step.coerceAtLeast(1)) {
            val spot = standable[index]
            val reach = reachOf(spot, burrows)
            if (reach < HOLD_SEARCH_RADIUS) continue
            val covered = coveredBy(spot, reach)
            if (covered < minCovered) continue
            val distanceSq = distanceSq(spot, center)
            val score = if (radius != null) covered.toDouble() else chanceOf(covered, burrows) / (SPADE_USE_DISTANCE + sqrt(distanceSq))
            if (score > bestScore || score == bestScore && distanceSq < bestDistanceSq) {
                best = spot
                bestScore = score
                bestDistanceSq = distanceSq
            }
        }
        return best
    }

    /**
     * The squared distance from [spot]'s block corner to [pos].
     * @param spot The spot.
     * @param pos The position.
     */
    private fun distanceSq(spot: Int, pos: SboVec): Double {
        val dx = spotX[spot] - pos.x
        val dy = spotY[spot] - pos.y
        val dz = spotZ[spot] - pos.z
        return dx * dx + dy * dy + dz * dz
    }

    /**
     * Replaces the waypoint of the place to use the spade.
     * @param spot The spot to show, or null to only remove it.
     */
    private fun show(spot: Int?) {
        shown = spot
        waypoints.forEach { WaypointManager.removeWaypoint(it) }
        waypoints.clear()
        if (spot == null) return
        val waypoint = Waypoint("Spade Spot", spotX[spot].toDouble(), spotY[spot].toDouble(), spotZ[spot].toDouble(), type = WAYPOINT_TYPE, ttl = 0)
        waypoint.preventInvalidRemoval = true
        WaypointManager.addWaypoint(waypoint)
        waypoints.add(waypoint)
    }

    /** Whether a burrow can be on the block. Always true without the spots. */
    fun isSpot(pos: SboVec): Boolean {
        if (!spotsLoaded) loadSpots()
        if (spotX.isEmpty()) return true
        val x = floor(pos.x).toInt()
        val y = floor(pos.y).toInt()
        val z = floor(pos.z).toInt()
        val spots = spotsByChunk[ChunkPos.pack(x shr 4, z shr 4)] ?: return false
        return spots.any { spotX[it] == x && spotY[it] == y && spotZ[it] == z }
    }

    /**
     * Loads the burrow spots from [SPOTS_RESOURCE]: an int count, then per spot a short x, an unsigned byte y and a short
     * z. Without them nothing is shown.
     */
    private fun loadSpots() {
        spotsLoaded = true
        try {
            val stream = SpadeGuessOptimizer::class.java.getResourceAsStream(SPOTS_RESOURCE)
            if (stream == null) {
                SBOKotlin.logger.warn("Spade Guess Optimizer: $SPOTS_RESOURCE is missing")
                return
            }
            DataInputStream(GZIPInputStream(stream).buffered()).use { input ->
                val count = input.readInt()
                spotX = IntArray(count)
                spotY = IntArray(count)
                spotZ = IntArray(count)
                for (spot in 0..<count) {
                    spotX[spot] = input.readShort().toInt()
                    spotY[spot] = input.readUnsignedByte()
                    spotZ[spot] = input.readShort().toInt()
                }
            }
        } catch (e: Exception) {
            SBOKotlin.logger.warn("Spade Guess Optimizer: couldn't read $SPOTS_RESOURCE", e)
            spotX = IntArray(0)
            return
        }
        searched = BooleanArray(spotX.size)

        val chunks = HashMap<Long, MutableList<Int>>()
        val bounds = ArrowGuessBurrow.HUB_BOUNDS
        for (spot in spotX.indices) if (spotY[spot] > bounds.minY && spotY[spot] <= bounds.maxY) chunks.getOrPut(ChunkPos.pack(spotX[spot] shr 4, spotZ[spot] shr 4)) { mutableListOf() }.add(spot)
        for ((chunk, spots) in chunks) spotsByChunk[chunk] = spots.toIntArray()
    }
}
