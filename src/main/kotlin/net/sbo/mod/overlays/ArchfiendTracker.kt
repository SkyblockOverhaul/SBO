package net.sbo.mod.overlays

import net.minecraft.ChatFormatting.AQUA
import net.minecraft.ChatFormatting.BOLD
import net.minecraft.ChatFormatting.GOLD
import net.minecraft.ChatFormatting.GRAY
import net.minecraft.ChatFormatting.GREEN
import net.minecraft.ChatFormatting.RED
import net.minecraft.ChatFormatting.UNDERLINE
import net.minecraft.ChatFormatting.YELLOW
import net.sbo.mod.config.nextOption
import net.sbo.mod.diana.DianaRates.calcPercentOne
import net.sbo.mod.diana.tracker.ArchfiendHelmet
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.utils.TextUtil
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.configs.diana.DianaItemsData
import net.sbo.mod.utils.data.configs.diana.DianaTracker
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.game.ItemPrices
import net.sbo.mod.utils.math.NumberUtil.formatNumber
import net.sbo.mod.utils.overlay.CHAT_SCREEN_FILTER
import net.sbo.mod.utils.overlay.CRAFTING_PLAYER_INVENTORY_FILTER
import net.sbo.mod.utils.overlay.DirtyFlushableOverlay
import net.sbo.mod.utils.overlay.Overlay
import net.sbo.mod.utils.overlay.OverlayTextLine
import net.sbo.mod.utils.overlay.isCraftingScreenOpen
import net.sbo.mod.utils.overlay.mustHaveSpade
import net.sbo.mod.utils.overlay.onlyInHub

/**
 * What the High Class Archfiend Helmet doubled and deleted and the coins that made or cost, shown while it is worn.
 * Items worth [Trackers.archfiendMinPriceCoins] get their own line, the totals of all drops are at the bottom.
 */
@SboModule
object ArchfiendTracker : DirtyFlushableOverlay() {
    override val overlay = Overlay(
        "Diana Archfiend Helmet", 10f, 10f,
        allowedScreens = listOf(CRAFTING_PLAYER_INVENTORY_FILTER, CHAT_SCREEN_FILTER),
        exampleView = listOf(
            OverlayTextLine("$YELLOW${BOLD}Archfiend Helmet $GRAY(Event)"),
            OverlayTextLine("$GRAY - ${GOLD}Chimera I: $GREEN+3 $GRAY($GOLD+69M$GRAY) $RED-2 $GRAY($RED-46M$GRAY)"),
            OverlayTextLine("$GRAY - ${GREEN}Doubled: ${AQUA}52 $GRAY(${AQUA}52.00%$GRAY) $GOLD+30.5M"),
            OverlayTextLine("$GRAY - ${RED}Deleted: ${AQUA}48 $GRAY(${AQUA}48.00%$GRAY) $RED-12.1M"),
            OverlayTextLine("$GRAY - ${YELLOW}Profit: $GOLD+18.4M"),
        )
    )
        .setCondition { Trackers.archfiendTracker != Trackers.TrackerMode.OFF }
        .onlyInHub()
        .mustHaveSpade()
        .setExtraCondition { ArchfiendHelmet.isWorn }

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

    private val tracker: DianaTracker?
        get() = when (Trackers.archfiendTracker) {
            Trackers.TrackerMode.TOTAL -> DataManager.dianaTrackerTotalData
            Trackers.TrackerMode.EVENT -> DataManager.dianaTrackerMayorData
            Trackers.TrackerMode.SESSION -> DataManager.dianaTrackerSessionData
            else -> null
        }

    private var inventoryOpen = false

    fun init() {
        overlay.init()
        overlay.setLabel("Archfiend Helmet", "AH")
        updateLines()

        // Resets and profile switches change the numbers without a drop
        Register.onTick(20) { updateLines() }
        // The buttons are only there in the inventory
        Register.onTick {
            val open = isCraftingScreenOpen()
            if (open == inventoryOpen) return@onTick
            inventoryOpen = open
            updateLines()
        }
    }

    override fun generateLines(): List<OverlayTextLine> {
        val items = tracker?.items ?: return emptyList()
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
        itemLines(items).forEach { lines += OverlayTextLine(it) }
        lines += OverlayTextLine(line("${GREEN}Doubled", items.ARCHFIEND_DOUBLED, total) + " $GOLD+${formatNumber(items.ARCHFIEND_GAINED)}")
        lines += OverlayTextLine(line("${RED}Deleted", items.ARCHFIEND_DELETED, total) + " $RED-${formatNumber(items.ARCHFIEND_LOST)}")
        lines += OverlayTextLine("$GRAY - ${YELLOW}Profit: ${if (profit < 0) "$RED" else "$GOLD+"}${formatNumber(profit)}")
        return lines
    }

    /** "Chimera I: +3 (+69M) -2 (-46M)" for every item above the minimum price, in the order of [Trackers.archfiendSort]. */
    private fun itemLines(items: DianaItemsData): List<String> {
        val minPrice = Trackers.archfiendMinPriceCoins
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
            .filter { (_, price) -> price >= minPrice }
            .sortedWith(order)
            .map { (item, _) ->
                "$GRAY - $GOLD${ArchfiendHelmet.displayName(item)}: $GREEN+${formatNumber(doubled(item), true)}${coins(items.ARCHFIEND_GAINED_ITEMS[item], "$GOLD+")} " +
                    "$RED-${formatNumber(deleted(item), true)}${coins(items.ARCHFIEND_LOST_ITEMS[item], "$RED-")}"
            }.toList()
    }

    /** " (+69M)", nothing while there are no coins or the setting is off. */
    private fun coins(amount: Long?, prefix: String): String =
        if (!Trackers.archfiendItemCoins || amount == null || amount == 0L) "" else " $GRAY($prefix${formatNumber(amount)}$GRAY)"

    private fun line(name: String, count: Int, total: Int): String =
        "$GRAY - $name: $AQUA${formatNumber(count, true)} $GRAY($AQUA${calcPercentOne(count, total)}%$GRAY)"
}
