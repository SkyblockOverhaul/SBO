package net.sbo.mod.overlays

import net.minecraft.ChatFormatting
import net.minecraft.ChatFormatting.*
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.mod.config.nextOption
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.data.DataManager.dianaStatsData
import net.sbo.mod.utils.data.DataManager.sboData
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.guis.GuiCloseEvent
import net.sbo.mod.utils.events.impl.guis.GuiOpenEvent
import net.sbo.mod.utils.overlay.*
import net.sbo.mod.utils.math.NumberUtil
import net.sbo.mod.utils.events.annotations.SboModule

@SboModule
object DianaStats : DianaOverlay<DianaStats.View>("Diana Stats", Trackers.TrackerLook.STATS, { Trackers.statsTracker }) {
    fun init() {
        initOverlays()
        updateLines()
    }

    private val changeSort: OverlayTextLine = OverlayTextLine("")
        .onClick {
            Trackers.statsSort = Trackers.statsSort.nextOption()
            updateLines()
        }
        .onMouseEnter {
            changeSort.text = "$YELLOW${UNDERLINE}Sort: ${Trackers.statsSort.label}"
        }
        .onMouseLeave {
            changeSort.text = "${YELLOW}Sort: ${Trackers.statsSort.label}"
        }

    // The new-look shows hidden lines and the hint only in the inventory
    @SboEvent
    fun onGuiClose(event: GuiCloseEvent) {
        if (CRAFTING_PLAYER_INVENTORY_FILTER(event.screen)) updateLines()
    }

    @SboEvent
    fun onGuiOpen(event: GuiOpenEvent) {
        if (CRAFTING_PLAYER_INVENTORY_FILTER(event.screen)) updateLines()
    }

    private fun createStatLine(name: String, formattedText: String): OverlayTextLine {
        val line = OverlayTextLine(formattedText).onClick { toggleHidden(name) }.setCondition {
            isCraftingScreenOpen() || name !in sboData.hideTrackerLines
        }
        if (name in sboData.hideTrackerLines) {
            line.text = "$GRAY$STRIKETHROUGH${formattedText.removeFormatting()}"
        }
        return line
    }

    // The stats of the new look: hide key, name, color, the count and the lootshare count (null for stats without lootshare),
    // [short] is the name in the compact look, after "Since"
    private class Stat(val key: String, val name: String, val short: String, val color: ChatFormatting, val count: () -> Int, val lsCount: (() -> Int)? = null)

    private val STATS = listOf(
        Stat("STATS_MOBS_SINCE_KING", "Mobs since King", "King", RED, { dianaStatsData.mobsSinceKing }),
        Stat("STATS_KINGS_SINCE_WOOL", "Kings since Wool", "Wool", RED, { dianaStatsData.kingSinceWool }, { dianaStatsData.kingSinceLsWool }),
        Stat("STATS_MOBS_SINCE_MANTI", "Mobs since Manti", "Manti", RED, { dianaStatsData.mobsSinceManti }),
        Stat("STATS_MANTIS_SINCE_CORE", "Mantis since Core", "Core", RED, { dianaStatsData.mantiSinceCore }, { dianaStatsData.mantiSinceLsCore }),
        Stat("STATS_MANTIS_SINCE_STINGER", "Mantis since Stinger", "Sting", RED, { dianaStatsData.mantiSinceStinger }, { dianaStatsData.mantiSinceLsStinger }),
        Stat("STATS_MOBS_SINCE_INQ", "Mobs since Inq", "Inq", LIGHT_PURPLE, { dianaStatsData.mobsSinceInq }),
        Stat("STATS_INQS_SINCE_CHIM", "Inqs since Chimera", "Chim", LIGHT_PURPLE, { dianaStatsData.inqsSinceChim }, { dianaStatsData.inqsSinceLsChim }),
        Stat("STATS_MOBS_SINCE_SPHINX", "Mobs since Sphinx", "Sphinx", LIGHT_PURPLE, { dianaStatsData.mobsSinceSphinx }),
        Stat("STATS_SPHINXES_SINCE_FOOD", "Sphinxes since Food", "Food", DARK_PURPLE, { dianaStatsData.sphinxSinceFood }, { dianaStatsData.sphinxSinceLsFood }),
        Stat("STATS_SPHINXES_SINCE_LOOTING", "Sphinxes since Looting 7", "Loot 7", LIGHT_PURPLE, { dianaStatsData.sphinxSinceLooting }, { dianaStatsData.sphinxSinceLsLooting }),
        Stat("STATS_CHAMPS_SINCE_RELIC", "Champs since Relic", "Relic", DARK_PURPLE, { dianaStatsData.champsSinceRelic }),
        Stat("STATS_MINOTAURS_SINCE_STICK", "Minotaurs since Stick", "Stick", GOLD, { dianaStatsData.minotaursSinceStick }),
        Stat("STATS_BURROWS_SINCE_BRAIDED", "Burrows since Braided", "Braided", DARK_PURPLE, { dianaStatsData.burrowsSinceBraided })
    )

    private const val ORDER = "stats"
    private val STAT_KEYS = STATS.map { it.key }

    /** The stats in the order picked in "Stats Sort". */
    private fun sortedStats(): List<Stat> = sortLines(STATS, Trackers.statsSort, ORDER, { it.key }) { it.count() }

    // [reorder]: arrows on the lines, with the Custom sort in the inventory
    data class View(val sort: String, val rows: List<Row>, val inventory: Boolean, val reorder: Boolean)

    override fun view(): View {
        val inventory = isCraftingScreenOpen()
        val hidden = sboData.hideTrackerLines
        val rows = sortedStats().mapNotNull { stat ->
            // Hidden lines only show (crossed out) in the inventory, to unhide them
            val isHidden = stat.key in hidden
            if (isHidden && !inventory) return@mapNotNull null
            Row(
                id = stat.key,
                name = stat.name,
                color = stat.color,
                value = NumberUtil.formatNumber(stat.count(), withCommas = true),
                extra = stat.lsCount?.takeIf { !Trackers.hideLsStats }?.let { "LS ${NumberUtil.formatNumber(it(), withCommas = true)}" },
                hidden = isHidden
            )
        }
        return View(Trackers.statsSort.label, rows, inventory, inventory && Trackers.statsSort == Trackers.LineSort.CUSTOM)
    }

    override fun NodeBuilder.content(view: View) {
        tracker("stats") {
            head("Diana Stats") {
                if (view.inventory) badge(view.sort, "sort", clickable = true)
            }
            rows(view.rows, view.reorder)
            if (view.reorder) hint("Click a stat to hide it, the arrows to move it")
            else if (view.inventory) hint("Click a stat to hide it, the badge to change the order")
        }
    }

    override fun compactLines(): List<CompactLine>? {
        if (!Trackers.isCompact(Trackers.CompactTracker.STATS)) return null
        val hidden = sboData.hideTrackerLines
        val entries = sortedStats().filter { it.key !in hidden }.map { stat ->
            val ls = stat.lsCount?.takeIf { !Trackers.hideLsStats }?.let { "/${NumberUtil.formatNumber(it(), withCommas = true)}" }.orEmpty()
            Entry(stat.short, stat.color, NumberUtil.formatNumber(stat.count(), withCommas = true) + ls)
        }
        val lines = packed(entries)
        return if (lines.isEmpty()) lines else listOf(lines.first().copy(title = "Since")) + lines.drop(1)
    }

    override fun elementClicked(id: String) {
        if (moveClicked(id, ORDER, STAT_KEYS) { view().rows.mapNotNull { it.id } }) return
        if (id == "sort") {
            Trackers.statsSort = Trackers.statsSort.nextOption()
            updateLines()
            return
        }
        rowId(id)?.let(::toggleHidden)
    }

    override fun generateLines(): List<OverlayTextLine> {
        val hideLs = Trackers.hideLsStats
        val lines = mutableListOf<OverlayTextLine>()
        if (isCraftingScreenOpen()) {
            changeSort.text = "${YELLOW}Sort: ${Trackers.statsSort.label}"
            lines.add(changeSort)
        }
        lines.add(OverlayTextLine("$YELLOW${BOLD}Diana Stats"))
        // In the order of STATS
        val statLines = listOf(
            createStatLine("STATS_MOBS_SINCE_KING", "$GRAY - ${RED}Mobs since King: $AQUA${dianaStatsData.mobsSinceKing}"),
            createStatLine("STATS_KINGS_SINCE_WOOL", if (hideLs) "$GRAY - ${RED}Kings since Wool: $AQUA${dianaStatsData.kingSinceWool}" else "$GRAY - ${RED}Kings since Wool: $AQUA${dianaStatsData.kingSinceWool}$GRAY, ${RED}since §7[§bLS§7]: $AQUA${dianaStatsData.kingSinceLsWool}"),
            createStatLine("STATS_MOBS_SINCE_MANTI", "$GRAY - ${RED}Mobs since Manti: $AQUA${dianaStatsData.mobsSinceManti}"),
            createStatLine("STATS_MANTIS_SINCE_CORE", if (hideLs) "$GRAY - ${RED}Mantis since Core: $AQUA${dianaStatsData.mantiSinceCore}" else "$GRAY - ${RED}Mantis since Core: $AQUA${dianaStatsData.mantiSinceCore}$GRAY, ${RED}since §7[§bLS§7]: $AQUA${dianaStatsData.mantiSinceLsCore}"),
            createStatLine("STATS_MANTIS_SINCE_STINGER", if (hideLs) "$GRAY - ${RED}Mantis since Stinger: $AQUA${dianaStatsData.mantiSinceStinger}" else "$GRAY - ${RED}Mantis since Stinger: $AQUA${dianaStatsData.mantiSinceStinger}$GRAY, ${RED}since §7[§bLS§7]: $AQUA${dianaStatsData.mantiSinceLsStinger}"),
            createStatLine("STATS_MOBS_SINCE_INQ", "$GRAY - ${LIGHT_PURPLE}Mobs since Inq: $AQUA${dianaStatsData.mobsSinceInq}"),
            createStatLine("STATS_INQS_SINCE_CHIM", if (hideLs) "$GRAY - ${LIGHT_PURPLE}Inqs since Chimera: $AQUA${dianaStatsData.inqsSinceChim}" else "$GRAY - ${LIGHT_PURPLE}Inqs since Chimera: $AQUA${dianaStatsData.inqsSinceChim}$GRAY, ${LIGHT_PURPLE}since §7[§bLS§7]: $AQUA${dianaStatsData.inqsSinceLsChim}"),
            createStatLine("STATS_MOBS_SINCE_SPHINX", "$GRAY - ${LIGHT_PURPLE}Mobs since Sphinx: $AQUA${dianaStatsData.mobsSinceSphinx}"),
            createStatLine("STATS_SPHINXES_SINCE_FOOD", if (hideLs) "$GRAY - ${DARK_PURPLE}Sphinxes since Food: $AQUA${dianaStatsData.sphinxSinceFood}" else "$GRAY - ${DARK_PURPLE}Sphinxes since Food: $AQUA${dianaStatsData.sphinxSinceFood}$GRAY, ${DARK_PURPLE}since §7[§bLS§7]: $AQUA${dianaStatsData.sphinxSinceLsFood}"),
            createStatLine("STATS_SPHINXES_SINCE_LOOTING", if (hideLs) "$GRAY - ${LIGHT_PURPLE}Sphinxes since Looting 7: $AQUA${dianaStatsData.sphinxSinceLooting}" else "$GRAY - ${LIGHT_PURPLE}Sphinxes since Looting 7: $AQUA${dianaStatsData.sphinxSinceLooting}$GRAY, ${LIGHT_PURPLE}since §7[§bLS§7]: $AQUA${dianaStatsData.sphinxSinceLsLooting}"),
            createStatLine("STATS_CHAMPS_SINCE_RELIC", "$GRAY - ${DARK_PURPLE}Champs since Relic: $AQUA${NumberUtil.formatNumber(dianaStatsData.champsSinceRelic,
                withCommas = true
            )}"),
            createStatLine("STATS_MINOTAURS_SINCE_STICK", "$GRAY - ${GOLD}Minotaurs since Stick: $AQUA${NumberUtil.formatNumber(dianaStatsData.minotaursSinceStick,
                withCommas = true
            )}"),
            createStatLine("STATS_BURROWS_SINCE_BRAIDED", "$GRAY - ${DARK_PURPLE}Burrows since Braided: $AQUA${NumberUtil.formatNumber(dianaStatsData.burrowsSinceBraided, withCommas = true)}"),
        )
        sortedStats().mapTo(lines) { statLines[STATS.indexOf(it)] }
        return lines
    }
}
