package net.sbo.mod.overlays

import net.sbo.mod.diana.CommonMob
import net.sbo.mod.diana.RareMob
import net.minecraft.ChatFormatting
import net.minecraft.ChatFormatting.*
import net.minecraft.world.item.ItemStack
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.mod.SBO.mc
import net.sbo.mod.config.nextOption
import net.sbo.mod.diana.tracker.Counters
import net.sbo.mod.diana.tracker.Tracker
import net.sbo.mod.guis.ConfirmGui
import net.sbo.mod.overlays.OverlayUtils.LootItemData
import net.sbo.mod.partyfinder.StatReporter
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.diana.DianaRates.dropPercent
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.SboTimerManager
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.configs.diana.DianaTracker
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.guis.GuiCloseEvent
import net.sbo.mod.utils.events.impl.guis.GuiOpenEvent
import net.sbo.mod.utils.overlay.*
import net.sbo.mod.utils.render.RenderUtils2D
import net.sbo.mod.utils.data.configs.diana.DianaItemsData
import net.sbo.mod.utils.events.impl.game.ItemDropEvent
import net.sbo.mod.utils.events.impl.game.PlayerInteractAction
import net.sbo.mod.utils.events.impl.game.PlayerInteractEvent
import net.sbo.mod.utils.events.impl.game.StartAttackingEvent
import net.sbo.mod.utils.game.ItemLookup
import net.sbo.mod.utils.game.World
import java.util.concurrent.TimeUnit
import net.sbo.mod.diana.DianaRates
import net.sbo.mod.diana.DianaState
import net.sbo.mod.utils.TextUtil
import net.sbo.mod.utils.game.ItemPrices
import net.sbo.mod.utils.math.NumberUtil
import net.sbo.mod.utils.time.TimeUtil
import net.sbo.mod.utils.events.annotations.SboModule

@SboModule
object DianaLoot : DianaOverlay<DianaLoot.View>("Diana Loot", Trackers.TrackerLook.LOOT, { Trackers.lootTracker != Trackers.TrackerMode.OFF }) {
    private var isSellTypeHovered = false
    private val timerLine: OverlayTextLine = OverlayTextLine("")

    private val changeView: OverlayTextLine = OverlayUtils.createClickableTextLine(
        text = "${YELLOW}Change View",
        hoverText = "$YELLOW${UNDERLINE}Change View",
        defaultText = "${YELLOW}Change View",
        onClick = {
            Trackers.lootTracker = Trackers.lootTracker.nextOption()
            updateLines()
        },
        lineBreak = false
    )

    private val delimiter = OverlayTextLine(" | ", linebreak = false)

    private val changeSellType: OverlayTextLine = OverlayUtils.createClickableTextLine(
        text = "",
        onClick = {
            Trackers.bazaarSettingDiana = Trackers.bazaarSettingDiana.nextOption()
            updateLines()
        },
        onMouseEnter = {
            isSellTypeHovered = true
            updateLines()
        },
        onMouseLeave = {
            isSellTypeHovered = false
            updateLines()
        }
    )

    private val changeSort: OverlayTextLine = OverlayTextLine("")
        .onClick {
            Trackers.lootSort = Trackers.lootSort.nextOption()
            updateLines()
        }
        .onMouseEnter {
            changeSort.text = "$YELLOW${UNDERLINE}Sort: ${Trackers.lootSort.label}"
        }
        .onMouseLeave {
            changeSort.text = "${YELLOW}Sort: ${Trackers.lootSort.label}"
        }

    private val resetSession = OverlayUtils.createClickableTextLine(
        text = "${RED}Reset Session",
        hoverText = "$RED${UNDERLINE}Reset Session",
        defaultText = "${RED}Reset Session",
        onClick = {
            resetSession()
        }
    )

    /** Resets the session tracker after the player confirmed it, from the Reset badge and /sboresetsession. */
    fun askResetSession() {
        ConfirmGui.confirmReset("Reset the session tracker?", "The loot, mobs and time of this session start from zero.") {
            resetSession()
            Chat.chat("§6[SBO] §aDiana session tracker has been reset.")
        }
    }

    fun resetSession() {
        SboTimerManager.timerSession.reset()
        SboTimerManager.timerCoaSession.reset()
        DataManager.dianaTrackerSessionData.reset()
        DataManager.save(DataManager::dianaTrackerSessionData)
        updateLines()
        DianaMobs.updateLines()
    }

    /** The id of the CoA Coins line, the tracker field with the coins leveled into any CoA. */
    private const val COA_ID = "COA_COINS"

    private val LOOT_ITEMS = listOf(
        LootItemData("MYTHOLOGICAL_DYE", "Mythological Dye", RED, short = "Dye"),
        LootItemData("MYTH_THE_FISH", "Myth the Fish", RED),
        LootItemData("SHIMMERING_WOOL", "Shimmering Wool", RED, combined = true, dropMob = RareMob.KING, short = "Wool"),
        LootItemData("MANTI_CORE", "Manti-core", RED, combined = true, dropMob = RareMob.MANTICORE),
        LootItemData("KING_MINOS_SHARD", "King Minos Shard", RED, isRarerDrop = true),
        LootItemData("FATEFUL_STINGER", "Fateful Stinger", LIGHT_PURPLE, combined = true, dropMob = RareMob.MANTICORE),
        LootItemData("CHIMERA", "Chimera", LIGHT_PURPLE, combined = true, dropMob = RareMob.INQ, short = "Chim"),
        LootItemData("BRAIN_FOOD", "Brain Food", DARK_PURPLE, combined = true, dropMob = RareMob.SPHINX),
        LootItemData("LOOTING_7", "Looting 7", LIGHT_PURPLE, combined = true, dropMob = RareMob.SPHINX, short = "Loot 7"),
        LootItemData("MINOS_RELIC", "Minos Relic", DARK_PURPLE, isRarerDrop = true, dropMob = CommonMob.MINOS_CHAMPION, short = "Relic"),
        LootItemData("SPHINX_SHARD", "Sphinx Shard", DARK_PURPLE, isRarerDrop = true),
        LootItemData("BRAIDED_GRIFFIN_FEATHER", "Braided Griffin Feather", DARK_PURPLE, isRarerDrop = true, short = "Braided"),
        LootItemData("DAEDALUS_STICK", "Daedalus Stick", GOLD, isRarerDrop = true, dropMob = CommonMob.MINOTAUR),
        LootItemData("MINOTAUR_SHARD", "Minotaur Shard", GOLD, isRarerDrop = true),
        LootItemData("CROWN_OF_GREED", "Crown of Greed", GOLD, isRarerDrop = true),
        LootItemData(COA_ID, "CoA Coins", GOLD),
        LootItemData("GRIFFIN_FEATHER", "Griffin Feather", GOLD, short = "Feather"),
        LootItemData("MYTHOS_FRAGMENT", "Mytho Fragment", GOLD),
        LootItemData("WASHED_UP_SOUVENIR", "Washed-up Souvenir", GOLD, isRarerDrop = true),
        LootItemData("CRETAN_URN", "Cretan Urn", DARK_GREEN),
        LootItemData("DWARF_TURTLE_SHELMET", "Dwarf Turtle Shelmet", DARK_GREEN),
        LootItemData("CROCHET_TIGER_PLUSHIE", "Crochet Tiger Plushie", DARK_GREEN),
        LootItemData("ANTIQUE_REMEDIES", "Antique Remedies", DARK_GREEN),
        LootItemData("CRETAN_BULL_SHARD", "Cretan Bull Shard", DARK_GREEN),
        LootItemData("HARPY_SHARD", "Harpy Shard", DARK_GREEN),
        LootItemData("MINOS_HUNTER_SHARD", "Minos Hunter Shard", DARK_GREEN),
        LootItemData("HILT_OF_REVELATIONS", "Hilt of Revelations", BLUE),
        LootItemData("ANCIENT_CLAW", "Ancient Claw", BLUE),
        LootItemData("ENCHANTED_ANCIENT_CLAW", "Enchanted Ancient Claw", BLUE),
        LootItemData("ENCHANTED_GOLD", "Enchanted Gold", BLUE),
        LootItemData("FAKE_SHURIKEN", "Shuriken", RED, negativeValue = true),
    )

    private val ITEM_COLORS = LOOT_ITEMS.associate { it.id to it.color }

    /** The color of the Diana drop [itemId], null for items that are none. */
    internal fun itemColor(itemId: String): ChatFormatting? = ITEM_COLORS[itemId]

    fun init() {
        initOverlays()
        updateTimerText()
        updateLines()
        shurikenTracker()

        Register.onTick { updateTimerText() }
        Register.onTick(20) {
            updateLines()
        }
    }

    @SboEvent
    fun onGuiClose(event: GuiCloseEvent) {
        if (CRAFTING_PLAYER_INVENTORY_FILTER(event.screen)) {
            overlay.removeLines(listOf(changeView, delimiter, changeSellType, changeSort, resetSession))
            updateLines()
        }
    }

    @SboEvent
    fun onGuiOpen(event: GuiOpenEvent) {
        if (CRAFTING_PLAYER_INVENTORY_FILTER(event.screen)) {
            updateLines()
        }
    }

    // A shuriken counts once it leaves the inventory shortly after a click with one in hand; drops and
    // moving stacks in a screen only resync the count
    private val SHURIKEN_USE_WINDOW_NANOS = TimeUnit.MILLISECONDS.toNanos(1500)
    private var shurikenClickAtNanos: Long? = null
    private var shurikenDropAtNanos: Long? = null
    // -1 while no click is being watched
    private var shurikenCount = -1

    private fun shurikenTracker() {
        Register.onTick {
            if (shurikenCount < 0) return@onTick
            val now = System.nanoTime()
            if (shurikenClickAtNanos.let { it == null || now - it > SHURIKEN_USE_WINDOW_NANOS } || !isDiana()) {
                shurikenCount = -1
                return@onTick
            }
            val count = countShurikens()
            val used = shurikenCount - count
            val droppedRecently = shurikenDropAtNanos?.let { now - it <= SHURIKEN_USE_WINDOW_NANOS } == true
            val moved = mc.gui.screen() != null || droppedRecently
            if (used > 0 && !moved) Tracker.trackItem("FAKE_SHURIKEN", used, enforceCooldown = false)
            shurikenCount = count
        }
    }

    @SboEvent
    fun shurikenUse(event: PlayerInteractEvent) {
        // useItemOn falls through to useItem when the block does nothing, so only watch useItem
        if (event.action != PlayerInteractAction.USE_ITEM) return
        if (isDiana() && event.player.mainHandItem.isShuriken()) onShurikenClick()
    }

    @SboEvent
    fun shurikenAttack(event: StartAttackingEvent) {
        if (isDiana() && event.getMainHandItem().isShuriken()) onShurikenClick()
    }

    @SboEvent
    fun shurikenDrop(event: ItemDropEvent) {
        shurikenDropAtNanos = System.nanoTime()
    }

    private fun onShurikenClick() {
        // Counted before the server takes the shuriken away
        if (shurikenCount < 0) shurikenCount = countShurikens()
        shurikenClickAtNanos = System.nanoTime()
    }

    private fun countShurikens(): Int {
        val player = mc.player ?: return 0
        return player.inventory.nonEquipmentItems.sumOf { if (it.isShuriken()) it.count else 0 }
    }

    private fun isDiana() = World.isInHub() && DianaState.hasSpade && DataManager.dianaTrackerMayorData.items.TOTAL_BURROWS > 0

    private fun ItemStack.isShuriken(): Boolean = !isEmpty && ItemLookup(this).sbId == "FAKE_SHURIKEN"

    /** Red minus in front of the price of used up items like shurikens. */
    private fun lossPrefix(data: LootItemData, amount: Int) = if (data.negativeValue && amount > 0) "$RED-" else ""

    private fun createLootLine(data: LootItemData, tracker: DianaTracker): OverlayTextLine {
        val itemName = data.id
        val amount = tracker.getAmountOf(itemName)
        val color = if (Trackers.npcOnlyPrices && data.id == "WASHED_UP_SOUVENIR") DARK_GREEN else data.color
        val formattedName = "$color${data.name}: $AQUA${NumberUtil.formatNumber(amount, withCommas = true)}"
        val price = lossPrefix(data, amount) + ItemPrices.getItemPriceFormatted(itemName.replace("_LS", ""), amount)
        val percent = data.dropMob?.let { mob ->
            dropPercent(tracker.items, tracker.mobs, itemName, mob)
        }
        val percentText = percent?.let { " $GRAY($AQUA$it%$GRAY)" }.orEmpty()
        val hidePrice = Trackers.npcOnlyPrices && ItemPrices.getItemPrice(itemName.replace("_LS", ""), amount) == 0L
        val formattedText = "${if (hidePrice) "$DARK_GRAY  -  " else "$GOLD$price"} $GRAY| $formattedName$percentText"
        val line = OverlayTextLine(formattedText).onClick { toggleHidden(itemName) }
            .setCondition {
                val meetsZeroValueCondition = amount > 0 || !Trackers.hideUnobtainedItems
                val meetsManualHideCondition = !(!isCraftingScreenOpen() && itemName in DataManager.sboData.hideTrackerLines)
                meetsZeroValueCondition && meetsManualHideCondition
            }
        if (itemName in DataManager.sboData.hideTrackerLines) {
            line.text = "$GRAY$STRIKETHROUGH${formattedText.removeFormatting()}"
        }
        return line
    }

    /** The CoA Coins line of the old look. The amount is the coins leveled into any CoA, the price is the CoA profit. The hover shows [coaDetails]. */
    private fun createCoaLine(tracker: DianaTracker): OverlayTextLine {
        val coins = tracker.items.COA_COINS
        val row = coaRow(tracker, hidden = COA_ID in DataManager.sboData.hideTrackerLines)
        val excluded = if (row.extra != null) " $GRAY[${RED}EXCLUDED$GRAY]" else ""
        val price = if (row.price == "-") "$DARK_GRAY  -  " else "$GOLD${row.price}"
        val text = "$price $GRAY| ${GOLD}${row.name}: $AQUA${row.value}$excluded"
        val details = coaDetails(tracker)
        val line = OverlayTextLine(text).onClick { toggleHidden(COA_ID) }
            .setCondition {
                (coins > 0 || !Trackers.hideUnobtainedItems) &&
                    (isCraftingScreenOpen() || COA_ID !in DataManager.sboData.hideTrackerLines)
            }
            .onHover { drawContext, textRenderer ->
                val scaleFactor = mc.window.guiScale
                val mouseX = mc.mouseHandler.xpos() / scaleFactor
                val mouseY = mc.mouseHandler.ypos() / scaleFactor
                RenderUtils2D.drawHoveringString(drawContext, details, mouseX, mouseY, textRenderer)
            }
        if (row.hidden) {
            line.text = "$GRAY$STRIKETHROUGH${text.removeFormatting()}"
        }
        return line
    }

    private fun createCombinedLootLine(data: LootItemData, tracker: DianaTracker): OverlayTextLine {
        val itemNameBase = data.id
        val itemNameLs = "${data.id}_LS"
        val amountBase = tracker.getAmountOf(itemNameBase)
        val amountLs = tracker.getAmountOf(itemNameLs)
        val totalAmount = amountBase + amountLs
        val hidePrices = Trackers.npcOnlyPrices && ItemPrices.getItemPrice(itemNameBase, totalAmount) == 0L
        val priceLs = if (hidePrices) "$DARK_GRAY  -  " else "$GOLD${ItemPrices.getItemPriceFormatted(itemNameLs.replace("_LS", ""), amountLs)}"
        val priceCombined = if (hidePrices) "$DARK_GRAY  -  " else "$GOLD${ItemPrices.getItemPriceFormatted(itemNameBase, totalAmount)}"
        val percent = data.dropMob?.let { mob ->
            dropPercent(tracker.items, tracker.mobs, itemNameBase, mob)
        }
        val percentText = percent?.let { " $GRAY($AQUA$it%$GRAY)" }.orEmpty()
        val percentLs = (data.dropMob as? RareMob)?.let { mob ->
            dropPercent(tracker.items, tracker.mobs, itemNameLs, mob)
        }
        val percentLsText = percentLs?.let { " $GRAY($AQUA$it%$GRAY)" }.orEmpty()
        val color = if (Trackers.npcOnlyPrices && data.id == "WASHED_UP_SOUVENIR") DARK_GREEN else data.color
        val baseText = "$priceCombined $GRAY| $color${data.name}: $AQUA${NumberUtil.formatNumber(amountBase,
            withCommas = true
        )}$percentText"
        val lsText = "$priceLs $GRAY| $color${data.name} $GRAY[${AQUA}LS$GRAY]: $AQUA${NumberUtil.formatNumber(amountLs,
            withCommas = true
        )}$percentLsText"
        val combinedText = "$baseText $GRAY[${AQUA}LS$GRAY:$AQUA${NumberUtil.formatNumber(amountLs, withCommas = true)}$GRAY]"

        val details = "$YELLOW${TextUtil.toTitleCase(itemNameBase.replace("_", " ").lowercase())} LS Details:\n$lsText"
        val line = OverlayTextLine(combinedText).onClick { toggleHidden(itemNameBase) }
            .setCondition {
                (totalAmount > 0 || !Trackers.hideUnobtainedItems) &&
                    (isCraftingScreenOpen() || itemNameBase !in DataManager.sboData.hideTrackerLines)
            }
            .onHover { drawContext, textRenderer ->
                val scaleFactor = mc.window.guiScale
                val mouseX = mc.mouseHandler.xpos() / scaleFactor
                val mouseY = mc.mouseHandler.ypos() / scaleFactor

                RenderUtils2D.drawHoveringString(
                    drawContext,
                    details,
                    mouseX, mouseY, textRenderer
                )
            }
        if (itemNameBase in DataManager.sboData.hideTrackerLines) {
            line.text = "$GRAY$STRIKETHROUGH${combinedText.removeFormatting()}"
        }
        return line
    }

    /** One loot line: the item, its lootshare line ([ls]) or both in one ([combined]). */
    private data class LootLine(val data: LootItemData, val ls: Boolean = false, val combined: Boolean = false) {
        val id get() = if (ls) "${data.id}_LS" else data.id
    }

    /** The loot lines in the order picked in "Loot Sort", ties keep the default order. */
    private fun lootLines(tracker: DianaTracker, compact: Boolean = false): List<LootLine> {
        val combine = Trackers.combineLootLines
        val lines = buildList {
            for (data in LOOT_ITEMS) {
                if (compact && !showInCompactLoot(data, tracker)) continue
                add(LootLine(data, combined = data.combined && combine))
                if (!compact && data.combined && !combine) add(LootLine(data, ls = true))
            }
        }
        return when (Trackers.lootSort) {
            Trackers.LootSort.DEFAULT -> lines
            Trackers.LootSort.PRICE_DESC -> sortLootLines(lines, descending = true) { worth(it, tracker) }
            Trackers.LootSort.PRICE_ASC -> sortLootLines(lines) { worth(it, tracker) }
            Trackers.LootSort.AMOUNT_DESC -> sortLootLines(lines, descending = true) { amount(it, tracker) }
            Trackers.LootSort.AMOUNT_ASC -> sortLootLines(lines) { amount(it, tracker) }
            // The lootshare line stays below its item
            Trackers.LootSort.CUSTOM -> {
                val order = customOrder(ORDER, ITEM_IDS)
                sortLootLines(lines) { order.indexOf(it.data.id) }
            }
        }
    }

    private fun <K : Comparable<K>> sortLootLines(
        lines: List<LootLine>,
        descending: Boolean = false,
        key: (LootLine) -> K
    ): List<LootLine> {
        if (lines.size < 2) return lines
        val keyedLines = lines.mapTo(ArrayList(lines.size)) { it to key(it) }
        val comparator = compareBy<Pair<LootLine, K>> { it.second }
        keyedLines.sortWith(if (descending) comparator.reversed() else comparator)
        return keyedLines.map { it.first }
    }

    private fun showInCompactLoot(data: LootItemData, tracker: DianaTracker): Boolean {
        if (data.short == null || data.id in DataManager.sboData.hideTrackerLines) return false
        if (!Trackers.hideUnobtainedItems) return true
        val amount = tracker.getAmountOf(data.id)
        val lsAmount = if (data.combined) tracker.getAmountOf("${data.id}_LS") else 0
        return amount + lsAmount > 0
    }

    private fun amount(line: LootLine, tracker: DianaTracker): Int {
        if (line.id == COA_ID) return tracker.items.COA_COINS.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return tracker.getAmountOf(line.id) + if (line.combined) tracker.getAmountOf("${line.data.id}_LS") else 0
    }

    // Used up items count as a loss, like in the profit
    private fun worth(line: LootLine, tracker: DianaTracker): Long {
        if (line.id == COA_ID) return coaValue(tracker).toLong()
        return ItemPrices.getItemPrice(line.data.id, amount(line, tracker)).let { if (line.data.negativeValue) -it else it }
    }

    // The custom order is by item, its lootshare line moves with it
    private const val ORDER = "loot"
    private val ITEM_IDS = LOOT_ITEMS.map { it.id }

    /** The stat lines that only have a hover and can't be hidden. */
    private val TOOLTIP_ROWS = setOf("burrows", "coins", "profit")

    private fun itemOf(row: Row): String? = row.id?.removeSuffix("_LS")

    data class View(
        val mode: String,
        val sellType: String,
        val sort: String,
        val session: Boolean,
        val rows: List<Row>,
        val stats: List<Row>,
        val inventory: Boolean,
        // Arrows on the lines, with the Custom sort in the inventory
        val reorder: Boolean
    )

    private val modernTooltips = HashMap<String, String>()

    override fun view(): View {
        modernTooltips.clear()
        val type = Trackers.lootTracker
        val inventory = isCraftingScreenOpen()
        val sellType = TextUtil.toTitleCase(Trackers.bazaarSettingDiana.name)
        val sort = Trackers.lootSort.label
        val reorder = inventory && Trackers.lootSort == Trackers.LootSort.CUSTOM
        val tracker = getDianaTracker(type) ?: return View("", sellType, sort, false, emptyList(), emptyList(), inventory, reorder)
        val rows = lootLines(tracker).mapNotNull { lootRow(it.data, tracker, inventory, it.ls, it.combined) }
        return View(TextUtil.toTitleCase("$type"), sellType, sort, type == Trackers.TrackerMode.SESSION, rows, statRows(tracker, type), inventory, reorder)
    }

    // One loot line of the new look, null while it is hidden; [ls] for the lootshare line, [combined] for both in one
    private fun lootRow(data: LootItemData, tracker: DianaTracker, inventory: Boolean, ls: Boolean = false, combined: Boolean = false): Row? {
        val id = if (ls) "${data.id}_LS" else data.id
        // Hidden lines only show (crossed out) in the inventory, to unhide them
        val hidden = id in DataManager.sboData.hideTrackerLines
        if (hidden && !inventory) return null
        if (id == COA_ID) {
            if (tracker.items.COA_COINS <= 0 && Trackers.hideUnobtainedItems) return null
            return coaRow(tracker, hidden)
        }
        val amount = tracker.getAmountOf(id)
        val lsAmount = if (combined) tracker.getAmountOf("${data.id}_LS") else 0
        if (amount + lsAmount <= 0 && Trackers.hideUnobtainedItems) return null
        val dropMob = data.dropMob
        val percent = dropMob?.let { "${dropPercent(tracker.items, tracker.mobs, id, it)}%" }
        val lsText = if (combined) "LS ${NumberUtil.formatNumber(lsAmount, withCommas = true)}" else null
        val hidePrice = Trackers.npcOnlyPrices && ItemPrices.getItemPrice(data.id, amount + lsAmount) == 0L
        return Row(
            id = id,
            name = if (ls) "${data.name} LS" else data.name,
            color = if (Trackers.npcOnlyPrices && data.id == "WASHED_UP_SOUVENIR") DARK_GREEN else data.color,
            value = NumberUtil.formatNumber(amount, withCommas = true),
            extra = listOfNotNull(percent, lsText).joinToString("  ").ifEmpty { null },
            price = if (hidePrice) "-" else lossPrefix(data, amount + lsAmount) + ItemPrices.getItemPriceFormatted(data.id, amount + lsAmount),
            hidden = hidden
        )
    }

    /** Both looks show the coins leveled into CoAs separately from their sale value. */
    internal fun coaRow(tracker: DianaTracker, hidden: Boolean): Row {
        return Row(
            id = COA_ID,
            name = "CoA Coins",
            color = GOLD,
            value = NumberUtil.formatNumber(tracker.items.COA_COINS),
            extra = if (Trackers.excludeCoaFromProfit) "Excluded" else null,
            price = formattedCoaProfit(tracker),
            hidden = hidden
        )
    }

    private fun statRows(tracker: DianaTracker, type: Trackers.TrackerMode): List<Row> {
        val timer = timer(type)
        val totalProfit = shownProfit(tracker)
        val burrowsPerHr = DianaRates.getBurrowsPerHr(tracker, timer)
        val profitPerHr = profitPerHour(tracker, totalProfit)
        modernTooltips["profit"] = profitBreakdown(
            NumberUtil.formatNumber(profitPerHr), profitPerBurrow(tracker, totalProfit), tracker
        )
        val rows = mutableListOf(
            Row("burrows", "Burrows", null, NumberUtil.formatNumber(tracker.items.TOTAL_BURROWS, withCommas = true), if (burrowsPerHr.isNaN()) null else "$burrowsPerHr/h"),
            Row("coins", "Coins", null, NumberUtil.formatNumber(tracker.items.COINS), null, valueClass = "coins"),
            Row("profit", "Profit", null, NumberUtil.formatNumber(totalProfit), if (profitPerHr > 0.0) "${NumberUtil.formatNumber(profitPerHr)}/h" else null, valueClass = "profit"),
            Row(null, "Playtime", null, formatPlaytime(tracker.items.TIME), if (timer.isRunning()) null else "Paused")
        )
        if (type == Trackers.TrackerMode.TOTAL) rows += Row(null, "Events", null, DataManager.pastDianaEventsData.events.size.toString())
        return rows
    }

    override fun NodeBuilder.content(view: View) {
        tracker("loot") {
            head("Diana Loot") {
                if (view.inventory) {
                    badge(view.sellType, "sell", clickable = true)
                    badge(view.sort, "sort", clickable = true)
                    if (view.session) badge("Reset", "reset", clickable = true, extraClass = "danger")
                }
                badge(view.mode, "mode", view.inventory)
            }
            rows(view.rows, view.reorder, ::itemOf)
            separator()
            view.stats.forEach { row(it) }
            if (view.reorder) hint("Click an item to hide it, the arrows to move it")
            else if (view.inventory) hint("Click an item to hide it, the badges to change them")
        }
    }

    override fun compactLines(): List<CompactLine>? {
        if (!Trackers.isCompact(Trackers.CompactTracker.LOOT)) return null
        val type = Trackers.lootTracker
        val tracker = getDianaTracker(type) ?: return emptyList()
        // Only the main loot, the lootshare drops added after a +
        val entries = lootLines(tracker, compact = true).map { line ->
            val data = line.data
            val amount = tracker.getAmountOf(data.id)
            val lsAmount = if (data.combined) tracker.getAmountOf("${data.id}_LS") else 0
            val ls = if (lsAmount > 0) "+${NumberUtil.formatNumber(lsAmount, withCommas = true)}" else ""
            Entry(data.short, data.color, NumberUtil.formatNumber(amount, withCommas = true) + ls)
        }
        val timer = timer(type)
        val totalProfit = shownProfit(tracker)
        val profitPerHr = profitPerHour(tracker, totalProfit)
        val burrowsPerHr = DianaRates.getBurrowsPerHr(tracker, timer)
        val head = CompactLine("Loot", listOfNotNull(
            Entry(null, null, TextUtil.toTitleCase("$type")),
            Entry(null, null, formatPlaytime(tracker.items.TIME)),
            if (timer.isRunning()) null else Entry(null, null, "Paused")
        ))
        val profit = CompactLine(null, listOfNotNull(
            Entry("Profit", GOLD, NumberUtil.formatNumber(totalProfit)),
            if (profitPerHr > 0.0) Entry(null, null, "${NumberUtil.formatNumber(profitPerHr)}/h") else null
        ))
        val burrows = CompactLine(null, listOfNotNull(
            Entry("Burrows", null, NumberUtil.formatNumber(tracker.items.TOTAL_BURROWS, withCommas = true)),
            if (burrowsPerHr.isNaN()) null else Entry(null, null, "$burrowsPerHr/h")
        ))
        return listOf(head) + packed(entries) + profit + burrows
    }

    override fun elementClicked(id: String) {
        if (moveClicked(id, ORDER, ITEM_IDS) { view().rows.asSequence().mapNotNull(::itemOf).distinct().toList() }) return
        when (id) {
            "mode" -> {
                Trackers.lootTracker = Trackers.lootTracker.nextOption()
                updateLines()
            }
            "sell" -> {
                Trackers.bazaarSettingDiana = Trackers.bazaarSettingDiana.nextOption()
                updateLines()
            }
            "sort" -> {
                Trackers.lootSort = Trackers.lootSort.nextOption()
                updateLines()
            }
            "reset" -> askResetSession()
            // Burrows, coins and profit only have a tooltip
            else -> rowId(id)?.takeIf { it !in TOOLTIP_ROWS }?.let(::toggleHidden)
        }
    }

    override fun tooltip(id: String): String? {
        val tracker = getDianaTracker(Trackers.lootTracker) ?: return null
        val row = rowId(id) ?: return null
        if (row == "burrows") return verifiedBph()
        modernTooltips[row]?.let { return it }
        val details = when (row) {
            "coins" -> coinBreakdown(tracker)
            "profit" -> return null
            COA_ID -> coaDetails(tracker)
            else -> LOOT_ITEMS.find { it.id == row && it.combined && Trackers.combineLootLines }
                ?.let { lsDetails(it, tracker) } ?: return null
        }
        modernTooltips[row] = details
        return details
    }

    private fun timer(type: Trackers.TrackerMode) = when (type) {
        Trackers.TrackerMode.TOTAL -> SboTimerManager.timerTotal
        Trackers.TrackerMode.SESSION -> SboTimerManager.timerSession
        else -> SboTimerManager.timerMayor
    }

    /** Profit per hour of Diana playtime. [totalProfit] already holds the CoA profit, see [shownProfit]. */
    internal fun profitPerHour(tracker: DianaTracker, totalProfit: Long): Double {
        val playTimeHrs = tracker.items.TIME.toDouble() / TimeUnit.HOURS.toMillis(1)
        return if (playTimeHrs > 0) totalProfit / playTimeHrs else 0.0
    }

    /** The profit the overlay shows. It is the item profit plus the CoA profit of the same tracker, without it with [Trackers.excludeCoaFromProfit]. */
    internal fun shownProfit(tracker: DianaTracker): Long = totalProfit(tracker) + coaProfit(tracker)

    /** Excluding CoA from the total still shows its market value. NPC-only pricing gives it no value. */
    private fun coaValue(tracker: DianaTracker): Double =
        if (Trackers.npcOnlyPrices) 0.0 else CrownOfAvarice.getProfit(tracker)

    private fun formattedCoaProfit(tracker: DianaTracker, perHour: Boolean = false): String {
        if (Trackers.npcOnlyPrices) return "-"
        return NumberUtil.formatNumber(if (perHour) CrownOfAvarice.getProfitPerHour(tracker) else CrownOfAvarice.getProfit(tracker))
    }

    fun coaProfit(tracker: DianaTracker): Long =
        if (Trackers.excludeCoaFromProfit) 0L else coaValue(tracker).toLong()

    private fun profitPerBurrow(tracker: DianaTracker, totalProfit: Long): Any {
        val totalBurrows = tracker.items.TOTAL_BURROWS
        return if (totalBurrows > 0) NumberUtil.formatNumber(totalProfit / totalBurrows) else 0.0
    }

    /**
     * The hover of the Burrows line in the Event tracker: what other players see in the party finder, counted by the SBO
     * server from the reports of this event. Null in the other trackers and before the server sent a value.
     */
    private fun verifiedBph(): String? {
        if (Trackers.lootTracker != Trackers.TrackerMode.EVENT) return null
        val text = StatReporter.partyFinderText ?: return null
        return "$YELLOW${BOLD}Burrows/h\n${GOLD}Verified: $AQUA$text"
    }

    private fun coinBreakdown(tracker: DianaTracker): String =
        """
        $YELLOW${BOLD}Coin Break Down:
        ${GOLD}Treasure: $AQUA${NumberUtil.formatNumber(tracker.items.COINS - tracker.items.FISH_COINS - tracker.items.SCAVENGER_COINS)}
        ${GOLD}Four-Eyed Fish: $AQUA${NumberUtil.formatNumber(tracker.items.FISH_COINS)}
        ${GOLD}Scavenger: $AQUA${NumberUtil.formatNumber(tracker.items.SCAVENGER_COINS)}
        """.trimIndent()

    /** The profit tooltip. The CoA lines show the CoA profit and its profit per hour of CoA playtime. */
    private fun profitBreakdown(profitPerHr: Any, profitPerBurrow: Any, tracker: DianaTracker): String {
        val excluded = if (Trackers.excludeCoaFromProfit) " $GRAY(excluded)" else ""
        return """
            $GOLD$profitPerHr coins/hr
            $GOLD$profitPerBurrow coins/burrow
            $GOLD${formattedCoaProfit(tracker)} from CoA$excluded
            $GOLD${formattedCoaProfit(tracker, perHour = true)} coins/hr from CoA
        """.trimIndent()
    }

    /** The hover of the CoA Coins line: the coins leveled into any CoA while doing Diana and their profit. */
    private fun coaDetails(tracker: DianaTracker): String {
        val excluded = if (Trackers.excludeCoaFromProfit) " $GRAY(excluded)" else ""
        return """
            $YELLOW${BOLD}CoA Coins
            ${GOLD}Coins leveled into your CoAs: $AQUA${NumberUtil.formatNumber(tracker.items.COA_COINS)}
            ${GOLD}Profit: $AQUA${formattedCoaProfit(tracker)}$excluded
            ${GOLD}Profit/h: $AQUA${formattedCoaProfit(tracker, perHour = true)}
        """.trimIndent()
    }

    private fun lsDetails(data: LootItemData, tracker: DianaTracker): String {
        val itemNameLs = "${data.id}_LS"
        val amountLs = tracker.getAmountOf(itemNameLs)
        val hidePrices = Trackers.npcOnlyPrices && ItemPrices.getItemPrice(data.id, tracker.getAmountOf(data.id) + amountLs) == 0L
        val priceLs = if (hidePrices) "$DARK_GRAY  -  " else "$GOLD${ItemPrices.getItemPriceFormatted(data.id, amountLs)}"
        val percentLs = (data.dropMob as? RareMob)?.let { " $GRAY($AQUA${dropPercent(tracker.items, tracker.mobs, itemNameLs, it)}%$GRAY)" }.orEmpty()
        val color = if (Trackers.npcOnlyPrices && data.id == "WASHED_UP_SOUVENIR") DARK_GREEN else data.color
        return "$YELLOW${TextUtil.toTitleCase(data.id.replace("_", " ").lowercase())} LS Details:\n" +
            "$priceLs $GRAY| $color${data.name} $GRAY[${AQUA}LS$GRAY]: $AQUA${NumberUtil.formatNumber(amountLs, withCommas = true)}$percentLs"
    }

    override fun generateLines(): List<OverlayTextLine> {
        val type = Trackers.lootTracker
        val tracker = getDianaTracker(type) ?: run {
            return@generateLines emptyList()
        }

        val isCraftingOpen = CRAFTING_PLAYER_INVENTORY_FILTER(mc.gui.screen())
        val lines = mutableListOf<OverlayTextLine>()

        updateControlLines(lines, isCraftingOpen)
        lines.add(OverlayTextLine("$YELLOW${BOLD}Diana Loot $GRAY($YELLOW${TextUtil.toTitleCase("$type")}$GRAY)"))
        lines.addAll(generateLootLines(tracker))
        lines.addAll(generateStatisticsLines(tracker, type))

        return lines
    }

    private fun getDianaTracker(type: Trackers.TrackerMode): DianaTracker? {
        return when (type) {
            Trackers.TrackerMode.TOTAL -> DataManager.dianaTrackerTotalData
            Trackers.TrackerMode.EVENT -> DataManager.dianaTrackerMayorData
            Trackers.TrackerMode.SESSION -> DataManager.dianaTrackerSessionData
            Trackers.TrackerMode.OFF -> null
        }
    }

    private fun updateControlLines(lines: MutableList<OverlayTextLine>, isCraftingOpen: Boolean) {
        val screenOpen = isCraftingOpen || isCraftingScreenOpen()
        val sellTypeText = if (isSellTypeHovered) {
            "$YELLOW$UNDERLINE${TextUtil.toTitleCase(Trackers.bazaarSettingDiana.name)}"
        } else {
            "$YELLOW${TextUtil.toTitleCase(Trackers.bazaarSettingDiana.name)}"
        }
        changeSellType.text = sellTypeText
        changeSort.text = "${YELLOW}Sort: ${Trackers.lootSort.label}"

        if (screenOpen) {
            lines.addAll(listOf(changeView, delimiter, changeSellType, changeSort))
            if (Trackers.lootTracker == Trackers.TrackerMode.SESSION) lines.add(resetSession)
        }
    }

    private fun generateLootLines(tracker: DianaTracker): List<OverlayTextLine> {
        return lootLines(tracker).map { line ->
            when {
                line.id == COA_ID -> createCoaLine(tracker)
                line.combined -> createCombinedLootLine(line.data, tracker)
                line.ls -> createLootLine(line.data.copy(
                    id = line.id,
                    name = "${line.data.name} $GRAY[${AQUA}LS$GRAY]",
                    combined = false,
                    isRarerDrop = true
                ), tracker)
                else -> createLootLine(line.data, tracker)
            }
        }
    }

    private fun generateStatisticsLines(tracker: DianaTracker, type: Trackers.TrackerMode): List<OverlayTextLine> {
        val timer = when (type) {
            Trackers.TrackerMode.TOTAL -> SboTimerManager.timerTotal
            Trackers.TrackerMode.EVENT -> SboTimerManager.timerMayor
            Trackers.TrackerMode.SESSION -> SboTimerManager.timerSession
            else -> SboTimerManager.timerMayor
        }
        val totalBurrows = tracker.items.TOTAL_BURROWS
        val totalProfitValue = shownProfit(tracker)
        val playTimeHrs = tracker.items.TIME.toDouble() / TimeUnit.HOURS.toMillis(1)
        val totalEvents = DataManager.pastDianaEventsData.events.size

        val burrowsPerHr = DianaRates.getBurrowsPerHr(tracker, timer)
        val bphText = if (burrowsPerHr.isNaN()) "" else " $GRAY[$AQUA$burrowsPerHr$GRAY/${AQUA}hr$GRAY]"

        val profitPerHr = NumberUtil.formatNumber(if (playTimeHrs > 0) totalProfitValue / playTimeHrs else 0.0)
        val profitPerBurrow = if (totalBurrows > 0) NumberUtil.formatNumber(totalProfitValue / totalBurrows) else 0.0

        val stats = mutableListOf(
            OverlayTextLine("${GRAY}Burrows: $AQUA${NumberUtil.formatNumber(totalBurrows, withCommas = true)}$bphText"),
            createCoinLine(tracker),
            createProfitLine(totalProfitValue, profitPerHr, profitPerBurrow, tracker)
        )

        stats.add(timerLine)
        if (type == Trackers.TrackerMode.TOTAL) stats.add(OverlayTextLine("${YELLOW}Total Events: $AQUA$totalEvents"))

        return stats
    }

    private fun createCoinLine(tracker: DianaTracker): OverlayTextLine {
        val details = coinBreakdown(tracker)
        return OverlayTextLine("${GOLD}Raw Coins: $AQUA${NumberUtil.formatNumber(tracker.items.COINS)}")
            .onHover { drawContext, textRenderer ->
                val scaleFactor = mc.window.guiScale
                val mouseX = mc.mouseHandler.xpos() / scaleFactor
                val mouseY = mc.mouseHandler.ypos() / scaleFactor
                RenderUtils2D.drawHoveringString(
                    drawContext,
                    details,
                    mouseX, mouseY, textRenderer
                )
            }
    }

    private fun createProfitLine(totalProfitValue: Long, profitPerHr: Any, profitPerBurrow: Any, tracker: DianaTracker): OverlayTextLine {
        val details = profitBreakdown(profitPerHr, profitPerBurrow, tracker)
        val pphText = if (profitPerHr == "NaN" || profitPerHr == "0.0") "" else "$GRAY[$AQUA$profitPerHr$GRAY/${AQUA}hr$GRAY]"
        return OverlayTextLine("${YELLOW}Profit: $AQUA${NumberUtil.formatNumber(totalProfitValue)} $pphText")
            .onHover { drawContext, textRenderer ->
                val scaleFactor = mc.window.guiScale
                val mouseX = mc.mouseHandler.xpos() / scaleFactor
                val mouseY = mc.mouseHandler.ypos() / scaleFactor
                RenderUtils2D.drawHoveringString(drawContext, details, mouseX, mouseY, textRenderer)
            }
    }

    /** The item profit plus the coins. Coins a CoA consumed are never tracked, see [CrownOfAvarice.consumesCoins]. The CoA profit is not in here, see [shownProfit]. */
    fun totalProfit(tracker: DianaTracker): Long = profitByItem(tracker).values.sum() + tracker.items.COINS

    private val excludedProfitFields = setOf(
        "TIME",
        "TOTAL_BURROWS",
        "COINS",
        "SCAVENGER_COINS",
        "FISH_COINS",
        "COA_COINS",
        "CURRENT_COA_START_COINS",
        "COA_TIME",
        "COA_MAXED"
    )

    /** Used up items (shurikens), their worth counts against the profit. */
    private val lossFields = LOOT_ITEMS.asSequence().filter { it.negativeValue }.map { it.id }.toSet()

    private val profitFields = DianaItemsData::class.java.declaredFields
        .asSequence()
        .filterNot { it.name in excludedProfitFields }
        .map { field ->
            val getter: (DianaItemsData) -> Int = Counters.items[field.name] ?: run {
                field.isAccessible = true
                { items: DianaItemsData -> field.getInt(items) }
            }
            val sign = if (field.name in lossFields) -1 else 1
            Triple(field.name.replace("_LS", ""), getter, sign)
        }
        .toList()

    /** Coins worth of every dropped item with a price (field name without "_LS", lootshare drops added in), coins not included. */
    fun profitByItem(tracker: DianaTracker): Map<String, Long> {
        val profit = HashMap<String, Long>()

        for ((itemName, getter, sign) in profitFields) {
            val itemValue = getter(tracker.items)
            if (itemValue <= 0) continue

            val itemPrice = ItemPrices.getItemPrice(itemName)
            if (itemPrice <= 0) continue

            profit[itemName] = (profit[itemName] ?: 0L) + sign * itemPrice * itemValue
        }

        return profit
    }

    private fun formatPlaytime(milliseconds: Long): String =
        TimeUtil.formatTime(milliseconds, hoursInsteadOfDays = Trackers.lootPlaytimeInHours)

    private fun updateTimerText() {
        val type = Trackers.lootTracker
        val tracker = when (type) {
            Trackers.TrackerMode.TOTAL -> DataManager.dianaTrackerTotalData
            Trackers.TrackerMode.EVENT -> DataManager.dianaTrackerMayorData
            Trackers.TrackerMode.SESSION -> DataManager.dianaTrackerSessionData
            Trackers.TrackerMode.OFF -> {
                timerLine.text = ""
                return
            }
        }

        val timer = when (type) {
            Trackers.TrackerMode.TOTAL -> SboTimerManager.timerTotal
            Trackers.TrackerMode.EVENT -> SboTimerManager.timerMayor
            Trackers.TrackerMode.SESSION -> SboTimerManager.timerSession
            Trackers.TrackerMode.OFF -> {
                timerLine.text = ""
                return
            }
        }

        val formattedTime = formatPlaytime(tracker.items.TIME)
        val text = if (timer.isRunning()) {
            "${YELLOW}Playtime: $AQUA$formattedTime"
        } else {
            "${YELLOW}Playtime: $AQUA$formattedTime $GRAY[${RED}PAUSED$GRAY]"
        }
        timerLine.text = text
    }

}
