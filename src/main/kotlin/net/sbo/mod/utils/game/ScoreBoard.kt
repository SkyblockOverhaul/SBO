package net.sbo.mod.utils.game

import net.minecraft.world.scores.DisplaySlot
import net.minecraft.world.scores.PlayerScoreEntry
import net.minecraft.world.scores.PlayerTeam
import net.sbo.mod.SBO
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.DisconnectEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import net.sbo.mod.utils.TextUtil.removeFormatting
import java.lang.String.CASE_INSENSITIVE_ORDER

object ScoreBoard {
    private const val UNKNOWN_TITLE = "Unknown Scoreboard"
    private val COMPARATOR: Comparator<PlayerScoreEntry> = Comparator.comparing { obj: PlayerScoreEntry -> obj.value() }
        .reversed()
        .thenComparing({ obj: PlayerScoreEntry -> obj.owner() }, CASE_INSENSITIVE_ORDER)

    private var linesDirty = true
    private var titleDirty = true

    private var lastLines: List<String> = emptyList()
    private var lastTitle: String = UNKNOWN_TITLE

    init {
        // Packet bursts only set dirty flags; rebuild each cache at most once per 4 ticks.
        Register.onTick(4) {
            if (linesDirty) {
                linesDirty = false
                lastLines = fetchLines()
            }
            if (titleDirty) {
                titleDirty = false
                lastTitle = fetchTitle()
            }
        }
    }

    fun markLinesDirty() {
        linesDirty = true
    }

    private fun markTitleDirty() {
        titleDirty = true
    }

    fun markDirty() {
        markLinesDirty()
        markTitleDirty()
    }

    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) = reset()

    @SboEvent
    fun onDisconnect(event: DisconnectEvent) = reset()

    private fun reset() {
        lastLines = emptyList()
        lastTitle = UNKNOWN_TITLE
        markDirty()
    }

    /**
     * Retrieves the lines from the scoreboard sidebar.
     * It returns a list of formatted strings representing the scoreboard entries.
     * Each entry is stripped of any formatting codes.
     * @return A list of formatted strings representing the scoreboard entries.
     */
    fun getLines(): List<String> = lastLines

    private fun fetchLines(): List<String> {
        val scoreboard = SBO.mc.level?.scoreboard ?: return emptyList()
        val objective = scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR) ?: return emptyList()

        return scoreboard.listPlayerScores(objective)
            .asSequence()
            .filter { entry -> !entry.isHidden }
            .sortedWith(COMPARATOR)
            .take(15)
            .map { entry ->
                PlayerTeam.formatNameForTeam(
                    scoreboard.getPlayersTeam(entry.owner()),
                    entry.ownerName()
                ).string.removeFormatting()
            }
            .toList()
            .asReversed()
    }

    fun getTitle(): String = lastTitle

    private fun fetchTitle(): String {
        val scoreboard = SBO.mc.level?.scoreboard ?: return UNKNOWN_TITLE
        val objective = scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR) ?: return "No Objective"

        return objective.displayName.string
    }

    fun getPurse(): Long {
        val lines = ScoreBoard.getLines()
        if (lines.isEmpty()) return 0L
        val purseLine = lines.find { it.contains("Purse: ") }
        return if (purseLine != null) {
            val purseValue = purseLine.substringAfter("Purse: ")
            val numericValue = purseValue.split(" ")[0]
            numericValue.replace(",", "").toLongOrNull() ?: 0L
        } else {
            0L
        }
    }
}
