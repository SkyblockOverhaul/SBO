package net.sbo.mod.overlays

import net.minecraft.ChatFormatting
import net.minecraft.ChatFormatting.*
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.div
import net.sbo.mod.diana.burrows.BurrowDetector
import net.sbo.mod.diana.burrows.StartedChainTracker
import net.sbo.mod.diana.burrows.BurrowType
import net.sbo.mod.diana.guesses.ArrowGuessBurrow
import net.sbo.mod.settings.categories.Burrows
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.settings.categories.Debug
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.overlay.OverlayTextLine
import net.sbo.mod.utils.waypoint.WaypointKind.ARROW_GUESS
import net.sbo.mod.utils.waypoint.WaypointKind.KNOWN_BURROW
import net.sbo.mod.utils.waypoint.WaypointManager
import net.sbo.mod.utils.events.annotations.SboModule

@SboModule
object Chains : DianaOverlay<Chains.View>("Diana Chains", Trackers.TrackerLook.CHAINS, { Burrows.ongoingChainsDisplay }) {
    private var failureTimes = 0

    internal fun onBurrowsReset() {
        failureTimes = 0
        updateLines()
    }

    fun init() {
        initOverlays()
        updateLines()

        Register.onTick(20) {
            updateLines()
        }
    }

    private fun colorBasedOnAmount(amount: Int): ChatFormatting =
        when {
            amount >= 7 -> GREEN
            amount >= 5 -> GOLD
            amount >= 3 -> YELLOW
            amount >= 2 -> RED
            else -> DARK_RED
        }

    private enum class Status(val color: ChatFormatting, val text: String) {
        FINE(GREEN, "Fine"),
        ESTIMATE(GOLD, "Started count is uncertain after an unmatched or ambiguous dig"),
        SOLVER(YELLOW, "More chains started than there are waypoints - possible issue with solver or waypoint addition"),
        CLEANUP(GOLD, "More waypoints than chains started - possible issue with waypoint cleanup"),
        MISMATCH(DARK_RED, "Internal state mismatch!")
    }

    /** What both looks show. Counts how long an issue lasts, so it is read once per update. */
    private class State(
        val started: StartedChainTracker.Estimate,
        val knownW: Int,
        val knownWStart: Int,
        val arrowW: Int,
        val arrows: Int,
        val known: Int,
        val status: Status,
        // Status and internal state lines, only for consistent issues or in debug mode
        val showStatus: Boolean,
        val showInternal: Boolean
    ) {
        val startedCount: String get() {
            val count = when {
                started.min != started.max -> "${started.min}–${started.max}"
                started.uncertain -> "~${started.max}"
                else -> started.max.toString()
            }
            return "$count/${StartedChainTracker.MAX_CHAINS}"
        }
        val startedColor get() = if (started.uncertain) GOLD else colorBasedOnAmount(started.max)
        val waypoints get() = knownW + arrowW
        val waypointCount get() = "$waypoints/${StartedChainTracker.MAX_CHAINS}"
        val internalState get() = arrows + known
    }

    private fun state(): State {
        val started = BurrowDetector.startedChains.estimate()

        val burrowWaypoints = WaypointManager.getWaypointsOfKind(KNOWN_BURROW)

        val knownW = burrowWaypoints.count { !it.hidden && it.burrowType != BurrowType.START }
        val knownWStart = burrowWaypoints.count { it.burrowType == BurrowType.START }

        val arrowW = WaypointManager.getWaypointsOfKind(ARROW_GUESS).count { !it.hidden }

        val arrows = ArrowGuessBurrow.allGuesses.size
        val known = BurrowDetector.burrows.filter { it.value.type != BurrowType.START }.size

        val internalState = arrows + known

        val waypointStateMatches = knownW == known && arrowW == arrows
        val status = when {
            !waypointStateMatches -> Status.MISMATCH
            started.uncertain -> Status.ESTIMATE
            started.max > internalState -> Status.SOLVER
            started.max < internalState -> Status.CLEANUP
            else -> Status.FINE
        }

        val debug = Debug.debugOnlyMessages
        var showStatus = false
        // TODO: probably remove the issue and mismatch detection entirely at some point after we're fully sure the mod works all properly
        if (!Burrows.simpleChainsOverlayMode) {
            if (status != Status.FINE || debug) { // hide for less verbosity unless there's an issue
                failureTimes++

                // Only start showing for consistent issues lasting more than 4 seconds, otherwise this can flicker at times when a new burrow is being detected
                showStatus = failureTimes >= 4 || debug
            } else {
                failureTimes = 0
            }
        }

        return State(started, knownW, knownWStart, arrowW, arrows, known, status, showStatus, showStatus && (status == Status.MISMATCH || debug))
    }

    data class View(val rows: List<Row>, val warnings: List<String>)

    override fun view(): View {
        val state = state()
        val rows = mutableListOf<Row>()
        val warnings = mutableListOf<String>()
        if (!Burrows.simpleChainsOverlayMode) {
            rows += Row(null, "Started", GREEN, state.startedCount, "${state.knownWStart} pending start", valueClass = colorClass(state.startedColor))
            rows += Row(null, "Waypoints", AQUA, state.waypointCount, "${state.knownW} known, ${state.arrowW} arrow", valueClass = colorClass(colorBasedOnAmount(state.waypoints)))
            if (state.showStatus) {
                val statusLabel = when (state.status) {
                    Status.FINE -> state.status.text
                    Status.ESTIMATE -> "Uncertain"
                    else -> "Issue"
                }
                rows += Row(null, "Status", LIGHT_PURPLE, statusLabel, valueClass = colorClass(state.status.color))
                if (state.status != Status.FINE) warnings += state.status.text
            }
            if (state.showInternal) {
                rows += Row(null, "Internal State", YELLOW, "${state.internalState}/7", "${state.known} known, ${state.arrows} arrow", valueClass = colorClass(colorBasedOnAmount(state.internalState)))
                warnings += "Run /sbodebugburrows to add waypoints at internal state locations that don't have one"
            }
        } else {
            // don't confuse user with known/arrow and mismatches etc., simple overlay mode
            if (state.knownWStart >= 1) {
                rows += Row(null, "Pending Start", GREEN, "${state.knownWStart}", valueClass = colorClass(colorBasedOnAmount(state.knownWStart)))
            }
            rows += Row(null, "Active", AQUA, "${state.waypoints}", valueClass = colorClass(colorBasedOnAmount(state.waypoints)))
        }
        return View(rows, warnings)
    }

    override fun NodeBuilder.content(view: View) {
        tracker("chains") {
            head("Diana Chains")
            view.rows.forEach { row(it) }
            view.warnings.forEach { div(className = "tracker-warn") { +it } }
        }
    }

    override fun generateLines(): List<OverlayTextLine> {
        val state = state()
        val waypoints = state.waypoints
        val waypointsColor = colorBasedOnAmount(waypoints)
        val internalColor = colorBasedOnAmount(state.internalState)

        val lines = mutableListOf<OverlayTextLine>()

        lines.add(OverlayTextLine("$YELLOW${BOLD}Diana Chains"))

        if (!Burrows.simpleChainsOverlayMode) {
            lines.add(OverlayTextLine("$GRAY - ${GREEN}Started: ${state.startedColor}${state.startedCount} (${state.knownWStart} pending start)"))
            lines.add(OverlayTextLine("$GRAY - ${AQUA}Waypoints: $waypointsColor${state.waypointCount} (${state.knownW} known, ${state.arrowW} arrow)"))

            if (state.showStatus) {
                lines.add(OverlayTextLine(""))
                lines.add(OverlayTextLine("$GRAY - ${LIGHT_PURPLE}Status: ${state.status.color}${state.status.text}"))
                if (state.showInternal) {
                    lines.add(OverlayTextLine("$GRAY - ${YELLOW}Internal State: $internalColor${state.internalState}/7 (${state.known} known, ${state.arrows} arrow)"))
                    lines.add(OverlayTextLine(""))
                    lines.add(OverlayTextLine("$GRAY - ${DARK_AQUA}Run /sbodebugburrows to add waypoints at internal state locations that don't have one"))
                }
            }
        } else {
            // don't confuse user with known/arrow and mismatches etc., simple overlay mode
            if (state.knownWStart >= 1) {
                lines.add(OverlayTextLine("$GRAY - ${GREEN}Pending Start: ${colorBasedOnAmount(state.knownWStart)}${state.knownWStart}"))
            }
            lines.add(OverlayTextLine("$GRAY - ${AQUA}Active: $waypointsColor$waypoints"))
        }

        return lines
    }
}
