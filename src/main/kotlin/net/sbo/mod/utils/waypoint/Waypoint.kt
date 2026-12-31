package net.sbo.mod.utils.waypoint

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.locale.Language
import net.sbo.mod.utils.render.WaypointLabel
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.RareMob
import net.sbo.mod.diana.burrows.BurrowDetector
import net.sbo.mod.diana.burrows.ChainTracker
import net.sbo.mod.diana.burrows.BurrowType
import net.sbo.mod.diana.guesses.ArrowGuessBurrow
import net.sbo.mod.settings.categories.Burrows
import net.sbo.mod.settings.categories.Warps
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.render.FontMetrics
import net.sbo.mod.utils.render.RenderUtils3D
import java.time.Duration
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlin.math.sqrt
import net.sbo.mod.diana.DianaState
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.settings.categories.ChatSettings
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.utils.waypoint.WaypointKind.ARROW_GUESS
import net.sbo.mod.utils.waypoint.WaypointKind.ARROW_SUB_GUESS
import net.sbo.mod.utils.waypoint.WaypointKind.OTHER_CHAT_COORDINATES
import net.sbo.mod.utils.waypoint.WaypointKind.DEBUG_WAYPOINT
import net.sbo.mod.utils.waypoint.WaypointKind.DIANA_RARE_MOB
import net.sbo.mod.utils.waypoint.WaypointKind.KNOWN_BURROW
import net.sbo.mod.utils.waypoint.WaypointKind.SPADE_GUESS
import net.sbo.mod.utils.waypoint.WaypointKind.SPADE_SPOT

private const val MIN_OPACITY = 0.2f
private const val MAX_OPACITY = 1.0f
private const val FADE_START_DISTANCE = 4.5
private const val FADE_END_DISTANCE = 100.0

internal fun calculateDynamicOpacity(distance: Double): Float = when {
    !distance.isFinite() -> MAX_OPACITY
    Burrows.lookAlike -> (0.1f + 0.005f * (distance * distance).toFloat()).coerceIn(MIN_OPACITY, MAX_OPACITY)
    distance <= FADE_START_DISTANCE -> MIN_OPACITY
    distance >= FADE_END_DISTANCE -> MAX_OPACITY
    else -> MIN_OPACITY + (MAX_OPACITY - MIN_OPACITY) * ((distance - FADE_START_DISTANCE) / (FADE_END_DISTANCE - FADE_START_DISTANCE)).toFloat()
}

/**
 * @class Waypoint
 * @description A class to create waypoints in the game.
 * @param label The text to display on the waypoint.
 * @param x The x-coordinate of the waypoint.
 * @param y The y-coordinate of the waypoint.
 * @param z The z-coordinate of the waypoint.
 * @param kind The kind of the waypoint for customization.
 * @param ttl The time to live for the waypoint in seconds (0 for infinite).
 * @param line Whether to draw a line to the waypoint.
 * @param rareMobType The type of the rare mob, null if this not a rare mob waypoint.
 * @param rareMobSentBy The name of the player that sent or owns the rare mob, null if this not a rare mob waypoint or if the player is unknown.
 */
class Waypoint(
    private val label: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val kind: WaypointKind,
    val ttl: Long = 1800,
    var line: Boolean = false,
    val rareMobType: RareMob? = null,
    val rareMobSentBy: String? = null,
    burrowType: BurrowType? = null
) {
    constructor(type: BurrowType, x: Double, y: Double, z: Double) :
        this("", x, y, z, KNOWN_BURROW, burrowType = type)

    init {
        require(kind == KNOWN_BURROW == (burrowType != null))
    }

    var burrowType: BurrowType? = burrowType
        internal set(value) {
            require(kind == KNOWN_BURROW && value != null)
            if (field == BurrowType.START != (value == BurrowType.START)) ChainTracker.invalidateChainEnds()
            field = value
        }

    val text: String get() = burrowType?.displayName ?: label

    var pos: SboVec = SboVec(this.x, this.y, this.z)
        set(value) {
            if (kind.isBurrowTarget) ChainTracker.invalidateChainEnds()
            field = value
        }
    // Keep temporary hiding (invalid arrow blocks) independent of live settings, including after restore.
    var hidden: Boolean = false
        get() = field || hiddenBySetting

    /** Another waypoint must not merge into one that a setting hides, or nothing is shown at that burrow. */
    internal val hiddenBySetting: Boolean
        get() = when (kind) {
            ARROW_GUESS, ARROW_SUB_GUESS -> !Burrows.arrowGuess
            SPADE_GUESS, SPADE_SPOT -> !Burrows.spadeGuess
            KNOWN_BURROW -> !Burrows.closeBurrowDetection
            else -> false
        }

    val creationNs: Long = System.nanoTime()
    internal var dianaChainIds: Set<Int> = emptySet()
        set(value) {
            field = value
            chainEndVersion = -1L
        }
    private var chainEndVersion = -1L
    private var chainEnd = false
    internal var dianaObservationDeadline: Long? = null

    internal fun observationDeadline(): Long =
        dianaObservationDeadline ?: creationNs + TimeUnit.SECONDS.toNanos(ttl)
    private var formatted: Boolean = false
    var distanceToPlayer: Double = 0.0
        private set
    private var labelState: LabelState? = null
    private var distanceText = ""
    private var formattedText: String = ""
        set(value) {
            if (field == value) return

            field = value
            hasText = value.isNotEmpty()
            visualTextDirty = true
        }
    // Font.width may lazily bake and upload glyphs, so visual text is prepared
    // lazily on the render thread rather than while formatting hidden waypoints.
    private val primaryLabel = WaypointLabel()
    private var hasText = text.isNotEmpty()
    private var visualTextDirty = true

    var isClosest = false

    private companion object {
        /** The warp title and subtitle set last, so the next tick knows the title on screen is its own and may replace it. */
        var lastWarpTitle = ""
        var lastWarpSubtitle = ""
    }
    var timesDug = 0
    var userInteractedWith = false
    private var dynamicOpacity = 1.0f
    @JvmField
    var preventInvalidRemoval = false
    var rareMobMissingTicks: Int = 0
    var preventStaleRareMobRemoval = false
    internal var scannedRareMobUuid: UUID? = null

    private var visualTextLanguage: Language? = null
    private var measuredFontGeneration = -1

    private var secondaryTextSource: String? = null
    private var secondaryLabel: WaypointLabel? = null
    private var secondaryVisualTextDirty = false

    fun hasStrongerStateThan(other: Waypoint): Boolean =
        this.timesDug > other.timesDug || this.userInteractedWith && !other.userInteractedWith

    fun carryOverState(other: Waypoint) {
        if (burrowType != BurrowType.START) {
            dianaChainIds += other.dianaChainIds
            if (dianaChainIds.isEmpty()) {
                dianaObservationDeadline = minOf(observationDeadline(), other.observationDeadline())
            }
        }
        val otherTimesDug = other.timesDug

        if (otherTimesDug > this.timesDug) {
            this.timesDug = otherTimesDug
        }

        val otherInteractedWith = other.userInteractedWith

        if (otherInteractedWith && !this.userInteractedWith) {
            this.userInteractedWith = true
        }
    }

    private fun computeDistanceToPlayer() {
        val playerPos = Player.getLastPosition()
        val dx = playerPos.x - this.pos.x
        val dy = playerPos.y - this.pos.y
        val dz = playerPos.z - this.pos.z

        this.distanceToPlayer = sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun updateSecondaryDistanceText(newText: String?) {
        if (newText == secondaryTextSource) return

        secondaryTextSource = newText

        if (newText == null) {
            secondaryLabel = null
            secondaryVisualTextDirty = false
            return
        }

        secondaryVisualTextDirty = true
    }

    private fun updateVisualText() {
        val language = Language.getInstance()
        val generation = FontMetrics.generation
        val refreshLabels = language !== visualTextLanguage || generation != measuredFontGeneration
        if (visualTextDirty || refreshLabels) {
            primaryLabel.update(formattedText)
            visualTextDirty = false
        }

        val secondarySource = secondaryTextSource
        if (secondarySource != null && (secondaryVisualTextDirty || refreshLabels)) {
            val label = secondaryLabel ?: WaypointLabel().also { secondaryLabel = it }
            label.update(secondarySource)
            secondaryVisualTextDirty = false
        }

        if (refreshLabels) {
            visualTextLanguage = language
            measuredFontGeneration = generation
        }
    }

    // Keep formatting here so every input to both lines participates in the cache comparison.
    private data class LabelState(
        val text: String,
        val meters: Int,
        val lookAlike: Boolean,
        val command: String?,
        val step: Int?,
        val maxStep: Int,
        val digs: Int,
        val needed: Int,
        val chance: Int?
    ) {
        fun distanceText(): String = when {
            meters < 0 -> ""
            lookAlike -> "§e${meters}m"
            else -> " §b[${meters}m]"
        }

        fun label(distanceText: String): String {
            val distance = if (lookAlike) "" else distanceText
            val name = if (chance == null) text else "$text $chance%"
            if (command == null && step == null && needed == 0) return if (distance.isEmpty()) name else name + distance
            val warp = if (command == null) "" else "§7 (warp $command)"
            val chain = if (step == null) "" else " §7$step/$maxStep"
            val counter = if (needed == 0) "" else " §7[§${if (digs >= 1) "6" else "e"}$digs§7/§a$needed§7]"
            return "$name$warp$distance$chain$counter"
        }
    }

    private fun updateLabel(command: String? = null, step: ChainTracker.Step? = null, needed: Int = 0) {
        val meters = distanceToPlayer.roundToInt()
        val cutoff = Burrows.showDistanceCutoff
        val state = LabelState(
            text = text,
            meters = if (cutoff > 0 && meters <= cutoff) -1 else meters,
            lookAlike = Burrows.lookAlike,
            command = command,
            step = step?.step,
            maxStep = step?.max ?: 0,
            digs = if (needed == 0) 0 else timesDug,
            needed = needed,
            chance = if (kind == ARROW_GUESS) ArrowGuessBurrow.chanceAt(pos) else null
        )
        if (state == labelState) return
        labelState = state
        distanceText = state.distanceText()
        formattedText = state.label(distanceText)
        updateSecondaryDistanceText(if (state.lookAlike && state.meters >= 0) distanceText else null)
    }

    private fun setWarpText() {
        val showDigs = kind == KNOWN_BURROW && Burrows.showTimesDug && burrowType != BurrowType.START && burrowType != BurrowType.UNKNOWN &&
            (Burrows.showDistanceCutoff == 0 || distanceToPlayer < Burrows.showDistanceCutoff)
        val needed = when {
            !showDigs -> 0
            burrowType == BurrowType.TREASURE && isChainEnd() -> 1
            else -> 2
        }
        val step = if (Burrows.showChainStep && (kind == SPADE_GUESS || kind == ARROW_GUESS)) ChainTracker.stepAt(this) else null
        if (isClosest && !hidden) {
            val closest = when {
                this.kind == DIANA_RARE_MOB -> WaypointManager.getFinalClosestWarpToFixedTarget(this.pos)
                else -> WaypointManager.guessWarp
            }
            updateLabel(closest?.commandName, step, needed)

            // The title lasts one tick, even if the waypoint label hasn't changed.
            val title = Warps.showTitleWhenWarpAvailable
            if (title && closest != null && World.isInHub() && DianaState.hasSpade) {
                val warpName = closest.label

                val text = "§" + (if (this.kind == DIANA_RARE_MOB) "d" else "b") + "Warp §e$warpName${if (Burrows.lookAlike) " §b[${distanceToPlayer.roundToInt()}m]" else distanceText}"
                val asSubtitle = Warps.warpTitleAsSubtitle
                val title = if (asSubtitle) "" else text
                val subtitle = if (asSubtitle) text else ""

                // Another title (Use Spade, rare mob, drops, Hypixel) is showing: wait until it is gone, so the warp text is not mixed into it.
                // A title we set ourselves last tick, an empty one, or one whose time ran out is overwritten, which resets its times to 1 tick every tick.
                // A times packet arriving while a title shows (Hypixel) changes its time: with a stay of 0 the title is left with time 0 but is never cleared,
                // so it counted as "showing" forever and the warp title never came back; with a long fade in it stayed almost invisible.
                val currentTitle = mc.gui.hud.title?.string.orEmpty()
                val currentSubtitle = mc.gui.hud.subtitle?.string.orEmpty()
                val isEmpty = currentTitle.isEmpty() && currentSubtitle.isEmpty()
                val isOurs = currentTitle == lastWarpTitle && currentSubtitle == lastWarpSubtitle
                val titleBusy = mc.gui.hud.title != null && mc.gui.hud.titleTime > 0 && !isEmpty && !isOurs &&
                    currentTitle != BurrowDetector.yieldingSpadeTitle

                if (!titleBusy) {
                    Chat.showTitle(title, subtitle, 0, 1, 0) // 1 tick because next tick this will be called again
                    lastWarpTitle = title
                    lastWarpSubtitle = subtitle
                }
            }
        } else {
            updateLabel(step = step, needed = needed)
        }
    }

    private fun updateDynamicOpacity(): Float =
        calculateDynamicOpacity(distanceToPlayer)

    internal fun isChainEnd(): Boolean {
        if (chainEndVersion != ChainTracker.chainEndVersion) {
            chainEnd = ChainTracker.isChainEnd(this)
            chainEndVersion = ChainTracker.chainEndVersion
        }
        return chainEnd
    }

    private fun getColor(): Int {
        if (Burrows.highlightChainEnds && kind.isBurrowTarget && isChainEnd()) {
            return Burrows.ChainEndColor
        }
        return when (this.kind) {
            SPADE_GUESS, ARROW_GUESS -> if (isClosest) Burrows.ClosestGuessColor else Burrows.OtherGuessColor
            KNOWN_BURROW -> when (requireNotNull(burrowType)) {
                BurrowType.UNKNOWN -> if (isClosest) Burrows.ClosestGuessColor else Burrows.OtherGuessColor
                BurrowType.START -> Burrows.StartColor
                BurrowType.MOB -> Burrows.MobColor
                BurrowType.TREASURE -> Burrows.TreasureColor
            }
            DIANA_RARE_MOB -> RareMobs.RareMobColor
            OTHER_CHAT_COORDINATES -> ChatSettings.OtherWaypointColor
            ARROW_SUB_GUESS -> Burrows.SubGuessColor
            SPADE_SPOT -> Burrows.LookForMaxChainsColor
            DEBUG_WAYPOINT -> 0xFFFFFF
        }
    }

    fun format(rareMobWaypoints: List<Waypoint>) {
        computeDistanceToPlayer()

        this.dynamicOpacity = if (Burrows.dynamicWaypointOpacity) updateDynamicOpacity() else (Burrows.waypointOpacity / 100.0).toFloat().coerceIn(0.2f, 1.0f)

        when (kind) {
            ARROW_SUB_GUESS, DEBUG_WAYPOINT -> {
                line = false
                formattedText = text
            }

            SPADE_GUESS, ARROW_GUESS, KNOWN_BURROW, SPADE_SPOT -> {
                if (isClosest && !rareMobWaypoints.isEmpty()) isClosest = false
                this.line = Burrows.guessAndBurrowLine && isClosest

                setWarpText()
            }

            DIANA_RARE_MOB -> {
                val newest = rareMobWaypoints.last() == this

                if (newest) isClosest = true
                this.line = newest && Burrows.inqLine && this.distanceToPlayer >= 8.0

                if (newest) {
                    setWarpText()
                } else {
                    updateLabel()
                }
            }

            OTHER_CHAT_COORDINATES -> {
                this.line = false
                updateLabel()
            }
        }

        formatted = true
    }

    fun isOlderThan(duration: Duration): Boolean = this.creationNs + duration.toNanos() < System.nanoTime()

    internal fun render(context: LevelRenderContext, geometry: RenderUtils3D.WaypointGeometryBatch) {
        if (!this.formatted || this.hidden) return

        val visibility = geometry.visibility
        // Open faces include a screen-space outline that can extend outside the block.
        val faces = if (Burrows.avoidDeadMobHitbox && kind.isBurrowTarget) {
            geometry.openFaces(pos)
        } else null
        val block = faces != null || visibility?.block(pos) != false
        val beam = kind != ARROW_SUB_GUESS && Burrows.showBeaconBeam && visibility?.beam(pos) != false
        val showText = hasText && Burrows.waypointText && (kind != ARROW_SUB_GUESS || Burrows.showTextOnSubGuess)
        val textOpacity = if (showText) Burrows.waypointTextOpacity else 0
        if (!block && !beam && !line && textOpacity <= 0) return
        if (textOpacity > 0) updateVisualText()

        RenderUtils3D.renderWaypoint(
            context, geometry, block, if (textOpacity > 0) primaryLabel else null, secondaryLabel,
            pos, getColor(), textOpacity / 100f, dynamicOpacity, line,
            if (line) Burrows.dianaLineWidth.toFloat() else 0f, beam, faces
        )
    }
}
