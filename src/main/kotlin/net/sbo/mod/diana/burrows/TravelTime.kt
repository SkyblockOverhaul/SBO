package net.sbo.mod.diana.burrows

import net.sbo.mod.SBO
import net.sbo.mod.diana.DianaState
import net.sbo.mod.settings.categories.Warps
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.events.DianaEvents
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.events.impl.diana.BurrowDugEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.waypoint.AdditionalHubWarps
import net.sbo.mod.utils.waypoint.WarpPoint
import net.sbo.mod.utils.waypoint.WaypointKind.DIANA_RARE_MOB
import net.sbo.mod.utils.waypoint.WaypointManager
import net.sbo.mod.utils.waypoint.hubWarpPoint
import java.io.DataInputStream
import java.io.IOException
import java.util.BitSet
import java.util.Locale
import java.util.zip.GZIPInputStream
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sign

/**
 * How long getting to a burrow takes, flying or warping, so the warp key warps only when that is faster.
 *
 * Flying takes [FLY_SECONDS] plus [SECONDS_PER_BLOCK] per block, more over ground higher than the way (it is flown
 * around or over) and over tree tops (they hide the burrow and stop teleports), from the Hub's top blocks in
 * [SURFACE_RESOURCE]. A warp takes as long as flying from where it lands, plus its own cost.
 *
 * How long flying takes this player and what each warp costs them are learned from their trips between digs: each
 * trip moves them a small step towards what it took. They end up at the player's usual trip, a slow trip now and then
 * doesn't pull them away, and they follow when the player gets faster or slower. /sbotravel shows them.
 */
@SboModule
object TravelTime {
    /** Ints min x, min z, size x, size z, then per block (x first) the top y (0 unknown), then a tree top bit each. */
    private const val SURFACE_RESOURCE = "/assets/sbo/diana/hub_surface.bin.gz"
    private const val FLY_SECONDS = 1.02
    private const val SECONDS_PER_BLOCK = 0.0061
    /** Ground more than this above the straight way, from eye to eye. */
    private const val HIGH_GROUND = 8.5
    private const val HIGH_GROUND_SECONDS_PER_BLOCK = 0.0075
    /** For a way over tree tops all along. */
    private const val TREE_TOPS_SECONDS = 0.38
    private const val STEP_BLOCKS = 2.0

    /** Measured over flying from where the warp lands, other warps cost [OTHER_WARP_SECONDS] until they are learned. */
    private val DEFAULT_WARP_SECONDS = mapOf("hub" to 0.43, "castle" to 0.79, "wizard" to 1.43)
    private const val OTHER_WARP_SECONDS = 1.0
    /** A warp costs at most this, so far burrows still get warps and the cost can come down again. */
    private const val MAX_WARP_SECONDS = 2.5
    private const val WARP_STEP = 0.05
    private const val FLY_SCALE_STEP = 0.02
    private const val MIN_FLY_SCALE = 0.5
    private const val MAX_FLY_SCALE = 3.0
    /** On shorter trips the start and the aim take most of the time, they say little about flying. */
    private const val MIN_LEARN_BLOCKS = 40.0
    /** Close enough to dig the burrow. */
    private const val ARRIVED_DISTANCE = 5.5
    /** 20 seconds, a longer trip isn't learned from. */
    private const val MAX_TICKS = 400
    /** A jump farther than this in one tick to within [ON_WARP] blocks of a warp is that warp. */
    private const val WARP_JUMP = 15.0
    private const val ON_WARP = 2.5
    /** A trip that comes this close to a rare mob is a detour to fight it, also a lootshare. */
    private const val RARE_MOB_DISTANCE = 20.0

    private class Surface(val minX: Int, val minZ: Int, val sizeX: Int, val sizeZ: Int, val topY: ByteArray, val treeTops: BitSet)

    // JVM class initialization defers decompression until the first route and publishes the result once.
    private object SurfaceHolder {
        @JvmField val surface = loadSurface()
    }

    // The trip since the last dig: where it started, the player's position every tick since and the warp it landed on
    private var tripFrom: SboVec? = null
    private var tripStartNanos = 0L
    private val tickNanos = LongArray(MAX_TICKS)
    private val tickX = DoubleArray(MAX_TICKS)
    private val tickY = DoubleArray(MAX_TICKS)
    private val tickZ = DoubleArray(MAX_TICKS)
    private var ticks = 0
    private var landedOn: WarpPoint? = null
    private var landedTick = 0

    fun init() {
        Register.onTick { recordTick() }
        Register.command("sbotravel") { args ->
            val data = DataManager.sboData
            if (args.firstOrNull().equals("reset", ignoreCase = true)) {
                data.travelFlyScale = 1.0
                data.travelWarpSeconds.clear()
                Chat.chat("§6[SBO] §eTravel times reset to the defaults.")
                return@command
            }
            val warps = (DEFAULT_WARP_SECONDS.keys + data.travelWarpSeconds.keys).joinToString(" ") {
                "§b$it §f${"%.2f".format(Locale.ROOT, warpCost(it))}s"
            }
            Chat.chat("§6[SBO] §eFlying takes you §f${"%.2f".format(Locale.ROOT, data.travelFlyScale)}x §ethe default time. Warps cost over flying from where they land: $warps §7(/sbotravel reset)")
        }
    }

    /** How long flying from [from] to the burrow at [to] takes. */
    fun flySeconds(from: SboVec, to: SboVec): Double = defaultFlySeconds(from, to) * DataManager.sboData.travelFlyScale

    /** How long getting to the burrow at [to] takes with the fastest warp, [Double.MAX_VALUE] without warps. */
    fun warpSeconds(to: SboVec, warps: List<WarpPoint> = WaypointManager.allowedWarps()): Double = warps.minOfOrNull { warpSeconds(it, to) } ?: Double.MAX_VALUE

    /** The warp that gets from [from] to the burrow at [to] fastest if that is faster than flying, otherwise null. */
    fun fasterWarp(from: SboVec, to: SboVec): WarpPoint? {
        var fastest: WarpPoint? = null
        var fastestSeconds = flySeconds(from, to)
        for (warp in WaypointManager.allowedWarps()) {
            // Like the distance check, Don't Warp If Burrow Close also skips warps that land within 60 blocks
            if (Warps.dontWarpIfBurrowClose && (if (Warps.ignoreYLevel) from.distanceToIgnoringY(warp.pos) else from.distanceTo(warp.pos)) <= 60) continue
            val seconds = warpSeconds(warp, to)
            if (seconds < fastestSeconds) {
                fastest = warp
                fastestSeconds = seconds
            }
        }
        return fastest
    }

    private fun warpSeconds(warp: WarpPoint, to: SboVec): Double = warpCost(warp.commandName) + flySeconds(warp.pos, to)

    private fun warpCost(name: String): Double =
        DataManager.sboData.travelWarpSeconds[name] ?: DEFAULT_WARP_SECONDS[name] ?: OTHER_WARP_SECONDS

    /** How long flying from [from] to [to] takes at the default speed. */
    internal fun defaultFlySeconds(from: SboVec, to: SboVec): Double {
        val dx = to.x - from.x
        val dy = to.y - from.y
        val dz = to.z - from.z
        val blocks = hypot(dx, dz)
        val seconds = FLY_SECONDS + SECONDS_PER_BLOCK * blocks
        val surface = SurfaceHolder.surface ?: return seconds

        val steps = max(2, (blocks / STEP_BLOCKS).toInt())
        var known = 0
        var high = 0
        var trees = 0
        for (step in 1..<steps) {
            val part = step.toDouble() / steps
            val x = floor(from.x + dx * part).toInt() - surface.minX
            val z = floor(from.z + dz * part).toInt() - surface.minZ
            if (x !in 0..<surface.sizeX || z !in 0..<surface.sizeZ) continue
            val index = z * surface.sizeX + x
            val topY = surface.topY[index].toInt() and 0xFF
            if (topY == 0) continue
            known++
            if (surface.treeTops[index]) trees++
            if (topY > from.y + dy * part + HIGH_GROUND) high++
        }
        val treeShare = if (known > 0) trees.toDouble() / known else 0.0
        return seconds + HIGH_GROUND_SECONDS_PER_BLOCK * high * STEP_BLOCKS + TREE_TOPS_SECONDS * treeShare
    }

    private fun recordTick() {
        if (tripFrom == null) return
        val pos = Player.getLastPosition()
        if (
            ticks == MAX_TICKS || !World.isInHub() || !DianaState.hasSpade ||
            WaypointManager.getWaypointsOfKind(DIANA_RARE_MOB).any { it.pos.distanceTo(pos) <= RARE_MOB_DISTANCE }
        ) {
            tripFrom = null
            return
        }
        if (ticks > 0 && hypot(pos.x - tickX[ticks - 1], pos.z - tickZ[ticks - 1]) > WARP_JUMP) {
            (listOf(hubWarpPoint) + AdditionalHubWarps.entries.map { it.warpPoint }).firstOrNull { it.pos.distanceTo(pos) <= ON_WARP }?.let {
                landedOn = it
                landedTick = ticks
            }
        }
        tickNanos[ticks] = System.nanoTime()
        tickX[ticks] = pos.x
        tickY[ticks] = pos.y
        tickZ[ticks] = pos.z
        ticks++
    }

    @SboEvent
    fun onBurrowDug(event: BurrowDugEvent) {
        val now = System.nanoTime()
        val dug = DianaEvents.confirmedDigBlock(now)
        if (dug != null) tripFrom?.let { learn(it, dug) }
        // After the last burrow of a chain the spade is used to find the next one, that isn't a trip
        tripFrom = dug?.takeIf { event.currentBurrow < event.maxBurrow && World.isInHub() }
        tripStartNanos = now
        ticks = 0
        landedOn = null
    }

    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) = cancelTrip()

    internal fun cancelTrip() {
        tripFrom = null
    }

    private fun learn(from: SboVec, to: SboVec) {
        val arrived = (0..<ticks).firstOrNull {
            hypot(hypot(tickX[it] - to.x - 0.5, tickZ[it] - to.z - 0.5), tickY[it] - to.y - 1) <= ARRIVED_DISTANCE
        } ?: return
        val seconds = (tickNanos[arrived] - tripStartNanos) / 1e9
        val data = DataManager.sboData
        val warp = landedOn?.takeIf { landedTick <= arrived }
        if (warp != null) {
            val name = warp.commandName
            val cost = warpCost(name)
            data.travelWarpSeconds[name] = (cost + WARP_STEP * sign(seconds - flySeconds(warp.pos, to) - cost)).coerceIn(0.0, MAX_WARP_SECONDS)
        } else if (from.distanceToIgnoringY(to) >= MIN_LEARN_BLOCKS) {
            val scale = data.travelFlyScale
            data.travelFlyScale = (scale + FLY_SCALE_STEP * sign(seconds / defaultFlySeconds(from, to) - scale)).coerceIn(MIN_FLY_SCALE, MAX_FLY_SCALE)
        }
    }

    private fun loadSurface(): Surface? = try {
        val stream = TravelTime::class.java.getResourceAsStream(SURFACE_RESOURCE)
        if (stream == null) {
            SBO.logger.warn("Travel Time: $SURFACE_RESOURCE is missing")
            null
        } else {
            DataInputStream(GZIPInputStream(stream).buffered()).use { input ->
                val minX = input.readInt()
                val minZ = input.readInt()
                val sizeX = input.readInt()
                val sizeZ = input.readInt()
                val topY = ByteArray(sizeX * sizeZ).also(input::readFully)
                val treeTops = BitSet.valueOf(ByteArray((topY.size + 7) / 8).also(input::readFully))
                Surface(minX, minZ, sizeX, sizeZ, topY, treeTops)
            }
        }
    } catch (e: IOException) {
        SBO.logger.warn("Travel Time: couldn't read $SURFACE_RESOURCE", e)
        null
    }
}
