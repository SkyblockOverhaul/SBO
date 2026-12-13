package net.sbo.mod.overlays

import net.minecraft.ChatFormatting
import net.minecraft.ChatFormatting.AQUA
import net.minecraft.ChatFormatting.BLUE
import net.minecraft.ChatFormatting.BOLD
import net.minecraft.ChatFormatting.DARK_GRAY
import net.minecraft.ChatFormatting.DARK_PURPLE
import net.minecraft.ChatFormatting.GOLD
import net.minecraft.ChatFormatting.GRAY
import net.minecraft.ChatFormatting.GREEN
import net.minecraft.ChatFormatting.LIGHT_PURPLE
import net.minecraft.ChatFormatting.RED
import net.minecraft.ChatFormatting.STRIKETHROUGH
import net.minecraft.ChatFormatting.UNDERLINE
import net.minecraft.ChatFormatting.WHITE
import net.minecraft.ChatFormatting.YELLOW
import net.sbo.guilib.core.dsl.NodeBuilder
import net.sbo.mod.SBO.mc
import net.sbo.mod.config.nextOption
import net.sbo.mod.diana.DianaRates.calcPercentOne
import net.sbo.mod.diana.tracker.ArchfiendHelmet
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.utils.TextUtil
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.configs.diana.DianaItemsData
import net.sbo.mod.utils.data.configs.diana.DianaTracker
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.game.ItemPrices
import net.sbo.mod.utils.math.NumberUtil.formatNumber
import net.sbo.mod.utils.overlay.OverlayTextLine
import net.sbo.mod.utils.overlay.isCraftingScreenOpen

/**
 * What the High Class Archfiend Helmet doubled and deleted and the coins that made or cost, shown while it is worn.
 * Items worth [Trackers.archfiendMinPriceCoins] get their own line, the totals of all drops are at the bottom.
 */
@SboModule
object ArchfiendTracker : DianaOverlay<ArchfiendTracker.View>(
    "Diana Archfiend Helmet", Trackers.TrackerLook.ARCHFIEND, { Trackers.archfiendTracker != Trackers.TrackerMode.OFF },
    extraCondition = { ArchfiendHelmet.isWorn },
    exampleLines = listOf(
        OverlayTextLine("$YELLOW${BOLD}Archfiend Helmet $GRAY(Event)"),
        OverlayTextLine("$GRAY - ${LIGHT_PURPLE}Chimera I: $GREEN+3 $GRAY($GOLD+69M$GRAY) $RED-2 $GRAY($RED-46M$GRAY)"),
        OverlayTextLine("$GRAY - ${GREEN}Doubled: ${AQUA}52 $GRAY(${AQUA}52.00%$GRAY) $GOLD+30.5M"),
        OverlayTextLine("$GRAY - ${RED}Deleted: ${AQUA}48 $GRAY(${AQUA}48.00%$GRAY) $RED-12.1M"),
        OverlayTextLine("$GRAY - ${YELLOW}Profit: $GOLD+18.4M"),
    )
) {
    private val changeView = OverlayUtils.createClickableTextLine(
        text = "§eChange View",
        hoverText = "§e§nChange View",
        onClick = { Trackers.archfiendTracker = Trackers.archfiendTracker.nextOption() },
        lineBreak = false
    )
    private val delimiter = OverlayTextLine(" | ", linebreak = false)

    private val changeSellType = Button({ TextUtil.toTitleCase(Trackers.bazaarSettingDiana.name) }) {
        Trackers.bazaarSettingDiana = Trackers.bazaarSettingDiana.nextOption()
        DianaLoot.updateLines()
    }
    private val changeSort = Button({ "Sort: ${Trackers.archfiendSort.label}" }) {
        Trackers.archfiendSort = Trackers.archfiendSort.nextOption()
    }
    private val resetSession = OverlayUtils.createClickableTextLine(
        text = "${RED}Reset Session",
        hoverText = "$RED${UNDERLINE}Reset Session",
        onClick = { DianaLoot.askResetSession() }
    )

    /** A button whose text shows the picked option. */
    private class Button(private val label: () -> String, onClick: () -> Unit) {
        private var hovered = false
        val line = OverlayTextLine("")
            .onClick { onClick(); updateLines() }
            .onMouseEnter { hovered = true; refresh() }
            .onMouseLeave { hovered = false; refresh() }

        fun refresh() {
            line.text = if (hovered) "$YELLOW$UNDERLINE${label()}" else "$YELLOW${label()}"
        }
    }

    private val data: DianaTracker?
        get() = when (Trackers.archfiendTracker) {
            Trackers.TrackerMode.TOTAL -> DataManager.dianaTrackerTotalData
            Trackers.TrackerMode.EVENT -> DataManager.dianaTrackerMayorData
            Trackers.TrackerMode.SESSION -> DataManager.dianaTrackerSessionData
            else -> null
        }

    private var inventoryOpen = false
    /** There is a mouse to scroll with. */
    private var canScroll = false
    private val scroll = ScrollList()

    fun init() {
        initOverlays()
        onScroll {
            scroll.scroll(it, Trackers.archfiendItemLimit)
            updateLines()
        }
        updateLines()

        // Resets and profile switches change the numbers without a drop
        Register.onTick(20) { updateLines() }
        // The buttons are only there in the inventory, the scroll hint also in the chat
        Register.onTick {
            val open = isCraftingScreenOpen()
            val scrolls = SCREENS.any { it(mc.gui.screen()) }
            if (open == inventoryOpen && scrolls == canScroll) return@onTick
            inventoryOpen = open
            canScroll = scrolls
            updateLines()
        }
    }

    override fun generateLines(): List<OverlayTextLine> {
        val items = data?.items ?: return emptyList()
        val total = items.ARCHFIEND_DOUBLED + items.ARCHFIEND_DELETED
        val profit = items.ARCHFIEND_GAINED - items.ARCHFIEND_LOST
        val lines = mutableListOf<OverlayTextLine>()
        if (inventoryOpen) {
            changeSellType.refresh()
            changeSort.refresh()
            lines += listOf(changeView, delimiter, changeSellType.line, changeSort.line)
            if (Trackers.archfiendTracker == Trackers.TrackerMode.SESSION) lines += resetSession
        }
        lines += OverlayTextLine("$YELLOW${BOLD}Archfiend Helmet $GRAY(${Trackers.archfiendTracker.label})")
        val all = items(items)
        val window = window(all)
        // As wide as the widest item of all, so nothing moves while scrolling
        val widths = columnWidths(all.map(::legacyCells))
        window.shown.forEach { item ->
            val cells = legacyCells(item).map { if (item.hidden && it.isNotEmpty()) "$GRAY$STRIKETHROUGH${it.removeFormatting()}" else it }
            lines += tableRow(cells, widths) { toggleHidden(item.key) }
        }
        position(window, canScroll)?.let { lines += OverlayTextLine("$DARK_GRAY   $it") }
        val totals = listOf(
            listOf("$GRAY - ${GREEN}Doubled:", "$AQUA${formatNumber(items.ARCHFIEND_DOUBLED, true)}", percent(items.ARCHFIEND_DOUBLED, total), "$GOLD+${formatNumber(items.ARCHFIEND_GAINED)}"),
            listOf("$GRAY - ${RED}Deleted:", "$AQUA${formatNumber(items.ARCHFIEND_DELETED, true)}", percent(items.ARCHFIEND_DELETED, total), "$RED-${formatNumber(items.ARCHFIEND_LOST)}"),
            listOf("$GRAY - ${YELLOW}Profit:", "", "", "${if (profit < 0) "$RED" else "$GOLD+"}${formatNumber(profit)}"),
        )
        val totalWidths = columnWidths(totals)
        totals.forEach { lines += tableRow(it, totalWidths) }
        return lines
    }

    private fun window(all: List<Item>) =
        scroll.window(all, Trackers.archfiendItemLimit, Trackers.archfiendTracker to Trackers.archfiendSort)

    /** "1-10 of 31", with how to see the others where there is a mouse. Null when all items are shown. */
    private fun position(window: ScrollList.Window<Item>, canScroll: Boolean): String? =
        window.position?.let { if (canScroll) "$it, scroll for more" else it }

    private fun legacyCells(item: Item): List<String> = listOf(
        "$GRAY - ${item.color}${item.name}:",
        "$GREEN+${formatNumber(item.doubled, true)}", coins(item.gained, "$GOLD+"),
        "$RED-${formatNumber(item.deleted, true)}", coins(item.lost, "$RED-"),
    )

    /** The width of every column, with a space between them. A column without any text takes none. */
    private fun columnWidths(rows: List<List<String>>): List<Int> {
        if (rows.isEmpty()) return emptyList()
        val space = mc.font.width(" ")
        return rows.first().indices.map { i ->
            val width = rows.maxOf { mc.font.width(it[i]) }
            if (i == 0 || width == 0) width else width + space
        }
    }

    /** The [cells] as one line: the name on the left, the numbers right aligned in their column. */
    private fun tableRow(cells: List<String>, widths: List<Int>, onClick: () -> Unit = {}): List<OverlayTextLine> = cells.mapIndexed { i, text ->
        OverlayTextLine(text, linebreak = i == cells.lastIndex, minWidth = widths[i], alignRight = i > 0).onClick(onClick)
    }

    /** What the helmet did to one item, in the color it has in [DianaLoot] or of its rarity. */
    data class Item(val key: String, val hidden: Boolean, val name: String, val color: ChatFormatting, val doubled: Int, val deleted: Int, val gained: Long, val lost: Long)

    // Its own key, so hiding an item here keeps it in Diana Loot
    private fun hideKey(item: String) = "archfiend:${ArchfiendHelmet.itemId(item)}"

    /**
     * Every item above the minimum price, in the order of [Trackers.archfiendSort].
     * Hidden ones are only there in the inventory, to show them again.
     */
    private fun items(items: DianaItemsData): List<Item> {
        val minPrice = Trackers.archfiendMinPriceCoins
        val hidden = DataManager.sboData.hideTrackerLines
        val inventory = isCraftingScreenOpen()
        fun doubled(item: String) = items.ARCHFIEND_DOUBLED_ITEMS[item] ?: 0
        fun deleted(item: String) = items.ARCHFIEND_DELETED_ITEMS[item] ?: 0
        val mostValuable = compareByDescending<Pair<String, Long>> { (_, price) -> price }
        val order = when (Trackers.archfiendSort) {
            Trackers.ArchfiendSort.PRICE_DESC -> mostValuable
            Trackers.ArchfiendSort.PRICE_ASC -> compareBy { (_, price) -> price }
            Trackers.ArchfiendSort.AMOUNT_DESC -> compareByDescending<Pair<String, Long>> { (item, _) -> doubled(item) + deleted(item) }.then(mostValuable)
            Trackers.ArchfiendSort.AMOUNT_ASC -> compareBy<Pair<String, Long>> { (item, _) -> doubled(item) + deleted(item) }.then(mostValuable)
            Trackers.ArchfiendSort.DOUBLED -> compareByDescending<Pair<String, Long>> { (item, _) -> doubled(item) }.then(mostValuable)
            Trackers.ArchfiendSort.DELETED -> compareByDescending<Pair<String, Long>> { (item, _) -> deleted(item) }.then(mostValuable)
        }
        return (items.ARCHFIEND_DOUBLED_ITEMS.keys + items.ARCHFIEND_DELETED_ITEMS.keys).asSequence()
            .map { it to ItemPrices.getItemPrice(ArchfiendHelmet.itemId(it)) }
            .filter { (item, price) -> price >= minPrice && (inventory || hideKey(item) !in hidden) }
            .sortedWith(order)
            .map { (item, _) ->
                Item(
                    hideKey(item), hideKey(item) in hidden,
                    ArchfiendHelmet.displayName(item), itemColor(ArchfiendHelmet.itemId(item)), doubled(item), deleted(item),
                    items.ARCHFIEND_GAINED_ITEMS[item] ?: 0, items.ARCHFIEND_LOST_ITEMS[item] ?: 0
                )
            }.toList()
    }

    /** Diana drops keep their Diana Loot color, other items get the color of their rarity. */
    private fun itemColor(id: String): ChatFormatting = DianaLoot.itemColor(id) ?: when (ItemPrices.tier(id)) {
        "UNCOMMON" -> GREEN
        "RARE" -> BLUE
        "EPIC" -> DARK_PURPLE
        "LEGENDARY" -> GOLD
        "MYTHIC" -> LIGHT_PURPLE
        "DIVINE" -> AQUA
        "SPECIAL", "VERY_SPECIAL" -> RED
        else -> WHITE
    }

    /** "(+69M)", nothing while there are no coins or the setting is off. */
    private fun coins(amount: Long, prefix: String): String =
        if (!Trackers.archfiendItemCoins || amount == 0L) "" else "$GRAY($prefix${formatNumber(amount)}$GRAY)"

    data class View(
        val mode: String,
        val sellType: String,
        val sort: String,
        val session: Boolean,
        val items: List<Item>,
        /** Which of the items these are, see [position]. */
        val position: String?,
        /** The widest text of every column over all items, for [trackerGrid]. */
        val widest: List<String>,
        val itemCoins: Boolean,
        val doubled: Int,
        val deleted: Int,
        val gained: Long,
        val lost: Long,
        val inventory: Boolean
    )

    override fun view(): View {
        val mode = Trackers.archfiendTracker
        val items = data?.items ?: DianaItemsData()
        val all = items(items)
        val window = window(all)
        return View(
            mode = TextUtil.toTitleCase("$mode"),
            sellType = TextUtil.toTitleCase(Trackers.bazaarSettingDiana.name),
            sort = Trackers.archfiendSort.label,
            session = mode == Trackers.TrackerMode.SESSION,
            items = window.shown,
            position = position(window, canScroll),
            widest = if (window.position == null) emptyList() else widest(all.map { row(it, Trackers.archfiendItemCoins) }) { mc.font.width(it) },
            itemCoins = Trackers.archfiendItemCoins,
            doubled = items.ARCHFIEND_DOUBLED,
            deleted = items.ARCHFIEND_DELETED,
            gained = items.ARCHFIEND_GAINED,
            lost = items.ARCHFIEND_LOST,
            inventory = isCraftingScreenOpen()
        )
    }

    override fun NodeBuilder.content(view: View) {
        tracker("archfiend") {
            head("Archfiend Helmet") {
                if (view.inventory) {
                    badge(view.sellType, "sell", clickable = true)
                    badge(view.sort, "sort", clickable = true)
                    if (view.session) badge("Reset", "reset", clickable = true, extraClass = "danger")
                }
                badge(view.mode, "mode", view.inventory)
            }
            trackerGrid(view.items.map { row(it, view.itemCoins) }, view.widest)
            view.position?.let { hint(it) }
            if (view.items.isNotEmpty()) separator()
            trackerGrid(totals(view.doubled, view.deleted, view.gained, view.lost))
            if (view.inventory) hint("Click an item to hide it, the badges to change them")
        }
    }

    internal fun row(item: Item, showCoins: Boolean): GridRow = GridRow(
        item.key,
        listOfNotNull(
            GridCell(item.name, nameClass(item.color)),
            GridCell("+${formatNumber(item.doubled, true)}", "tracker-value gain-count"),
            GridCell(if (item.gained == 0L) "" else "+${formatNumber(item.gained)}", "tracker-coins").takeIf { showCoins },
            GridCell("-${formatNumber(item.deleted, true)}", "tracker-value loss-count"),
            GridCell(if (item.lost == 0L) "" else "-${formatNumber(item.lost)}", "tracker-coins loss").takeIf { showCoins },
        ),
        item.hidden,
    )

    internal fun totals(doubled: Int, deleted: Int, gained: Long, lost: Long): List<GridRow> {
        val total = doubled + deleted
        val profit = gained - lost
        fun row(name: String, color: ChatFormatting?, count: String, percent: String, coins: String, coinsClass: String) =
            GridRow(null, listOf(GridCell(name, nameClass(color)), GridCell(count, "tracker-value"), GridCell(percent, "tracker-extra"), GridCell(coins, coinsClass)))
        return listOf(
            row("Doubled", GREEN, formatNumber(doubled, true), "${calcPercentOne(doubled, total)}%", "+${formatNumber(gained)}", "tracker-coins"),
            row("Deleted", RED, formatNumber(deleted, true), "${calcPercentOne(deleted, total)}%", "-${formatNumber(lost)}", "tracker-coins loss"),
            row("Profit", null, "", "", (if (profit < 0) "" else "+") + formatNumber(profit), if (profit < 0) "tracker-value loss" else "tracker-value profit"),
        )
    }

    /** The widest text of every column of [rows], measured with [width]. */
    internal fun widest(rows: List<GridRow>, width: (String) -> Int): List<String> {
        val columns = rows.firstOrNull()?.cells?.indices ?: return emptyList()
        return columns.map { i -> rows.map { it.cells[i].text }.maxBy(width) }
    }

    override fun elementClicked(id: String) {
        when (id) {
            "mode" -> Trackers.archfiendTracker = Trackers.archfiendTracker.nextOption()
            "sell" -> {
                Trackers.bazaarSettingDiana = Trackers.bazaarSettingDiana.nextOption()
                DianaLoot.updateLines()
            }
            "sort" -> Trackers.archfiendSort = Trackers.archfiendSort.nextOption()
            "reset" -> DianaLoot.askResetSession()
            else -> {
                rowId(id)?.let(::toggleHidden)
                return
            }
        }
        updateLines()
    }

    private fun percent(count: Int, total: Int): String = "$GRAY($AQUA${calcPercentOne(count, total)}%$GRAY)"
}
