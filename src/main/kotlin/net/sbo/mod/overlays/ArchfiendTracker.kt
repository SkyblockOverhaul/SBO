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
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.mod.SBO.mc
import net.sbo.mod.config.nextOption
import net.sbo.mod.diana.DianaRates.calcPercentOne
import net.sbo.mod.diana.tracker.ArchfiendHelmet
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.guis.ConfirmGui
import net.sbo.mod.utils.TextUtil
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.ProfileData
import net.sbo.mod.utils.data.TrackerLock
import net.sbo.mod.utils.data.configs.diana.HelmetCounts
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.events.impl.game.GameCloseEvent
import net.sbo.mod.utils.game.ItemPrices
import net.sbo.mod.utils.game.Mayor
import net.sbo.mod.utils.math.NumberUtil.formatNumber
import net.sbo.mod.utils.overlay.OverlayTextLine
import net.sbo.mod.utils.overlay.isCraftingScreenOpen
import net.sbo.mod.utils.render.RenderUtils2D
import kotlin.math.abs

/**
 * What the High Class Archfiend Helmet doubled and deleted and the coins that made or cost, shown while it is worn.
 * Items worth [Trackers.archfiendMinPriceCoins] get their own line, the totals of all items are at the bottom.
 */
@SboModule
object ArchfiendTracker : DianaOverlay<ArchfiendTracker.View>(
    "Archfiend Helmet", Trackers.TrackerLook.ARCHFIEND, { Trackers.archfiendTracker != Trackers.HelmetTrackerMode.OFF },
    extraCondition = { ArchfiendHelmet.isWorn },
    exampleLines = listOf(
        OverlayTextLine("$YELLOW${BOLD}Archfiend Helmet $GRAY(Year)"),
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
    private val resetYear = OverlayUtils.createClickableTextLine(
        text = "${RED}Reset Year",
        hoverText = "$RED${UNDERLINE}Reset Year",
        onClick = { askReset(Trackers.HelmetTrackerMode.YEAR) }
    )
    private val resetSession = OverlayUtils.createClickableTextLine(
        text = "${RED}Reset Session",
        hoverText = "$RED${UNDERLINE}Reset Session",
        onClick = { askReset(Trackers.HelmetTrackerMode.SESSION) }
    )

    /**
     * Asks first, then resets the year or the session of the helmet tracker only. The Diana trackers have their own
     * resets and stay. The total is never reset here.
     */
    private fun askReset(mode: Trackers.HelmetTrackerMode) {
        val part = when (mode) {
            Trackers.HelmetTrackerMode.YEAR -> "this SkyBlock year"
            Trackers.HelmetTrackerMode.SESSION -> "this session"
            else -> return
        }
        ConfirmGui.confirmReset("Reset the Archfiend Helmet ${mode.label.lowercase()}?", "What the Archfiend Helmet did in $part starts from zero. The Diana trackers stay.") {
            reset(mode)
            Chat.chat("§6[SBO] §aArchfiend Helmet ${mode.label.lowercase()} tracker has been reset.")
        }
    }

    /** Starts the year or the session of the helmet tracker from zero, also the session when the game closes. */
    fun reset(mode: Trackers.HelmetTrackerMode) {
        TrackerLock.change {
            val data = DataManager.archfiendHelmetData
            when (mode) {
                Trackers.HelmetTrackerMode.YEAR -> {
                    data.year = HelmetCounts()
                    data.electionYear = Mayor.mayorElectedYear
                }
                Trackers.HelmetTrackerMode.SESSION -> data.session = HelmetCounts()
                else -> return@change
            }
        }
        DataManager.save(DataManager::archfiendHelmetData)
        updateLines()
    }

    /** Runs before the Cloud Sync upload on close, like the Diana session reset, but only with its own setting. */
    @SboEvent(SboEvent.Priority.HIGH)
    fun onGameClose(event: GameCloseEvent) {
        if (!Trackers.archfiendResetSessionOnRestart) return
        reset(Trackers.HelmetTrackerMode.SESSION)
        ProfileData.clearOtherHelmets(ProfileData.HELMET_SESSION)
    }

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

    private val counts: HelmetCounts?
        get() = when (Trackers.archfiendTracker) {
            Trackers.HelmetTrackerMode.TOTAL -> DataManager.archfiendHelmetData.total
            Trackers.HelmetTrackerMode.YEAR -> DataManager.archfiendHelmetData.yearOf(Mayor.mayorElectedYear)
            Trackers.HelmetTrackerMode.SESSION -> DataManager.archfiendHelmetData.session
            Trackers.HelmetTrackerMode.OFF -> null
        }

    private var inventoryOpen = false
    /** There is a mouse to scroll with. */
    private var canScroll = false
    private val scroll = ScrollList()

    /**
     * The lines are also updated every second, resets and profile switches change the numbers without a drop. And when
     * a screen opens or closes: the buttons are only there in the inventory, the scroll hint also in the chat.
     * Its own reset commands only touch this tracker, never the Diana trackers.
     */
    fun init() {
        initOverlays()
        Register.command("sboresetarchfiendsession") { askReset(Trackers.HelmetTrackerMode.SESSION) }
        Register.command("sboresetarchfiendyear") { askReset(Trackers.HelmetTrackerMode.YEAR) }
        onScroll {
            val scrolled = scroll.scroll(it, Trackers.archfiendItemLimit)
            if (scrolled) updateLines()
            scrolled
        }
        updateLines()

        Register.onTick(20) { updateLines() }
        Register.onTick {
            val open = isCraftingScreenOpen()
            val scrolls = SCREENS.any { it(mc.gui.screen()) }
            if (open == inventoryOpen && scrolls == canScroll) return@onTick
            inventoryOpen = open
            canScroll = scrolls
            updateLines()
        }
    }

    /** The columns are as wide as the widest item of all, so nothing moves while scrolling. */
    override fun generateLines(): List<OverlayTextLine> {
        val items = items(counts ?: return emptyList())
        val sum = Sum.of(items)
        val lines = mutableListOf<OverlayTextLine>()
        if (inventoryOpen) {
            changeSellType.refresh()
            changeSort.refresh()
            lines += listOf(changeView, delimiter, changeSellType.line, changeSort.line)
            when (Trackers.archfiendTracker) {
                Trackers.HelmetTrackerMode.YEAR -> lines += resetYear
                Trackers.HelmetTrackerMode.SESSION -> lines += resetSession
                Trackers.HelmetTrackerMode.TOTAL, Trackers.HelmetTrackerMode.OFF -> Unit
            }
        }
        lines += OverlayTextLine("$YELLOW${BOLD}Archfiend Helmet $GRAY(${Trackers.archfiendTracker.label})")
        val all = listed(items)
        val window = window(all)
        val widths = itemWidths(all.map(::legacyCells))
        window.shown.forEach { item ->
            val cells = legacyCells(item).map { if (item.hidden && it.isNotEmpty()) "$GRAY$STRIKETHROUGH${it.removeFormatting()}" else it }
            lines += tableRow(cells, widths, if (Trackers.archfiendCompactLoot) details(item) else null) { toggleHidden(item.key) }
        }
        position(window, canScroll)?.let { lines += OverlayTextLine("$DARK_GRAY   $it") }
        val totals = listOf(
            listOf("$GRAY - ${GREEN}Doubled:", "$AQUA${formatNumber(sum.doubled, true)}", percent(sum.doubled, sum.amount), "$GOLD+${formatNumber(sum.gained)}"),
            listOf("$GRAY - ${RED}Deleted:", "$AQUA${formatNumber(sum.deleted, true)}", percent(sum.deleted, sum.amount), "$RED-${formatNumber(sum.lost)}"),
            listOf("$GRAY - ${YELLOW}Profit:", "", "", "${if (sum.profit < 0) "$RED" else "$GOLD+"}${formatNumber(sum.profit)}"),
        )
        val totalWidths = columnWidths(totals)
        totals.forEach { lines += tableRow(it, totalWidths) }
        return lines
    }

    private fun window(all: List<Item>) =
        scroll.window(all, Trackers.archfiendItemLimit, Triple(Trackers.archfiendTracker, Trackers.archfiendSort, Trackers.archfiendCompactLoot))

    /** "1-10 of 31", with how to see the others where there is a mouse. Null when all items are shown. */
    private fun position(window: ScrollList.Window<Item>, canScroll: Boolean): String? =
        window.position?.let { if (canScroll) "$it, scroll for more" else it }

    private fun legacyCells(item: Item): List<String> {
        val name = "$GRAY - ${item.color}${item.name}:"
        if (Trackers.archfiendCompactLoot) {
            return listOf(name, "${signColor(item.net.toLong(), GREEN)}${signed(item.net, true)}", coins(abs(item.profit), if (item.profit < 0) "$RED-" else "$GOLD+"))
        }
        return listOf(
            name,
            "$GREEN+${formatNumber(item.doubled, true)}", coins(item.gained, "$GOLD+"),
            "$RED-${formatNumber(item.deleted, true)}", coins(item.lost, "$RED-"),
        )
    }

    /** "+1", "-1" or "0". */
    private fun signed(number: Number, withCommas: Boolean = false): String =
        (if (number.toLong() > 0) "+" else "") + formatNumber(number, withCommas)

    private fun signColor(number: Long, positive: ChatFormatting): ChatFormatting = if (number > 0) positive else if (number < 0) RED else GRAY

    /** Everything about an item, for hovering over it with [Trackers.archfiendCompactLoot]. */
    internal fun details(item: Item): String = listOf(
        "${item.color}${item.name}",
        "${GREEN}Doubled: $AQUA${formatNumber(item.doubled, true)}x $GRAY($GOLD+${formatNumber(item.gained)}$GRAY)",
        "${RED}Deleted: $AQUA${formatNumber(item.deleted, true)}x $GRAY($RED-${formatNumber(item.lost)}$GRAY)",
        "${YELLOW}Profit: ${signColor(item.profit, GOLD)}${signed(item.profit)}",
        "${GRAY}Current price: $GOLD${formatNumber(item.price)}",
    ).joinToString("\n")

    /** Keeps the last result: the lines are made again every second, but their texts rarely change. */
    private class Last<K, V>(private val create: (K) -> V) : (K) -> V {
        private var last: Pair<K, V>? = null
        override fun invoke(input: K): V = (last?.takeIf { it.first == input } ?: (input to create(input)).also { last = it }).second
    }

    private val itemWidths = Last(::columnWidths)
    /** Measures each text once per change of the rows. So the String overload of Font.width is enough here. */
    @Suppress("EfficientTextOverloads")
    private val widestTexts = Last { rows: List<GridRow> -> widest(rows) { mc.font.width(it) } }

    /**
     * The width of every column, with a space between them. A column without any text takes none.
     * Only runs when the texts changed because [itemWidths] keeps the last result. So the String overload of Font.width
     * measures each text once and needs no cached FormattedCharSequence.
     */
    @Suppress("EfficientTextOverloads")
    private fun columnWidths(rows: List<List<String>>): List<Int> {
        if (rows.isEmpty()) return emptyList()
        val space = mc.font.width(" ")
        return rows.first().indices.map { i ->
            val width = rows.maxOf { mc.font.width(it[i]) }
            if (i == 0 || width == 0) width else width + space
        }
    }

    /**
     * The [cells] as one line: the name on the left, the numbers right aligned in their column. [tooltip] shows for all
     * of it. An empty cell gets a space, a line without text would ignore the mouse.
     */
    private fun tableRow(cells: List<String>, widths: List<Int>, tooltip: String? = null, onClick: () -> Unit = {}): List<OverlayTextLine> = cells.mapIndexed { i, text ->
        val line = OverlayTextLine(if (text.isEmpty() && widths[i] > 0) " " else text, linebreak = i == cells.lastIndex, minWidth = widths[i], alignRight = i > 0).onClick(onClick)
        if (tooltip == null) return@mapIndexed line
        line.onHover { drawContext, textRenderer ->
            val scaleFactor = mc.window.guiScale
            RenderUtils2D.drawHoveringString(drawContext, tooltip, mc.mouseHandler.xpos() / scaleFactor, mc.mouseHandler.ypos() / scaleFactor, textRenderer)
        }
    }

    /**
     * How many of one item the helmet doubled and deleted, in the color it has in [DianaLoot] or of its rarity. The coins
     * are at the current [price], like in Diana Loot.
     */
    data class Item(val key: String, val hidden: Boolean, val name: String, val color: ChatFormatting, val doubled: Int, val deleted: Int, val price: Long) {
        val gained: Long get() = price * doubled
        val lost: Long get() = price * deleted
        /** What is left of the item after both, with what that made. */
        val net: Int get() = doubled - deleted
        val profit: Long get() = gained - lost
    }

    /** All items added up, also the ones that are not listed. */
    data class Sum(val doubled: Int, val deleted: Int, val gained: Long, val lost: Long) {
        val amount: Int get() = doubled + deleted
        val profit: Long get() = gained - lost

        companion object {
            fun of(items: List<Item>) = Sum(items.sumOf { it.doubled }, items.sumOf { it.deleted }, items.sumOf { it.gained }, items.sumOf { it.lost })
        }
    }

    /** The Total view before any display filters, regardless of which view is selected. */
    internal fun totalProfit(): Long = Sum.of(items(DataManager.archfiendHelmetData.total)).profit

    /** Every item of [counts]. Hiding one has its own key, so it stays in Diana Loot. */
    private fun items(counts: HelmetCounts): List<Item> = (counts.doubled.keys + counts.deleted.keys).map { name ->
        val id = ArchfiendHelmet.itemId(name)
        val key = "archfiend:$id"
        Item(
            key, key in DataManager.sboData.hideTrackerLines, ArchfiendHelmet.displayName(name), itemColor(id),
            counts.doubled[name] ?: 0, counts.deleted[name] ?: 0, ItemPrices.getItemPrice(id),
        )
    }

    /**
     * The items above the minimum price, in the order of [Trackers.archfiendSort]. Hidden ones are only there in the
     * inventory, to show them again.
     */
    private fun listed(items: List<Item>): List<Item> {
        val inventory = isCraftingScreenOpen()
        return items.filter { it.price >= Trackers.archfiendMinPriceCoins && (inventory || !it.hidden) }
            .sortedWith(order(Trackers.archfiendSort, Trackers.archfiendCompactLoot))
    }

    /** An amount is the one its line shows. */
    internal fun order(sort: Trackers.ArchfiendSort, compact: Boolean): Comparator<Item> {
        fun amount(item: Item) = if (compact) item.net else item.doubled + item.deleted
        val mostValuable = compareByDescending<Item> { it.price }
        return when (sort) {
            Trackers.ArchfiendSort.PRICE_DESC -> mostValuable
            Trackers.ArchfiendSort.PRICE_ASC -> compareBy { it.price }
            Trackers.ArchfiendSort.AMOUNT_DESC -> compareByDescending(::amount).then(mostValuable)
            Trackers.ArchfiendSort.AMOUNT_ASC -> compareBy(::amount).then(mostValuable)
            Trackers.ArchfiendSort.DOUBLED -> compareByDescending<Item> { it.doubled }.then(mostValuable)
            Trackers.ArchfiendSort.DELETED -> compareByDescending<Item> { it.deleted }.then(mostValuable)
        }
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
        /** The year and the session can be reset, the total not. */
        val resettable: Boolean,
        val items: List<Item>,
        /** Which of the items these are, see [position]. */
        val position: String?,
        /** The widest text of every column over all items, for [trackerGrid]. */
        val widest: List<String>,
        val itemCoins: Boolean,
        val compact: Boolean,
        val sum: Sum,
        val inventory: Boolean
    )

    /** For the tooltip of the new look. */
    private var shownItems: List<Item> = emptyList()

    override fun tooltip(id: String): String? {
        if (!Trackers.archfiendCompactLoot) return null
        val key = rowId(id) ?: return null
        return shownItems.find { it.key == key }?.let(::details)
    }

    override fun view(): View {
        val mode = Trackers.archfiendTracker
        val items = items(counts ?: HelmetCounts())
        val all = listed(items)
        val window = window(all)
        shownItems = window.shown
        return View(
            mode = TextUtil.toTitleCase("$mode"),
            sellType = TextUtil.toTitleCase(Trackers.bazaarSettingDiana.name),
            sort = Trackers.archfiendSort.label,
            resettable = mode == Trackers.HelmetTrackerMode.YEAR || mode == Trackers.HelmetTrackerMode.SESSION,
            items = window.shown,
            position = position(window, canScroll),
            widest = if (window.position == null) emptyList() else widestTexts(all.map { row(it, Trackers.archfiendItemCoins, Trackers.archfiendCompactLoot) }),
            itemCoins = Trackers.archfiendItemCoins,
            compact = Trackers.archfiendCompactLoot,
            sum = Sum.of(items),
            inventory = isCraftingScreenOpen()
        )
    }

    override fun NodeBuilder.content(view: View) {
        tracker("archfiend") {
            head("Archfiend Helmet") {
                if (view.inventory) {
                    badge(view.sellType, "sell", clickable = true)
                    badge(view.sort, "sort", clickable = true)
                    if (view.resettable) badge("Reset", "reset", clickable = true, extraClass = "danger")
                }
                badge(view.mode, "mode", view.inventory)
            }
            trackerGrid(view.items.map { row(it, view.itemCoins, view.compact) }, view.widest)
            view.position?.let { hint(it) }
            if (view.items.isNotEmpty()) separator()
            trackerGrid(totals(view.sum))
            if (view.inventory) hint("Click an item to hide it, the badges to change them")
        }
    }

    internal fun row(item: Item, showCoins: Boolean, compact: Boolean = false): GridRow = GridRow(
        item.key,
        if (compact) listOfNotNull(
            GridCell(item.name, nameClass(item.color)),
            GridCell(signed(item.net, true), if (item.net > 0) "tracker-value gain-count" else if (item.net < 0) "tracker-value loss-count" else "tracker-extra"),
            GridCell(if (item.profit == 0L) "" else signed(item.profit), if (item.profit < 0) "tracker-coins loss" else "tracker-coins").takeIf { showCoins },
        ) else listOfNotNull(
            GridCell(item.name, nameClass(item.color)),
            GridCell("+${formatNumber(item.doubled, true)}", "tracker-value gain-count"),
            GridCell(if (item.gained == 0L) "" else "+${formatNumber(item.gained)}", "tracker-coins").takeIf { showCoins },
            GridCell("-${formatNumber(item.deleted, true)}", "tracker-value loss-count"),
            GridCell(if (item.lost == 0L) "" else "-${formatNumber(item.lost)}", "tracker-coins loss").takeIf { showCoins },
        ),
        item.hidden,
    )

    internal fun totals(sum: Sum): List<GridRow> {
        fun row(name: String, color: ChatFormatting?, count: String, percent: String, coins: String, coinsClass: String) =
            GridRow(null, listOf(GridCell(name, nameClass(color)), GridCell(count, "tracker-value"), GridCell(percent, "tracker-extra"), GridCell(coins, coinsClass)))
        return listOf(
            row("Doubled", GREEN, formatNumber(sum.doubled, true), "${calcPercentOne(sum.doubled, sum.amount)}%", "+${formatNumber(sum.gained)}", "tracker-coins"),
            row("Deleted", RED, formatNumber(sum.deleted, true), "${calcPercentOne(sum.deleted, sum.amount)}%", "-${formatNumber(sum.lost)}", "tracker-coins loss"),
            row("Profit", null, "", "", (if (sum.profit < 0) "" else "+") + formatNumber(sum.profit), if (sum.profit < 0) "tracker-value loss" else "tracker-value profit"),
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
            "reset" -> askReset(Trackers.archfiendTracker)
            else -> {
                rowId(id)?.let(::toggleHidden)
                return
            }
        }
        updateLines()
    }

    private fun percent(count: Int, total: Int): String = "$GRAY($AQUA${calcPercentOne(count, total)}%$GRAY)"
}
