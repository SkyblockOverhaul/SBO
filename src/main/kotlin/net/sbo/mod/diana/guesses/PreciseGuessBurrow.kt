package net.sbo.mod.diana.guesses

import net.minecraft.core.particles.ParticleTypes
import net.sbo.mod.SBOKotlin
import net.sbo.mod.diana.burrows.BurrowDetector
import net.sbo.mod.diana.burrows.BurrowParticleClock
import net.sbo.mod.diana.burrows.ChainTracker
import net.sbo.mod.diana.burrows.ExpiredChains
import net.sbo.mod.settings.categories.Burrows
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.PlayerInteractEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import net.sbo.mod.utils.events.impl.packets.ParticleReceiveEvent
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.game.ItemLookup
import net.sbo.mod.utils.game.isDianaSpade
import net.sbo.mod.utils.math.PolynomialFitter
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.math.SboVec.Companion.toSboVec
import net.sbo.mod.utils.waypoint.Waypoint
import net.sbo.mod.utils.waypoint.WaypointManager
import java.util.concurrent.TimeUnit
import kotlin.math.*

/**
 * Guesses the burrow the spade points at from its dripping lava trail, see [SpadeCurve]. Measured in game this gives the
 * exact block from 2 particles (0.2 seconds after using the spade).
 *
 * Full trails (10+ particles) only use the cubic fit when no block fits the curve exactly. The curve guess is kept
 * otherwise, the cubic fit can end on a burrow next to the one the spade points at.
 *
 * A spade guess that stays within [BurrowParticleClock.SHOWN_RANGE] of where the spade's particles showed for
 * [NO_PARTICLE_TICKS] ticks with no burrow found at it (its particles would show there) is removed, like arrow guesses.
 * Only with Close Burrow Detection, without it no burrow is ever found from its particles.
 */
object PreciseGuessBurrow {
    private val particleLocations = mutableListOf<SboVec>()
    private var lastLavaParticle: Long = 0
    private var lastPointTime: Long = 0

    private var lastGuessTime: Long = 0
    /** The look when the spade was used and the one sent in the tick before. */
    private var throwLooks = emptyList<SboVec>()
    private var sentLook: SboVec? = null
    private var throwEye: SboVec? = null
    private var curve: SpadeCurve? = null
    /** Whether a particle came back for the last spade use, none does when it failed (like without mana). */
    val spadeAnswered: Boolean
        get() = lastLavaParticle > lastGuessTime
    /** The Use Spade title the last spade use took away, till it is answered, see [restoreTitle]. */
    private var titleBeforeUse: String? = null

    /** The guess of the current spade use, moved as more particles come in. */
    private var throwGuess: SboVec? = null
    /** Whether [throwGuess]'s waypoint was made by this spade use, a guess that was already there is left when it moves. */
    private var ownsThrowGuess = false
    /** Whether [throwGuess] fits the curve exactly. */
    private var throwGuessFits = false
    /** The ticks each spade guess was within [BurrowParticleClock.SHOWN_RANGE] of where the spade's particles showed. */
    private val ticksInParticleRange = HashMap<Waypoint, Int>()

    private val SPADE_WINDOW = TimeUnit.MILLISECONDS.toNanos(3000L)
    /** Particles come every 0.1 seconds, a particle much later is from another spade use the game did not report. */
    private val POINT_GAP = TimeUnit.MILLISECONDS.toNanos(300L)
    /** A spade use with nothing back after this long failed, the first particle comes within ~250 ms at a normal ping. */
    private val NO_ANSWER = TimeUnit.MILLISECONDS.toNanos(1000L)
    /** A second spade use this soon, before the first trail started, still shows the first trail. */
    private val DOUBLE_CLICK = TimeUnit.MILLISECONDS.toNanos(300L)

    private const val FULL_TRAIL = 10
    /** How far the first particle can be off 1 block from the eyes, farther and the server saw you somewhere else. */
    private const val EYE_ERROR = 0.001
    /** A burrow's particles come every 1 to 3 ticks while they show, at most 8 ticks apart. */
    private const val NO_PARTICLE_TICKS = 10

    fun init() {
        Register.onTick(1) {
            sentLook = SBOKotlin.mc.player?.let { lookOf(it.yRot, it.xRot) }
            removeGuessesWithoutParticles()
            restoreTitle()
        }
    }

    /** Shows the Use Spade title again after a failed spade use. An answer that still comes later takes it away. */
    private fun restoreTitle() {
        val title = titleBeforeUse ?: return
        val sinceUse = System.nanoTime() - lastGuessTime
        if (spadeAnswered) {
            if (sinceUse > NO_ANSWER && BurrowDetector.pendingUseSpadeTitle == title) BurrowDetector.pendingUseSpadeTitle = null
            titleBeforeUse = null
        } else if (sinceUse > SPADE_WINDOW) {
            titleBeforeUse = null
        } else if (sinceUse > NO_ANSWER && BurrowDetector.pendingUseSpadeTitle == null) {
            BurrowDetector.pendingUseSpadeTitle = title
        }
    }

    /** Removes the spade guesses that show no burrow particles after [NO_PARTICLE_TICKS] ticks in range of them. */
    private fun removeGuessesWithoutParticles() {
        val guesses = WaypointManager.getWaypointsOfType("guess")
        // Where the server saw you while the particles showed, not where you are: after a teleport they didn't yet
        val shownFrom = if (guesses.isEmpty() || !Burrows.spadeGuess || !Burrows.closeBurrowDetection || !World.isInHub()) null
            else BurrowParticleClock.shownFrom()
        if (shownFrom == null) {
            ticksInParticleRange.clear()
            return
        }
        ticksInParticleRange.keys.retainAll(guesses)
        // A burrow found at a guess replaces it, so a guess still here after NO_PARTICLE_TICKS has no burrow
        val noParticles = guesses.filter { guess ->
            if (guess.pos.distanceTo(shownFrom) > BurrowParticleClock.SHOWN_RANGE) {
                ticksInParticleRange.remove(guess)
                return@filter false
            }
            val ticks = (ticksInParticleRange[guess] ?: 0) + 1
            ticksInParticleRange[guess] = ticks
            ticks >= NO_PARTICLE_TICKS
        }
        // Removed after the filter, it iterates the waypoint list itself
        for (guess in noParticles) {
            WaypointManager.removeWaypoint(guess)
            ticksInParticleRange.remove(guess)
        }
    }

    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) {
        if (!Burrows.spadeGuess) return
        this.particleLocations.clear()
        throwGuess = null
        ownsThrowGuess = false
        curve = null
        titleBeforeUse = null
    }

    @SboEvent
    fun onReceiveParticle(event: ParticleReceiveEvent) {
        val packet = event.packet
        if (!Burrows.spadeGuess || !World.isInHub()) return
        if (packet.particle.type != ParticleTypes.DRIPPING_LAVA || packet.count != 2 || packet.maxSpeed != -0.5f) return
        val currLoc = SboVec(packet.x, packet.y, packet.z)
        val now = System.nanoTime()
        this.lastLavaParticle = now
        if (now - lastGuessTime > SPADE_WINDOW) return
        if (!Burrows.curveSpadeGuess) {
            oldGuess(currLoc)
            return
        }

        if (this.particleLocations.isNotEmpty()) {
            val distToLast = this.particleLocations.last().distanceTo(currLoc)
            if (distToLast > 3 || distToLast == 0.0) return
            if (now - lastPointTime > POINT_GAP) return
        }
        this.particleLocations.add(currLoc)
        lastPointTime = now
        if (this.particleLocations.size < 2) return

        val guess = when {
            particleLocations.size < FULL_TRAIL -> earlyGuess()
            throwGuess == null || !throwGuessFits -> fullTrailGuess()
            else -> null
        } ?: return
        moveGuess(guess)
        if (throwGuessFits) ArrowGuessBurrow.onSpadeGuess(guess)
    }

    @SboEvent
    fun onUseSpade(event: PlayerInteractEvent) {
        if (!Burrows.spadeGuess || !World.isInHub()) return
        val action = event.action
        if (action != "useItem" && action != "useBlock") return
        val player = SBOKotlin.mc.player
        val item = player?.mainHandItem
        if (item?.isEmpty == true) return
        if (item == null) return
        val lookup = ItemLookup(item)
        if (!lookup.isDianaSpade()) return
        val now = System.nanoTime()
        if (now - this.lastLavaParticle < TimeUnit.MILLISECONDS.toNanos(200L)) {
            event.isCanceled = true
            return
        }
        if (Burrows.curveSpadeGuess && this.particleLocations.isEmpty() && now - lastGuessTime < DOUBLE_CLICK) return
        BurrowDetector.pendingUseSpadeTitle?.let { titleBeforeUse = it }
        BurrowDetector.pendingUseSpadeTitle = null
        SpadeGuessOptimizer.onUseSpade()
        this.particleLocations.clear()
        lastGuessTime = now
        throwLooks = listOfNotNull(lookOf(player.yRot, player.xRot), sentLook)
        throwEye = player.eyePosition.toSboVec()
        throwGuess = null
        throwGuessFits = false
        ownsThrowGuess = false
        curve = null
    }

    /** The spade guess from before the curve guess, a cubic fit of the particles, used with [Burrows.curveSpadeGuess] off. */
    private fun oldGuess(currLoc: SboVec) {
        if (this.particleLocations.isEmpty()) {
            this.particleLocations.add(currLoc)
            return
        }

        val distToLast = this.particleLocations.last().distanceTo(currLoc)
        if (distToLast > 3 || distToLast == 0.0) return
        this.particleLocations.add(currLoc)

        val guessPosition = this.guessBurrowLocation() ?: return
        val guess = guessPosition.down(0.5).roundLocationToBlock()
        WaypointManager.addSpadeGuess(guess)
        ChainTracker.onSpadeGuess(guess)
        throwEye?.let { SpadeGuessOptimizer.onSpadeGuess(it, guess) }
    }

    /**
     * Moves the spade guess waypoint of the current spade use to a new block.
     * @param pos The block the burrow is guessed on.
     */
    private fun moveGuess(pos: SboVec) {
        if (pos == throwGuess) return
        if (ownsThrowGuess) throwGuess?.let { WaypointManager.removeWaypointAt(it, "guess") }
        throwGuess = pos
        if (throwGuessFits && !BurrowDetector.hasKnownBurrowAt(pos) && ExpiredChains.take(pos)) {
            ownsThrowGuess = false
            titleBeforeUse = null
            SpadeGuessOptimizer.onUseFailed()
            BurrowDetector.requestSpade("expired")
            return
        }
        val existed = WaypointManager.waypointExists("guess", pos).first
        WaypointManager.addSpadeGuess(pos)
        ownsThrowGuess = !existed && WaypointManager.waypointExists("guess", pos).first
        ChainTracker.onSpadeGuess(pos)
        throwEye?.let { SpadeGuessOptimizer.onSpadeGuess(it, pos) }
    }

    /** Whether a burrow can be on the block: grass with air above (or not loaded yet), and on [BurrowSpots] if it has a list. */
    private fun canHold(block: SboVec) = BurrowSpots.isPossible(block) && ArrowGuessBurrow.isBlockValidNoCache(block)

    /** The look for a rotation, not from the game's sine table since the curve needs it exact. */
    private fun lookOf(yaw: Float, pitch: Float): SboVec {
        val y = Math.toRadians(yaw.toDouble())
        val p = Math.toRadians(pitch.toDouble())
        return SboVec(-sin(y) * cos(p), -sin(p), cos(y) * cos(p))
    }

    /** The looks the server may have used for the spade. */
    private fun looks(): List<SboVec> {
        // The first particle tells the look. When the spade is used on a block, the server uses the rotation from the
        // tick before, which is far off from the client's after turning quickly
        val p0 = particleLocations[0]
        val eye = throwEye
        if (eye != null && abs(p0.distanceTo(eye) - 1.0) < EYE_ERROR) return listOf((p0 - eye).normalize())
        // Not after a teleport the client didn't know of yet
        return throwLooks
    }

    /** The guess for 2 to 9 particles, from the curve. */
    private fun earlyGuess(): SboVec? {
        val known = curve
        val old = throwGuess
        if (known != null && old != null && known.fits(particleLocations, old)) return old

        var best: Pair<SboVec, Double>? = null
        val curves = if (known != null && throwGuessFits) listOf(known) else looks().map { SpadeCurve(particleLocations[0], it) }
        for (tried in curves) {
            val guess = tried.solve(particleLocations, ::canHold) ?: continue
            if (best != null && best.second <= guess.second) continue
            best = guess
            curve = tried
        }
        throwGuessFits = best != null && best.second <= SpadeCurve.MAX_ERROR
        return best?.first
    }

    /** The guess for 10+ particles: the cubic fit's block, or the closest block next to it a burrow can be on. */
    private fun fullTrailGuess(): SboVec? {
        val end = guessBurrowLocation() ?: return null
        val block = end.down(0.5).roundLocationToBlock()
        if (canHold(block)) return block
        var best: SboVec? = null
        for (dx in -1..1) for (dz in -1..1) for (dy in -1..1) {
            val b = block.add(dx, dy, dz)
            if (!canHold(b)) continue
            if (best == null || b.add(0.5, 1.0, 0.5).distanceSq(end) < best.add(0.5, 1.0, 0.5).distanceSq(end)) best = b
        }
        return best ?: block
    }

    private fun guessBurrowLocation(): SboVec? {
        if (this.particleLocations.size < 4) return null
        val fitters = List(3) { PolynomialFitter(3) }

        this.particleLocations.forEachIndexed { index, location ->
            val x = index.toDouble()
            location.toDoubleArray().forEachIndexed { i, value ->
                fitters[i].addPoint(x, value)
            }
        }

        val coefficients = fitters.map { it.fit() }
        val startPointDerivative = SboVec.fromArray(
            coefficients.map { evaluateDerivative(it, 0.0) }
        )

        val pitch = this.getPitchFromDerivative(startPointDerivative)
        val controlPointDistance = sqrt(24 * sin(pitch - PI) + 25)
        val t = 3 * controlPointDistance / startPointDerivative.length()
        val result = coefficients.map { coeff ->
            evaluatePolynomial(coeff, t)
        }
        return SboVec.fromArray(result)
    }

    private fun getPitchFromDerivative(derivative: SboVec): Double {
        val xzLength = sqrt(derivative.x.pow(2) + derivative.z.pow(2))
        val pitchRadians = -atan2(derivative.y, xzLength)

        var guessPitch = pitchRadians
        var windowMin = -PI / 2
        var windowMax = PI / 2

        repeat(100) {
            val resultPitch = atan2(sin(guessPitch) - 0.75, cos(guessPitch))

            if (resultPitch == pitchRadians) {
                return@getPitchFromDerivative guessPitch
            }

            if (resultPitch < pitchRadians) {
                windowMin = guessPitch
            } else {
                windowMax = guessPitch
            }
            guessPitch = (windowMin + windowMax) / 2
        }
        return guessPitch
    }

    private fun evaluatePolynomial(coefficients: List<Double>, t: Double): Double {
        var result = 0.0
        for (coefficient in coefficients.asReversed()) {
            result = result * t + coefficient
        }
        return result
    }

    private fun evaluateDerivative(coefficients: List<Double>, t: Double): Double {
        var result = 0.0
        val derivativeCoefficients = coefficients
            .mapIndexedNotNull { index, coefficient ->
                if (index == 0) null else coefficient * index
            }

        for (coefficient in derivativeCoefficients.asReversed()) {
            result = result * t + coefficient
        }

        return result
    }
}
