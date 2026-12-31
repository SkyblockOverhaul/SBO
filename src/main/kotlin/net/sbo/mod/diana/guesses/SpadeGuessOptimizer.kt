package net.sbo.mod.diana.guesses

import it.unimi.dsi.fastutil.ints.IntArrayList
import net.minecraft.world.level.ChunkPos
import net.sbo.mod.SBO
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.burrows.BurrowDetector
import net.sbo.mod.diana.burrows.BurrowParticleClock
import net.sbo.mod.diana.burrows.BurrowType
import net.sbo.mod.settings.categories.Burrows
import net.sbo.mod.settings.categories.Warps
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.math.SboVec.Companion.toSboVec
import net.sbo.mod.utils.waypoint.AdditionalHubWarps
import net.sbo.mod.utils.waypoint.Waypoint
import net.sbo.mod.utils.waypoint.WaypointKind.ARROW_GUESS
import net.sbo.mod.utils.waypoint.WaypointKind.KNOWN_BURROW
import net.sbo.mod.utils.waypoint.WaypointKind.SPADE_GUESS
import net.sbo.mod.utils.waypoint.WaypointKind.SPADE_SPOT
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
 * Look For Max Chains: places to stand and use the spade to find a new chain.
 *
 * At startup, on lobby swaps, after Diana resets, after /sboclearburrows or when all targets disappear, it suggests places until
 * [STARTUP_CHAINS] burrows are known, or until [STARTUP_REPEATS] spade uses in a row point at burrows already known (no new
 * chain is left near enough). Those come before any burrow.
 *
 * With no burrow known a spade use finds one from anywhere, so the first one is asked for right where you are. Then come
 * the [WARP_STOPS], you use the spade where you land, and after those the picked places.
 *
 * Before any dig and after a chain is finished the spade points at the nearest burrow, so from a place it only finds a
 * new chain closer than every known burrow and guess (its reach). After any other dig it points at the next burrow of
 * that chain however far it is, so nothing is shown until that chain finishes, expires or you swap lobbies.
 *
 * Every block in the Hub burrows were dug on is shipped in [SPOTS_RESOURCE]. A block counts as searched when:
 * - its burrow particles would have shown while you held the spade: within [BurrowParticleClock.SHOWN_RANGE] of
 *   [BurrowParticleClock.shownFrom]. Only with Close Burrow Detection, without it a burrow there is never found
 * - a spade guess pointed farther away than the block, seen from where the spade was used while it points at the
 *   nearest burrow
 *
 * A block counts as much as its frequency, that is how often burrows spawn on it. Below, "unsearched blocks" means their
 * frequencies added up.
 *
 * A place is as good as the chance of a new chain (see [chanceOf]) for how far you have to go. A place can be on a searched block, what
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
    /** Every block in the Hub burrows were dug on, from the backend (Dec 2026). See [loadSpots] for the format. */
    private const val SPOTS_RESOURCE = "/assets/sbo/diana/burrow_frequency.bin.gz"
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
    /** How close you have to be to the place, ignoring height, for the Use Spade title. */
    private const val USE_SPADE_DISTANCE = 5.0
    /** Spade uses in a row pointing at a known burrow that end the startup. */
    private const val STARTUP_REPEATS = 4
    /** A spade guess this close to a burrow known before the spade use points at it, arrow guesses are up to ~10 off. */
    private const val KNOWN_BURROW_DISTANCE = 10.0
    /** A spade use with no spade guess this long after it found nothing, the first guess comes within ~350 ms almost always. */
    private val NO_GUESS_NANOS = TimeUnit.MILLISECONDS.toNanos(500)
    /** A place is only worth going to with this share of all unsearched blocks within its reach. */
    private const val MIN_COVERED_SHARE = 0.03
    /** The warps to use the spade at before any picked place, one that is not allowed or finds nothing new is skipped. */
    private val WARP_STOPS = listOf(AdditionalHubWarps.WIZARD, AdditionalHubWarps.CASTLE)
    /** What [titled] is when the title shows wherever you are, see [findsAnywhere]. */
    private const val ANYWHERE = -1
    /** The waypoint types that are a burrow, found or guessed. */
    private val BURROW_KINDS = listOf(KNOWN_BURROW, ARROW_GUESS, SPADE_GUESS)

    /** Every spot's block, one array per axis: a spot is its index in them. */
    private var spotX = IntArray(0)
    private var spotY = IntArray(0)
    private var spotZ = IntArray(0)
    /** How often burrows spawn on each spot next to the others, 11 to 97. 0 on odd ones with hardly any, some not even ground. */
    private var spotFrequency = IntArray(0)
    /** The index of the first of the [WARP_STOPS] in the arrays above, they come after the spots and are in no chunk. */
    private var firstStop = 0
    /** The next of the [WARP_STOPS] to try in this search. */
    private var nextStop = 0
    /** Whether each spot was searched since the last chain finished. */
    private var searched = BooleanArray(0)
    /** The spots in each chunk by [ChunkPos.pack]. */
    private val spotsByChunk = HashMap<Long, IntArray>()
    /** Whether [loadSpots] ran, the spots load the first time you're in the Hub with a spade. */
    private var spotsLoaded = false
    /** Goes up every time a spot gets searched or the searched spots are cleared. */
    private var searchVersion = 0
    // Keep the original chunk traversal order for ties. Only dirty chunks need their spots scanned.
    private var chunks = emptyArray<IntArray>()
    private var chunkOf = IntArray(0)
    private var standable = IntArray(0)
    private var dirty = BooleanArray(0)
    private var counts = IntArray(0)
    private var middleX = DoubleArray(0)
    private var middleY = DoubleArray(0)
    private var middleZ = DoubleArray(0)
    private var activeChunks = IntArray(0)
    private var activeCount = 0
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
    /** Whether a spade use did not settle yet, see [undoThrow]. */
    private var unsettledThrow = false
    /** Whether the last spade use had no guess yet and is taken to point at the nearest known burrow, see [predictThrow]. */
    private var predicted = false
    /** Whether the spade points at the nearest burrow, which is before any dig and after a finished chain or a lobby swap. */
    internal var pointsAtNearest = true
        private set
    /** Whether the current Find Max Chains search is still running. */
    internal val startup get() = stoppedAt == null
    private var stoppedAt: Long? = null
    private var restartAfterExpiry = false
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
    /** The spot that prompted us during this visit. */
    private var titled: Int? = null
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
     * What the last pick was made with: known burrows, [spadeUseCount], and startup. Picking again with
     * the same finds the same. Not [searchVersion], holding the spade while walking searches every few blocks and picking
     * across the Hub that often is too much.
     */
    private var lastPickKey: Any? = null
    /** The [searchVersion], shown place and startup the picked spots were last checked with, see [update]. */
    private var checkedSearchVersion = -1
    private var checkedShown: Int? = null
    private var checkedStartup = true

    /** Registers the tick that searches, picks and shows the place. */
    fun init() {
        Register.onTick { tick() }
    }

    /**
     * Clears searched spots when a chain finishes or a new search starts.
     * @param chainFinished Whether a chain was finished, otherwise Look For Max Chains starts again. The spade still
     *  points at the next burrow of the chain you were digging then.
     */
    fun reset(chainFinished: Boolean = false) {
        show(null)
        searched.fill(false)
        dirty.fill(true)
        searchVersion++
        lastHoldSearch = null
        picked.clear()
        lastPickKey = null
        clearThrow()
        shownBeforeUse = null
        spadeUsed = false
        spadeUseCount = 0
        spadeUseTime = 0L
        hiddenForUse = false
        if (chainFinished) {
            pointsAtNearest = true
        } else {
            stoppedAt = null
            restartAfterExpiry = false
            startupRepeats = 0
            nextStop = 0
            lastKnownBurrows = emptyList()
        }
    }

    /**
     * A lobby swap keeps your burrows, only a spade use cut off by it is dropped. The spade forgets the chain you were
     * digging and points at the nearest burrow again.
     */
    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) = onLobbySwap()

    internal fun onLobbySwap() {
        undoThrow()
        clearThrow()
        show(null)
        shownBeforeUse = null
        hiddenForUse = false
        spadeUsed = false
        spadeUseTime = 0L
        // Retry from the new lobby without clearing settled search coverage. update() rechecks the target cap.
        stoppedAt = null
        startupRepeats = 0
        picked.clear()
        resumeNearest()
    }

    /** The followed chain expired or Diana replaced all the burrows. */
    internal fun resumeNearest() {
        pointsAtNearest = true
        lastPickKey = null
    }

    /** Called after expiry cleanup, before particles can repopulate the list on the next tick. */
    internal fun onTargetsExpired() {
        val stopped = stoppedAt ?: return
        // A nearby Start discovered after the search stopped belongs to the next search.
        if (BURROW_KINDS.all { kind ->
                WaypointManager.getWaypointsOfKind(kind).all {
                    it.hidden || kind == KNOWN_BURROW && it.burrowType == BurrowType.START && it.creationNs - stopped > 0
                }
            }
        ) restartAfterExpiry = true
    }

    internal fun restartIfNeeded() {
        if (spadeUseTime != 0L || throwGuess != null) return
        if (restartAfterExpiry || BURROW_KINDS.all { kind -> WaypointManager.getWaypointsOfKind(kind).none { !it.hidden } }) {
            reset()
        }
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
        clearSpotTitle()
        if (shown != null) {
            show(null)
            hiddenForUse = true
        }
        predictThrow()
        updateAfterSpade()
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
        updateAfterSpade()
    }

    private fun updateAfterSpade() {
        if (!isActive() || !World.isInHub() || !DianaState.hasSpade || spotX.isEmpty()) return
        val player = mc.player ?: return
        update(SboVec(player.x, player.y, player.z))
    }

    /** Called when a spade use failed or pointed at an expired chain: it counts for nothing and the place stays. */
    fun onUseFailed() {
        undoThrow()
        clearThrow()
        spadeUseTime = 0L
        shownBeforeUse?.let { if (it !in picked) picked.add(it) }
    }

    /** Whether places to use the spade are shown: while Look For Max Chains is looking. Never without Spade Guess, spade uses are not seen then. */
    private fun isActive() = Burrows.spadeGuess && Burrows.lookForMaxChains && startup

    /** Whether the spade finds a new burrow from wherever you are: none is known. */
    private fun findsAnywhere(burrows: List<SboVec>) = burrows.isEmpty() && pointsAtNearest

    private fun requestTitle(spot: Int) {
        if (spot == titled || BurrowDetector.pendingUseSpadeTitle != null) return
        titled = spot
        BurrowDetector.requestSpade("spot", yields = spot == ANYWHERE)
    }

    private fun clearSpotTitle() {
        if (titled == null) return
        titled = null
        BurrowDetector.cancelSpade("spot")
    }

    /**
     * Settles spade uses, searches around where the held spade's particles showed and updates the shown place. Shows the
     * Use Spade title while within [USE_SPADE_DISTANCE] of it.
     */
    private fun tick() {
        // Start a fresh search once after expiry. Keep it running as the first guesses arrive.
        if ((!startup || lastKnownBurrows.isNotEmpty()) && Burrows.spadeGuess && Burrows.lookForMaxChains &&
            World.isInHub() && DianaState.hasSpade
        ) {
            restartIfNeeded()
        }
        if (!isActive()) {
            clearSpotTitle()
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
            clearSpotTitle()
            if (shown != null) show(null)
            return
        }
        if (!spotsLoaded) loadSpots()
        if (spotX.isEmpty()) return
        val player = mc.player ?: return

        if (throwFrom != null && !predicted && System.nanoTime() - throwGuessTime > THROW_SETTLE_NANOS) settleThrow()
        if (spadeUseTime != 0L && System.nanoTime() - spadeUseTime > NO_GUESS_NANOS) {
            undoThrow()
            clearThrow()
            spadeUseTime = 0L
            if (PreciseGuessBurrow.spadeAnswered) {
                // No guess from a spade use: the shown place is used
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

        if (spadeUseTime == 0L && findsAnywhere(lastKnownBurrows)) requestTitle(ANYWHERE)
        val spot = shown ?: return
        val dx = spotX[spot] + 0.5 - player.x
        val dz = spotZ[spot] + 0.5 - player.z
        if (dx * dx + dz * dz > USE_SPADE_DISTANCE * USE_SPADE_DISTANCE) {
            clearSpotTitle()
        } else {
            requestTitle(spot)
        }
    }

    /**
     * Searches everything closer than the burrow the last spade guess points at, if the spade points at the nearest burrow.
     * It is done on the first guess, so the next place shows right away, and done again if it moves.
     */
    private fun searchThrow() {
        val from = throwFrom ?: return
        val guess = throwGuess ?: return
        spadeUsed = true
        spadeUseCount++
        if (!pointsAtNearest) return
        unsettledThrow = true
        val radius = from.distanceTo(SboVec(guess.x + 0.5, guess.y + 1.0, guess.z + 0.5)) - THROW_DISTANCE_MARGIN
        if (radius > 0) search(from, radius, throwSearched)
    }

    /**
     * The spade guess did not move for [THROW_SETTLE_NANOS], or a new spade use or dig came: what it searched stays and
     * it counts for the startup. A spade use without a guess is undone instead.
     */
    private fun settleThrow() {
        val guess = throwGuess
        if (predicted) {
            undoThrow()
        } else if (guess != null && pointsAtNearest && startup) {
            // Too close to the known burrow to search anything, like a place it was just found next to
            val from = throwFrom
            val tooClose = from != null && from.distanceTo(guess) - THROW_DISTANCE_MARGIN < HOLD_SEARCH_RADIUS
            recordThrow(wasKnown(guess), tooClose)
        }
        clearThrow()
    }

    internal fun recordThrow(known: Boolean, tooClose: Boolean) {
        if (!known) startupRepeats = 0 else if (!tooClose) startupRepeats++
        if (startupRepeats >= STARTUP_REPEATS) stoppedAt = System.nanoTime()
    }

    internal fun checkTargetCount(count: Int) {
        if (startup && count >= STARTUP_CHAINS) stoppedAt = System.nanoTime()
    }

    /** The spade guess moved before it settled: what it searched is unsearched again. */
    private fun undoThrow() {
        if (!unsettledThrow) return
        for (spot in throwSearched) {
            searched[spot] = false
            dirty[chunkOf[spot]] = true
        }
        if (throwSearched.isNotEmpty()) searchVersion++
        throwSearched.clear()
        // Holding the spade skips spots that are searched already, so it searches here again
        lastHoldSearch = null
        unsettledThrow = false
    }

    /** Forgets the last spade use, what it searched stays. */
    private fun clearThrow() {
        throwFrom = null
        throwGuess = null
        throwGuessTime = 0L
        knownBeforeThrow = emptyList()
        throwSearched.clear()
        unsettledThrow = false
        predicted = false
    }

    /**
     * Whether a spade guess points at a burrow known before the spade use.
     * @param guess The burrow the spade guess points at.
     */
    private fun wasKnown(guess: SboVec): Boolean {
        val knownDistance = KNOWN_BURROW_DISTANCE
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
                        dirty[chunkOf[spot]] = true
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
        for (kind in BURROW_KINDS) {
            for (waypoint in WaypointManager.getWaypointsOfKind(kind)) {
                if (waypoint.hidden) continue
                val pos = waypoint.pos
                val sameDistance = if (kind == ARROW_GUESS) KNOWN_BURROW_DISTANCE else SAME_BURROW_DISTANCE
                if (burrows.any { it.distanceTo(pos) <= sameDistance }) continue
                if (arrows.any { it.distanceTo(pos) <= KNOWN_BURROW_DISTANCE }) continue
                burrows.add(pos)
                if (kind == ARROW_GUESS) arrows.add(pos)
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
        if (!usingSpade && hiddenForUse) {
            hiddenForUse = false
            WaypointManager.markWaypointsChanged()
        }
        val burrows = knownBurrows()
        val burrowsChanged = burrows != lastKnownBurrows
        lastKnownBurrows = burrows
        checkTargetCount(burrows.size)
        if (!isActive()) return
        if (!pointsAtNearest) {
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

        if (findsAnywhere(burrows)) {
            spadeUsed = false
            picked.clear()
            if (shown != null) show(null)
            return
        }
        // Found one without the spade, the next place is not here
        if (titled == ANYWHERE) clearSpotTitle()

        val changed = burrowsChanged || searchVersion != checkedSearchVersion || startup != checkedStartup || shown != checkedShown
        checkedSearchVersion = searchVersion
        checkedShown = shown
        checkedStartup = startup
        // The shown place stays till the spade is used, whatever got searched meanwhile, unless a burrow is found next to it
        val removed = (changed || spadeUsed) && picked.removeAll { spot ->
            if (spot == shown && !spadeUsed) reachOf(spot, burrows) < HOLD_SEARCH_RADIUS
            else !worthIt(spot, burrows)
        }
        spadeUsed = false
        val pickKey = if (picked.isEmpty()) listOf(burrows.mapTo(HashSet()) { it.roundLocationToBlock() }, spadeUseCount, startup) else null
        val pick = pickKey != null && pickKey != lastPickKey
        if (pick) {
            lastPickKey = pickKey
            (pickStop(burrows) ?: pickSpot(burrows, playerPos))?.let { picked.add(it) }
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

    /** Adds up the frequencies of the unsearched spots per chunk again if any got searched since. */
    private fun countUnsearched() {
        if (unsearchedVersion == searchVersion) return
        unsearchedVersion = searchVersion
        activeCount = 0
        unsearchedTotal = 0
        for (chunk in chunks.indices) {
            if (dirty[chunk]) recount(chunk)
            if (counts[chunk] == 0) continue
            activeChunks[activeCount++] = chunk
            unsearchedTotal += counts[chunk]
        }
    }

    private fun recount(chunk: Int) {
        var count = 0
        var x = 0.0
        var y = 0.0
        var z = 0.0
        for (spot in chunks[chunk]) {
            if (searched[spot]) continue
            val frequency = spotFrequency[spot]
            count += frequency
            x += spotX[spot] * frequency
            y += spotY[spot] * frequency
            z += spotZ[spot] * frequency
        }
        dirty[chunk] = false
        counts[chunk] = count
        if (count == 0) return
        middleX[chunk] = x / count
        middleY[chunk] = y / count
        middleZ[chunk] = z / count
    }

    /** The least frequency of unsearched spots a place has to have within its reach, see [MIN_COVERED_SHARE]. */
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
     * The frequency of the unsearched spots within [reach] of [spot], by the middle of each chunk's, see [countUnsearched].
     * @param spot The spot the spade is used at.
     * @param reach How far it finds a new chain.
     */
    private fun coveredBy(spot: Int, reach: Double): Int {
        var covered = 0
        val reachSq = reach * reach
        for (i in 0..<activeCount) {
            val chunk = activeChunks[i]
            val dx = spotX[spot] - middleX[chunk]
            val dy = spotY[spot] - middleY[chunk]
            val dz = spotZ[spot] - middleZ[chunk]
            if (dx * dx + dy * dy + dz * dz <= reachSq) covered += counts[chunk]
        }
        return covered
    }

    /**
     * The chance a spade use finds a new chain with unsearched spots of frequency [covered] within its reach: the
     * chains not known yet are anywhere on the unsearched spots, more likely where burrows spawn more often.
     * @param covered The frequency of the unsearched spots within the reach of the place.
     * @param burrows The known burrows.
     */
    private fun chanceOf(covered: Int, burrows: List<SboVec>): Double {
        val unknownChains = (STARTUP_CHAINS - burrows.size).coerceAtLeast(1)
        return 1 - (1 - covered.toDouble() / unsearchedTotal).pow(unknownChains)
    }

    /**
     * The next of the [WARP_STOPS] worth a spade use, null when none is left.
     * @param burrows The known burrows.
     * @param warpsTo Whether you would warp to it from where you are.
     */
    internal fun pickStop(
        burrows: List<SboVec>,
        warpsTo: (AdditionalHubWarps) -> Boolean = {
            it in Warps.allowedWarps && WaypointManager.getFinalClosestWarpToFixedTarget(it.pos) == it.warpPoint
        }
    ): Int? {
        while (nextStop < WARP_STOPS.size) {
            val spot = firstStop + nextStop
            val warp = WARP_STOPS[nextStop++]
            if (worthIt(spot, burrows) && warpsTo(warp)) return spot
        }
        return null
    }

    /**
     * The best place to use the spade: one spot per chunk of the Hub is tried and the one with the best [chanceOf] for its
     * distance is picked.
     * @param burrows The known burrows.
     * @param center Where you are.
     */
    private fun pickSpot(burrows: List<SboVec>, center: SboVec): Int? {
        countUnsearched()
        val minCovered = minCovered()

        var best: Int? = null
        var bestScore = 0.0
        var bestDistanceSq = Double.MAX_VALUE
        for (spot in standable) {
            val reach = reachOf(spot, burrows)
            if (reach < HOLD_SEARCH_RADIUS) continue
            val covered = coveredBy(spot, reach)
            if (covered < minCovered) continue
            val distanceSq = distanceSq(spot, center)
            val score = chanceOf(covered, burrows) / (SPADE_USE_DISTANCE + sqrt(distanceSq))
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
        if (spot == null || shown != spot) clearSpotTitle()
        shown = spot
        waypoints.forEach { WaypointManager.removeWaypoint(it) }
        waypoints.clear()
        if (spot == null) return
        val waypoint = Waypoint("Spade Spot", spotX[spot].toDouble(), spotY[spot].toDouble(), spotZ[spot].toDouble(), kind = SPADE_SPOT, ttl = 0)
        waypoint.preventInvalidRemoval = true
        WaypointManager.addWaypoint(waypoint)
        waypoints.add(waypoint)
    }

    /** Whether a burrow was ever dug on the block. Always true without the spots. */
    fun isSpot(pos: SboVec): Boolean = spotAt(pos) != null || spotX.isEmpty()

    /** How often burrows spawn on the block, see [spotFrequency]. 0 if it is not a spot. */
    fun frequencyAt(pos: SboVec): Int = spotAt(pos)?.let { spotFrequency[it] } ?: 0

    private fun spotAt(pos: SboVec): Int? {
        if (!spotsLoaded) loadSpots()
        val x = floor(pos.x).toInt()
        val y = floor(pos.y).toInt()
        val z = floor(pos.z).toInt()
        val spots = spotsByChunk[ChunkPos.pack(x shr 4, z shr 4)] ?: return null
        return spots.firstOrNull { spotX[it] == x && spotY[it] == y && spotZ[it] == z }
    }

    /**
     * Loads the burrow spots from [SPOTS_RESOURCE]: an int count, then per spot a short x, an unsigned byte y, a short z
     * and its frequency as an unsigned byte. Without them nothing is shown.
     */
    private fun loadSpots() {
        spotsLoaded = true
        try {
            val stream = SpadeGuessOptimizer::class.java.getResourceAsStream(SPOTS_RESOURCE)
            if (stream == null) {
                SBO.logger.warn("Look For Max Chains: $SPOTS_RESOURCE is missing")
                return
            }
            DataInputStream(GZIPInputStream(stream).buffered()).use { input ->
                val count = input.readInt()
                spotX = IntArray(count)
                spotY = IntArray(count)
                spotZ = IntArray(count)
                spotFrequency = IntArray(count)
                for (spot in 0..<count) {
                    spotX[spot] = input.readShort().toInt()
                    spotY[spot] = input.readUnsignedByte()
                    spotZ[spot] = input.readShort().toInt()
                    spotFrequency[spot] = input.readUnsignedByte()
                }
            }
        } catch (e: Exception) {
            SBO.logger.warn("Look For Max Chains: couldn't read $SPOTS_RESOURCE", e)
            spotX = IntArray(0)
            return
        }
        searched = BooleanArray(spotX.size)

        val grouped = HashMap<Long, IntArrayList>()
        for (spot in spotX.indices) {
            val key = ChunkPos.pack(spotX[spot] shr 4, spotZ[spot] shr 4)
            grouped.getOrPut(key) { IntArrayList() }.add(spot)
        }
        for ((chunk, spots) in grouped) spotsByChunk[chunk] = spots.toIntArray()
        indexChunks()

        firstStop = spotX.size
        spotX += WARP_STOPS.map { floor(it.pos.x).toInt() }
        spotY += WARP_STOPS.map { it.pos.y.toInt() }
        spotZ += WARP_STOPS.map { floor(it.pos.z).toInt() }
    }

    private fun indexChunks() {
        chunks = spotsByChunk.values.toTypedArray()
        chunkOf = IntArray(spotX.size)
        dirty = BooleanArray(chunks.size) { true }
        counts = IntArray(chunks.size)
        middleX = DoubleArray(chunks.size)
        middleY = DoubleArray(chunks.size)
        middleZ = DoubleArray(chunks.size)
        activeChunks = IntArray(chunks.size)
        val candidates = IntArray(chunks.size)
        var size = 0
        for ((chunk, spots) in chunks.withIndex()) {
            val x = (spotX[spots[0]] shr 4) * 16 + 8
            val z = (spotZ[spots[0]] shr 4) * 16 + 8
            for (spot in spots) chunkOf[spot] = chunk
            val nearest = spots.filter { spotFrequency[it] > 0 }
                .minByOrNull { (spotX[it] - x) * (spotX[it] - x) + (spotZ[it] - z) * (spotZ[it] - z) } ?: continue
            candidates[size++] = nearest
        }
        standable = candidates.copyOf(size)
        unsearchedVersion = -1
    }
}
