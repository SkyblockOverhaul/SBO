package net.sbo.mod.settings.previews

import net.sbo.mod.settings.categories.Burrows
import net.sbo.mod.utils.waypoint.calculateDynamicOpacity
import net.sbo.weaveui.core.dom.ComponentType
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.div
import kotlin.math.atan2
import kotlin.math.hypot

/** Where a waypoint stands in the scene of 150 by 100 px: its center, size and distance in blocks. */
internal class Spot(val x: Float, val y: Float, val size: Float, val distance: Int) {
    val top: Float get() = y - size / 2
}

/** What a waypoint in the preview is. It picks the color, the name and whether times dug can show. */
internal enum class Kind(val label: String, val burrow: Boolean = false) {
    START("Start", burrow = true),
    MOB("Mob", burrow = true),
    TREASURE("Treasure", burrow = true),
    CLOSEST_GUESS("Guess"),
    OTHER_GUESS("Guess"),
    CHAIN_END_GUESS("Guess"),
    SUB_GUESS("Possible"),
}

/** One waypoint of a scene. [step] is its place in the chain for Chain number. */
internal class Mark(val kind: Kind, val spot: Spot, val step: String? = null)

/**
 * The waypoints a preview shows. They stand in steps from the front left to the back right, so the texts above them
 * never cover each other. The first one is the closest, the guess line goes to it.
 */
internal enum class WaypointScene(private vararg val marks: Mark) {
    /** Arrow and spade guesses: the closest guess, a sub guess, another guess and the last one of the chain. */
    GUESSES(
        Mark(Kind.CLOSEST_GUESS, front(28), "3/10"),
        Mark(Kind.SUB_GUESS, Spot(60f, 90f, 7f, 33)),
        Mark(Kind.OTHER_GUESS, middle(64), "1/4"),
        Mark(Kind.CHAIN_END_GUESS, back(118), "10/10"),
    ),

    /** Burrow Detection: a Start, a Mob and a Treasure burrow. */
    BURROWS(Mark(Kind.START, front(9)), Mark(Kind.MOB, middle(37)), Mark(Kind.TREASURE, back(81))),

    /** The look of all waypoints: a burrow close by, the closest guess and the last guess of a chain far away. */
    LOOK(Mark(Kind.TREASURE, front(6)), Mark(Kind.CLOSEST_GUESS, middle(46), "3/10"), Mark(Kind.CHAIN_END_GUESS, back(112), "10/10"));

    val all: List<Mark> get() = marks.asList()
}

/** The front place of a scene, for a waypoint [distance] blocks away. [middle] and [back] are the next steps. */
private fun front(distance: Int) = Spot(35f, 84f, 14f, distance)
private fun middle(distance: Int) = Spot(82f, 68f, 10f, distance)
private fun back(distance: Int) = Spot(126f, 50f, 7f, distance)
private val CROSSHAIR = Spot(58f, 26f, 0f, 0)

/** Every setting the preview shows, compared every refresh. */
private data class WaypointLook(
    val start: Int,
    val mob: Int,
    val treasure: Int,
    val closestGuess: Int,
    val otherGuess: Int,
    val chainEnd: Int?,
    val subGuess: Int?,
    val subGuessText: Boolean,
    val chainStep: Boolean,
    val guessLine: Boolean,
    val lineWidth: Int,
    val optimalOrder: Int?,
    val beam: Boolean,
    val beamDistance: Int,
    val lookAlike: Boolean,
    val opacity: Int?,
    val text: Boolean,
    val textOpacity: Int,
    val textShadow: Boolean,
    val textScale: Float,
    val timesDug: Boolean,
    val distanceCutoff: Int,
)

private fun currentLook(): WaypointLook = WaypointLook(
    start = Burrows.StartColor,
    mob = Burrows.MobColor,
    treasure = Burrows.TreasureColor,
    closestGuess = Burrows.ClosestGuessColor,
    otherGuess = Burrows.OtherGuessColor,
    chainEnd = Burrows.ChainEndColor.takeIf { Burrows.highlightChainEnds },
    subGuess = Burrows.SubGuessColor.takeIf { Burrows.showArrowSubGuesses },
    subGuessText = Burrows.showTextOnSubGuess,
    chainStep = Burrows.showChainStep,
    guessLine = Burrows.waypointLines && Burrows.guessAndBurrowLine,
    lineWidth = Burrows.dianaLineWidth,
    optimalOrder = Burrows.OptimalOrderLineColor.takeIf { Burrows.drawOptimalOrderLines },
    beam = Burrows.showBeaconBeam,
    beamDistance = Burrows.beamDistance,
    lookAlike = Burrows.lookAlike,
    opacity = Burrows.waypointOpacity.takeUnless { Burrows.dynamicWaypointOpacity },
    text = Burrows.waypointText,
    textOpacity = Burrows.waypointTextOpacity,
    textShadow = Burrows.waypointTextShadow,
    textScale = Burrows.waypointTextScale,
    timesDug = Burrows.showTimesDug,
    distanceCutoff = Burrows.showDistanceCutoff,
)

/**
 * Burrow waypoints as they look in game, in the [WaypointScene] of the setting. The texts are built like in
 * Waypoint.setWarpText.
 */
internal val WaypointPreview: ComponentType<WaypointScene> = component<WaypointScene>("WaypointPreview") { scene ->
    val look = useLive(::currentLook)
    val marks = scene.all.filter { it.kind != Kind.SUB_GUESS || look.subGuess != null }
    stage("sp-waypoints", ground = false) {
        div(className = "sp-scene sp-waypoint-scene") {
            val path = marks.filter { it.kind != Kind.SUB_GUESS }
            look.optimalOrder?.let { color -> path.zipWithNext().forEach { (from, to) -> line(from.spot, to.spot, color, look) } }
            val closest = marks.first()
            if (look.guessLine) line(CROSSHAIR, closest.spot, colorOf(closest.kind, look), look, opacity(closest.spot, look))
            marks.forEach { waypoint(it, look) }
            div(className = "sp-crosshair", style = "left: ${CROSSHAIR.x - 2}px; top: ${CROSSHAIR.y - 4}px") { +"+" }
        }
    }
}

/** The color of a [kind] waypoint, picked like Waypoint.getColor. */
private fun colorOf(kind: Kind, look: WaypointLook): Int = when (kind) {
    Kind.START -> look.start
    Kind.MOB -> look.mob
    Kind.TREASURE -> look.treasure
    Kind.CLOSEST_GUESS -> look.closestGuess
    Kind.OTHER_GUESS -> look.otherGuess
    Kind.CHAIN_END_GUESS -> look.chainEnd ?: look.otherGuess
    Kind.SUB_GUESS -> look.subGuess ?: look.otherGuess
}

private fun NodeBuilder.waypoint(mark: Mark, look: WaypointLook) {
    val spot = mark.spot
    val rgb = colorOf(mark.kind, look)
    val sub = mark.kind == Kind.SUB_GUESS
    val alpha = opacity(spot, look)
    if (look.beam && !sub && spot.distance >= look.beamDistance) {
        val width = spot.size * 0.4f
        div(className = "sp-beam", style = "left: ${spot.x - width / 2}px; width: ${width}px; height: ${spot.top}px; background-color: ${cssColor(rgb, 0.45f)}")
    }
    div(
        className = "sp-block",
        style = "left: ${spot.x - spot.size / 2}px; top: ${spot.top}px; width: ${spot.size}px; height: ${spot.size}px; background-color: ${cssColor(rgb, alpha)}",
    )
    if (!look.text || sub && !look.subGuessText) return
    val lines = if (sub) listOf(mark.kind.label) else textLines(mark.kind.label, spot.distance, mark.kind.burrow, mark.step, look)
    val size = 5f * look.textScale / 0.7f
    val shadow = if (look.textShadow) " shadow" else ""
    div(
        className = "sp-waypoint-text$shadow",
        style = "left: ${spot.x - 75}px; bottom: ${100 - spot.top + 1}px; color: ${cssColor(rgb)}; opacity: ${look.textOpacity / 100f}; font-size: ${size}px",
    ) {
        lines.forEachIndexed { i, line -> gameLine(line, style = if (i > 0) "font-size: ${size * 1.13f}px" else null) }
    }
}

/** How solid the box of a waypoint at [spot] is, the line to it too. As in Waypoint.format. */
private fun opacity(spot: Spot, look: WaypointLook): Float =
    look.opacity?.let { (it / 100f).coerceIn(0.2f, 1f) } ?: calculateDynamicOpacity(spot.distance.toDouble())

/** The name line and, with the SkyHanni look, the distance line below it. */
private fun textLines(name: String, distance: Int, burrow: Boolean, step: String?, look: WaypointLook): List<String> {
    val showDistance = look.distanceCutoff <= 0 || distance > look.distanceCutoff
    val distanceText = when {
        !showDistance -> ""
        look.lookAlike -> "§e${distance}m"
        else -> " §b[${distance}m]"
    }
    val stepText = if (look.chainStep && step != null) " §7$step" else ""
    val close = look.distanceCutoff == 0 || distance < look.distanceCutoff
    val timesDug = if (look.timesDug && burrow && name != "Start" && close) " §7[§e0§7/§a2§7]" else ""
    val main = name + (if (look.lookAlike) "" else distanceText) + stepText + timesDug
    return if (look.lookAlike && distanceText.isNotEmpty()) listOf(main, distanceText) else listOf(main)
}

/** A line from [from] to [to], as thick as the lines in game. */
private fun NodeBuilder.line(from: Spot, to: Spot, rgb: Int, look: WaypointLook, alpha: Float = 1f) {
    val length = hypot(to.x - from.x, to.y - from.y)
    val angle = Math.toDegrees(atan2((to.y - from.y).toDouble(), (to.x - from.x).toDouble()))
    val width = screenPixels(look.lineWidth).coerceAtLeast(0.5f)
    val left = (from.x + to.x) / 2 - length / 2
    val top = (from.y + to.y) / 2 - width / 2
    div(
        className = "sp-line",
        style = "left: ${left}px; top: ${top}px; width: ${length}px; height: ${width}px; background-color: ${cssColor(rgb, alpha)}; transform: rotate(${angle}deg)",
    )
}
