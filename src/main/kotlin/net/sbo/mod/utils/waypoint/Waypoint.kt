package net.sbo.mod.utils.waypoint

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.locale.Language
import net.minecraft.util.FormattedCharSequence
import net.minecraft.network.chat.Component
import net.minecraft.world.phys.Vec3
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.RareMob
import net.sbo.mod.diana.burrows.BurrowDetector
import net.sbo.mod.diana.burrows.ChainTracker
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
 * @param text The text to display on the waypoint.
 * @param x The x-coordinate of the waypoint.
 * @param y The y-coordinate of the waypoint.
 * @param z The z-coordinate of the waypoint.
 * @param type The type of the waypoint for customization.
 * @param ttl The time to live for the waypoint in seconds (0 for infinite).
 * @param line Whether to draw a line to the waypoint.
 * @param rareMobType The type of the rare mob, null if this not a rare mob waypoint.
 * @param rareMobSentBy The name of the player that sent or owns the rare mob, null if this not a rare mob waypoint or if the player is unknown.
 */
class Waypoint(
    text: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val type: String,
    val ttl: Long = 1800,
    var line: Boolean = false,
    val rareMobType: RareMob? = null,
    val rareMobSentBy: String? = null
) {
    var text: String = text
        set(value) {
            val wasStart = field == "Start"
            if (type == "burrow" && wasStart != (value == "Start")) ChainTracker.invalidateChainEnds()
            field = value
        }
    var pos: SboVec = SboVec(this.x, this.y, this.z)
        set(value) {
            if (type == "burrow" || type == "arrow" || type == "guess") ChainTracker.invalidateChainEnds()
            field = value
        }
    var hidden: Boolean = false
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
    private var distanceText: String = ""
    private var formattedText: String = ""
        set(value) {
            if (field == value) return

            field = value
            hasText = value.isNotEmpty()
            visualTextDirty = true
        }
    // Font.width may lazily bake and upload glyphs, so visual text is prepared
    // lazily on the render thread rather than while formatting hidden waypoints.
    private var textWidth = 0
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

    private var visualOrderText = FormattedCharSequence.EMPTY
    private var visualTextLanguage: Language? = null
    private var measuredFontGeneration = -1

    private var secondaryTextSource: String? = null
    private var secondaryTextWidth = 0
    private var secondaryVisualOrderText: FormattedCharSequence? = null
    private var secondaryVisualTextDirty = false

    fun hasStrongerStateThan(other: Waypoint): Boolean =
        this.timesDug > other.timesDug || this.userInteractedWith && !other.userInteractedWith

    fun carryOverState(other: Waypoint) {
        if (text != "Start") {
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

    private fun setDistanceText() {
        val dist = distanceToPlayer.roundToInt()
        val showDistance = Burrows.showDistanceCutoff <= 0 || dist > Burrows.showDistanceCutoff

        distanceText = if (showDistance) {
            if (Burrows.lookAlike) "§e${dist}m" else " §b[${dist}m]"
        } else {
            ""
        }
    }

    private fun getWaypointDistanceText(): String = if (Burrows.lookAlike) "" else distanceText

    private fun updateSecondaryDistanceText(show: Boolean) {
        val newText = if (show && Burrows.lookAlike && distanceText.isNotEmpty()) {
            distanceText.trim()
        } else {
            null
        }

        if (newText == secondaryTextSource) return

        secondaryTextSource = newText

        if (newText == null) {
            secondaryTextWidth = 0
            secondaryVisualOrderText = null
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
            visualOrderText = Component.nullToEmpty(formattedText).visualOrderText
            textWidth = mc.font.width(visualOrderText)
            visualTextDirty = false
        }

        val secondarySource = secondaryTextSource
        if (secondarySource != null && (secondaryVisualTextDirty || refreshLabels)) {
            val visualOrderText = Component.nullToEmpty(secondarySource).visualOrderText

            secondaryVisualOrderText = visualOrderText
            secondaryTextWidth = mc.font.width(visualOrderText)
            secondaryVisualTextDirty = false
        }

        if (refreshLabels) {
            visualTextLanguage = language
            measuredFontGeneration = generation
        }
    }

    private fun setWarpText() {
        val showTimesDug = Burrows.showTimesDug && this.type == "burrow" && this.text != "Start" && this.text != "Guess"
        val timesDug = this.timesDug
        val dist = Burrows.showDistanceCutoff == 0 || distanceToPlayer < Burrows.showDistanceCutoff
        // A treasure burrow that ends its chain is dug out with one click
        val digsNeeded = if (this.text == "Treasure" && isChainEnd()) 1 else 2
        val timesDugText = if (showTimesDug && dist) " §7[§" + (if (timesDug >= 1) "6" else "e") + timesDug + "§7/§a$digsNeeded§7]" else ""

        val waypointDistanceText = getWaypointDistanceText()
        val chainStepText = getChainStepText()
        val name = "${this.text}${getChanceText()}"

        if (isClosest && !hidden) {
            val closest = when {
                this.type == "rareMob" -> WaypointManager.getFinalClosestWarpToFixedTarget(this.pos)
                else -> WaypointManager.guessWarp
            }

            this.formattedText = closest?.let {
                "$name§7 (warp ${it.commandName})$waypointDistanceText$chainStepText$timesDugText"
            } ?: "$name$waypointDistanceText$chainStepText$timesDugText"

            val title = Warps.showTitleWhenWarpAvailable
            if (title && closest != null && World.isInHub() && DianaState.hasSpade) {
                val warpName = closest.label

                val text = "§" + (if (this.type == "rareMob") "d" else "b") + "Warp §e$warpName${if (Burrows.lookAlike) " §b[${distanceToPlayer.roundToInt()}m]" else distanceText}"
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
            this.formattedText = "$name$waypointDistanceText$chainStepText$timesDugText"
        }
    }

    /** How likely an arrow guess is the burrow when its arrow can point at more than one block, like " 62%". */
    private fun getChanceText(): String {
        if (this.type != "arrow") return ""
        val chance = ArrowGuessBurrow.chanceAt(this.pos) ?: return ""
        return " $chance%"
    }

    /** Which burrow of the chain a spade or arrow guess is, like " (3/10)", on the main line with and without Look Alike. */
    private fun getChainStepText(): String {
        if (!Burrows.showChainStep || this.type != "guess" && this.type != "arrow") return ""
        val step = ChainTracker.stepAt(this) ?: return ""
        return " §7${step.step}/${step.max}"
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
        if (Burrows.highlightChainEnds && (this.type == "guess" || this.type == "arrow" || this.type == "burrow") && isChainEnd()) {
            return Burrows.ChainEndColor
        }
        return when (this.type) {
            "guess", "arrow" -> if (isClosest) Burrows.ClosestGuessColor else Burrows.OtherGuessColor
            "burrow" -> when (this.text) {
                "Guess" -> if (isClosest) Burrows.ClosestGuessColor else Burrows.OtherGuessColor
                "Start" -> Burrows.StartColor
                "Mob" -> Burrows.MobColor
                "Treasure" -> Burrows.TreasureColor
                else -> 0xFFFFFF
            }
            "rareMob" -> RareMobs.RareMobColor
            "world" -> ChatSettings.OtherWaypointColor
            "subGuess" -> Burrows.SubGuessColor
            "spadeSpot" -> Burrows.LookForMaxChainsColor
            else -> 0xFFFFFF
        }
    }

    fun format(rareMobWaypoints: List<Waypoint>) {
        computeDistanceToPlayer()

        this.dynamicOpacity = if (Burrows.dynamicWaypointOpacity) updateDynamicOpacity() else (Burrows.waypointOpacity / 100.0).toFloat().coerceIn(0.2f, 1.0f)

        setDistanceText()

        when (this.type) {
            "guess", "arrow", "burrow", "spadeSpot" -> {
                if (isClosest && !rareMobWaypoints.isEmpty()) isClosest = false
                this.line = Burrows.guessAndBurrowLine && isClosest

                setWarpText()
            }

            "rareMob" -> {
                val newest = rareMobWaypoints.last() == this

                if (newest) isClosest = true
                this.line = newest && Burrows.inqLine && this.distanceToPlayer >= 8.0

                if (newest) {
                    setWarpText()
                } else {
                    this.formattedText = "$text${getWaypointDistanceText()}"
                }
            }

            "world" -> {
                this.line = false
                this.formattedText = "$text${getWaypointDistanceText()}"
            }

            "subGuess", "debug" -> {
                this.line = false
                this.formattedText = text
            }

            else -> {
                this.line = false
                this.formattedText = "$text${getWaypointDistanceText()}"
            }
        }

        updateSecondaryDistanceText(this.type != "subGuess" && this.type != "debug")

        formatted = true
    }

    fun isOlderThan(duration: Duration): Boolean = this.creationNs + duration.toNanos() < System.nanoTime()

    private fun getOpenFaces(geometry: RenderUtils3D.WaypointGeometryBatch): List<List<Vec3>>? {
        if (!Burrows.avoidDeadMobHitbox) return null
        if (type != "burrow" && type != "guess" && type != "arrow") return null
        return geometry.openFaces(pos)
    }

    internal fun render(context: LevelRenderContext, geometry: RenderUtils3D.WaypointGeometryBatch) {
        if (!this.formatted || this.hidden) return

        val textOpacity = if (hasText && Burrows.waypointText) Burrows.waypointTextOpacity else 0
        if (textOpacity > 0) updateVisualText()

        RenderUtils3D.renderWaypoint(
            context,
            geometry,
            textOpacity > 0,
            this.textWidth,
            visualOrderText,
            this.secondaryTextWidth,
            secondaryVisualOrderText,
            this.pos,
            getColor(),
            (textOpacity / 100.0).toFloat(),
            this.dynamicOpacity,
            this.line,
            Burrows.dianaLineWidth.toFloat(),
            if (type == "subGuess") false else Burrows.showBeaconBeam,
            getOpenFaces(geometry)
        )
    }
}
