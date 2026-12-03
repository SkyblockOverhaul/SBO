package net.sbo.mod.overlays

import net.minecraft.ChatFormatting.GOLD
import net.minecraft.world.item.ItemStack
import net.sbo.guilib.core.dsl.NodeBuilder
import net.sbo.guilib.core.dsl.div
import net.sbo.guilib.core.dsl.item
import net.sbo.guilib.core.dsl.span
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.config.nextOption
import net.sbo.mod.guis.ConfirmGui
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.utils.overlay.CHAT_SCREEN_FILTER
import net.sbo.mod.utils.overlay.CRAFTING_PLAYER_INVENTORY_FILTER
import net.sbo.mod.utils.overlay.GuiLibOverlay
import net.sbo.mod.utils.overlay.Overlay
import net.sbo.mod.utils.overlay.OverlayTextLine
import net.sbo.mod.utils.math.NumberUtil.formatNumber
import net.sbo.mod.utils.HypixelModApi
import net.sbo.mod.utils.SboTimerManager
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.configs.diana.DianaTracker
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.guis.GuiCloseEvent
import net.sbo.mod.utils.events.impl.guis.GuiOpenEvent
import net.sbo.mod.utils.game.ItemLookup
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.game.isCrownOfAvarice
import net.sbo.mod.utils.overlay.isCraftingScreenOpen
import net.sbo.mod.utils.overlay.mustHaveSpade
import net.sbo.mod.utils.overlay.onlyInHub
import net.sbo.mod.utils.render.RenderUtils2D
import net.sbo.mod.diana.DianaState
import net.sbo.mod.utils.TextUtil
import net.sbo.mod.utils.game.ItemPrices
import net.sbo.mod.utils.time.TimeUtil

object CrownOfAvarice {
    private const val MAX_COINS = 1_000_000_000L
    private const val RATE_REFRESH_MS = 5_000L

    private val PROFIT_TOOLTIP =
        "${GOLD}Profit is calculated by taking the difference between the price of a clean CoA and a maxed CoA\n" +
            "${GOLD}multiplied by the number of coins earned and divided by 1b (the amount of coins needed to max a CoA)."

    // Both looks share one name, so they share the saved position; only the chosen one is shown
    private const val OVERLAY_NAME = "Diana Crown Of Avarice"

    // The new look, built with GuiLib (sbo:ui/coa/coa.css), a click on the view badge in the inventory changes the view
    private val overlay = GuiLibOverlay(
        OVERLAY_NAME, 10f, 10f,
        allowedScreens = listOf(CRAFTING_PLAYER_INVENTORY_FILTER, CHAT_SCREEN_FILTER),
        stylesheets = listOf("sbo:ui/coa/coa.css")
    )
        .setCondition { Trackers.coaTracker != Trackers.TrackerMode.OFF && !Trackers.isLegacy(Trackers.TrackerLook.COA) }
        .onlyInHub()
        .mustHaveSpade()
        .setExtraCondition { !primaryCoaUuid.isNullOrEmpty() }

    // The legacy look: Minecraft text lines like the other overlays, slightly better performance
    private val legacyOverlay = Overlay(OVERLAY_NAME, 10f, 10f, allowedScreens = listOf(CRAFTING_PLAYER_INVENTORY_FILTER, CHAT_SCREEN_FILTER))
        .setCondition { Trackers.coaTracker != Trackers.TrackerMode.OFF && Trackers.isLegacy(Trackers.TrackerLook.COA) }
        .onlyInHub()
        .mustHaveSpade()
        .setExtraCondition { !primaryCoaUuid.isNullOrEmpty() }

    private val changeView = OverlayUtils.createClickableTextLine(
        text = "§eChange View",
        hoverText = "§e§nChange View",
        onClick = {
            Trackers.coaTracker = Trackers.coaTracker.nextOption()
            updateLines()
        }
    )

    private var maxCOAPrice: Long = 0L
    private var cleanCOAPrice: Long = 0L

    var helmet: ItemStack? = null
    // The last CoA seen on your head, the header has no icon until then
    private var icon: ItemStack? = null
    var primaryCoaUuid: String? = null
    private var cachedCoaCoins: Long = -1L // Coins of the PRIMARY CoA only. -1 means that primary CoA isn't equipped
    private val tracker: DianaTracker?
        get() = when (Trackers.coaTracker) {
            Trackers.TrackerMode.TOTAL -> DataManager.dianaTrackerTotalData
            Trackers.TrackerMode.EVENT -> DataManager.dianaTrackerMayorData
            Trackers.TrackerMode.SESSION -> DataManager.dianaTrackerSessionData
            else -> null
        }

    // What the tick in init last saw, to notice changes
    private var lastHelmet: ItemStack? = null
    private var lastTrackerOn = false
    private var lastAlphaBlocked = false

    /** False while outside the hub or without a Diana spade. Coins gained then do not count, see [resetBaselines]. */
    private var wasDiana = false
    private var lastRateTime = 0L

    // Set by updateLines, the overlay is refreshed on the next tick: never while the game is still starting, and
    // several calls in one tick refresh it once
    private var dirty = true
    // Handled on the tick, the look setting can also change while the config loads
    private var lookChanged = false
    private var shownView: View? = null

    // On the Alpha Network without its separate data, tracking would write alpha coins into the main data
    private val alphaBlocked: Boolean get() = HypixelModApi.isAlpha && !DataManager.alphaActive

    fun init() {
        overlay.init()
        legacyOverlay.init()
        overlay.setLabel("Crown of Avarice", "CoA")
        legacyOverlay.setLabel("Crown of Avarice", "CoA")
        // The view badge in the top right changes the view
        overlay.onClick(".coa-mode") {
            Trackers.coaTracker = Trackers.coaTracker.nextOption()
            updateLines()
        }

        overlay.tooltip { id -> if (id == "profit") PROFIT_TOOLTIP else null }

        updateLines()
        updateCoaPrice()

        Register.onTick(20 * 60 * 30) { // Refresh every 30mins
            updateCoaPrice()
        }

        // The helmet slot holds a new ItemStack whenever the server changes it (equipping, more coins in the lore,
        // world change), so comparing the reference each tick finds every change without reading the lore.
        // Rates (/h, maxed in) move with the playtime, they are refreshed every few seconds while it runs.
        Register.onTick(1) {
            if (!World.isInHub() || !DianaState.hasSpade) {
                wasDiana = false
                return@onTick
            }

            val stack = mc.player?.inventory?.getItem(39)
            if (!wasDiana) {
                wasDiana = true
                resetBaselines()
                lastHelmet = null
            }
            val trackerOn = tracker != null
            val blocked = alphaBlocked
            // Turning the tracker on or the alpha data coming in or going reads the worn CoA again
            if (stack !== lastHelmet || trackerOn != lastTrackerOn || blocked != lastAlphaBlocked) {
                lastHelmet = stack
                lastTrackerOn = trackerOn
                lastAlphaBlocked = blocked
                onHelmetChanged(stack)
            }
            val time = tracker?.items?.coaTime ?: 0L
            if (time < lastRateTime || time - lastRateTime >= RATE_REFRESH_MS) {
                lastRateTime = time
                updateLines()
            }
            if (dirty) refresh()
        }

        // Only the CoA part of the tracker, the loot, mobs and Diana playtime stay
        Register.command("sboresetcoasession") {
            ConfirmGui.confirmReset("Reset the CoA session tracker?", "The Crown of Avarice coins and time of this session start from zero.") {
                resetCoa(DataManager.dianaTrackerSessionData, SboTimerManager.timerCoaSession)
                DataManager.save(DataManager::dianaTrackerSessionData)
                Chat.chat("§6[SBO] §aCoA session tracker has been reset.")
            }
        }

        Register.command("sboresetcoaevent") {
            ConfirmGui.confirmReset("Reset the CoA event tracker?", "The Crown of Avarice coins and time of this Diana event start from zero.") {
                resetCoa(DataManager.dianaTrackerMayorData, SboTimerManager.timerCoaMayor)
                DataManager.save(DataManager::dianaTrackerMayorData)
                Chat.chat("§6[SBO] §aCoA event tracker has been reset.")
            }
        }

        Register.command("sbosetprimarycoa") {
            helmet = mc.player?.inventory?.getItem(39)
            if (helmet == null) {
                Chat.chat("§6[SBO] §cFailed to detect your helmet")
                return@command
            }

            if (!helmet.isCrownOfAvarice()) {
                Chat.chat("§6[SBO] §cYour helmet is not a Crown of Avarice")
                return@command
            }

            if (tracker == null) {
                Chat.chat("§6[SBO] §cPlease enable your CoA tracker (Settings -> Trackers -> CoA Tracker) first")
                return@command
            }

            if (alphaBlocked) {
                Chat.chat("§6[SBO] §cThe CoA tracker only tracks on the Alpha Network with Debug -> Separate Alpha Data on")
                return@command
            }

            // Set primary CoA & currentCoins to the new CoA's values
            val uuid = ItemLookup(helmet!!).uuid
            DataManager.dianaStatsData.currentCoaUuid = uuid
            primaryCoaUuid = uuid

            val startCoins = getCurrentCoins(helmet)
            cachedCoaCoins = startCoins

            // Reset the start coins on all trackers
            listOf(
                DataManager.dianaTrackerTotalData,
                DataManager.dianaTrackerMayorData,
                DataManager.dianaTrackerSessionData
            ).forEach { it.items.CURRENT_COA_START_COINS = startCoins }

            Chat.chat("§6[SBO] §aYour primary CoA has been set to this CoA")

            updateLines()
        }
    }

    /**
     * Reads the worn CoA and counts its gained coins, only when the helmet changed (see the tick in init).
     * A worn CoA that is not the primary one becomes the primary one. Its coins are the new baseline.
     * So every CoA leveled counts, not only the first one.
     */
    private fun onHelmetChanged(stack: ItemStack?) {
        helmet = stack
        val worn = if (helmet.isCrownOfAvarice()) ItemLookup(helmet!!) else null
        // A new copy only when the item changed, the overlay re-renders when the icon is a different stack
        // The icon is only relevant for the new GuiLib overlay, avoid comparing all components of the ItemStack every call if legacy text-based overlay is used instead.
        if (overlay.checkCondition() && worn != null && icon.let { it == null || !isSameItemSameComponents(it, helmet!!) }) {
            icon = helmet!!.copy()
        }

        // The Alpha Network has copies of your items with the same UUID but other coins: counting them into the main
        // data would break the baselines of the real CoA, so it is only tracked there with the separate alpha data
        if (alphaBlocked) {
            cachedCoaCoins = -1L
            updateLines()
            return
        }

        // Load the saved primary UUID
        if (primaryCoaUuid == null && DataManager.dianaStatsData.currentCoaUuid.isNotEmpty()) {
            primaryCoaUuid = DataManager.dianaStatsData.currentCoaUuid
        }

        if (worn != null && tracker != null && worn.uuid != primaryCoaUuid) {
            primaryCoaUuid = worn.uuid
            DataManager.dianaStatsData.currentCoaUuid = worn.uuid

            // Baseline for ALL trackers, so the starting balance is never counted as profit
            val startCoins = getCurrentCoins(helmet)
            listOf(
                DataManager.dianaTrackerTotalData,
                DataManager.dianaTrackerMayorData,
                DataManager.dianaTrackerSessionData
            ).forEach { it.items.CURRENT_COA_START_COINS = startCoins }
        }

        // Only trust the coins if the CoA on our head is the primary one.
        cachedCoaCoins = if (worn != null && worn.uuid == primaryCoaUuid) {
            getCurrentCoins(helmet)
        } else {
            -1L
        }

        // Only count gains while the PRIMARY CoA is worn
        if (tracker != null && cachedCoaCoins != -1L) {
            // Update all trackers so Total/Event/Session stay in sync when you switch the setting
            listOf(
                DataManager.dianaTrackerTotalData,
                DataManager.dianaTrackerMayorData,
                DataManager.dianaTrackerSessionData
            ).forEach { t ->
                // -1 = baseline never set (fresh/reset tracker): set it without counting anything
                if (t.items.CURRENT_COA_START_COINS < 0) {
                    t.items.CURRENT_COA_START_COINS = cachedCoaCoins
                    return@forEach
                }

                val gained = cachedCoaCoins - t.items.CURRENT_COA_START_COINS
                if (gained > 0) {
                    t.items.COA_COINS += gained
                    t.items.CURRENT_COA_START_COINS = cachedCoaCoins // move the baseline forward
                } else if (gained < 0) {
                    // Coins consumed only grow, so fewer means another copy of the CoA (the Alpha Network copies
                    // the profile): start over from it without counting anything
                    t.items.CURRENT_COA_START_COINS = cachedCoaCoins
                }
            }
        }

        updateLines()
    }

    /**
     * Sets the baseline of all trackers to unset. The next read of the worn CoA sets it again without counting.
     * Called when Diana starts again, so coins the CoA gained outside of Diana never count.
     */
    private fun resetBaselines() {
        listOf(
            DataManager.dianaTrackerTotalData,
            DataManager.dianaTrackerMayorData,
            DataManager.dianaTrackerSessionData
        ).forEach { it.items.CURRENT_COA_START_COINS = -1L }
    }

    private fun isSameItemSameComponents(previous: ItemStack, current: ItemStack): Boolean {
        // A few early returns based on reference equality, faster path without having to compare each entry in the ItemStack#components map if they are equal.
        if (previous === current) return true
        if (previous.components === current.components) return true

        return ItemStack.isSameItemSameComponents(previous, current)
    }

    // The coins consumed baseline stays, coins gained from here on still count
    private fun resetCoa(data: DianaTracker, timer: SboTimerManager.SBOTimer) {
        timer.reset()
        data.items.COA_COINS = 0L
        updateLines()
    }

    /** Shows the current numbers, called whenever they change. */
    fun updateLines() {
        dirty = true
    }

    private fun refresh() {
        dirty = false
        if (lookChanged) {
            lookChanged = false
            overlay.loadPosition()
            legacyOverlay.loadPosition()
            shownView = null
        }
        val view = currentView()
        // Re-rendering means a full GuiLib layout pass, so only when something shown changed
        if (view == shownView) return
        shownView = view
        if (Trackers.isLegacy(Trackers.TrackerLook.COA)) legacyOverlay.setLines(legacyLines(view)) else overlay.setContent { content(view) }
    }

    /** Called when the look setting changes: the other overlay takes over on the next tick, at the same saved position. */
    fun onLookChanged() {
        lookChanged = true
        updateLines()
    }

    /** Everything the overlay shows, as text: equal views look the same. */
    private data class View(
        val icon: ItemStack?,
        val mode: String,
        // The look settings, see Trackers.lookClasses
        val lookClasses: String,
        val boxStyle: String?,
        val fillWidth: String,
        val percent: String,
        val maxed: Boolean,
        val coins: String,
        val earned: String,
        val earnedPerHour: String,
        val profit: String,
        val profitPerHour: String,
        val maxedIn: String,
        val notEquipped: Boolean,
        val alpha: Boolean,
        val inventory: Boolean,
        val lookNotice: Boolean
    )

    private fun currentView(): View {
        val coins = shownCoins()
        val percentTenths = if (coins >= 0L) {
            val cappedCoins = coins.coerceAtMost(MAX_COINS)
            ((cappedCoins * 1_000L + MAX_COINS / 2) / MAX_COINS)
                .let { if (coins < MAX_COINS) it.coerceAtMost(999L) else it }
        } else {
            0L
        }
        val percent = "${percentTenths / 10}.${percentTenths % 10}"
        return View(
            icon = icon,
            mode = TextUtil.toTitleCase(Trackers.coaTracker.name),
            lookClasses = Trackers.lookClasses(Trackers.TrackerLook.COA),
            boxStyle = Trackers.boxStyle(Trackers.TrackerLook.COA),
            // Whole tenths of a percent are finer than a pixel of the bar
            fillWidth = percent,
            percent = if (coins >= 0L) "$percent%" else "-",
            maxed = coins >= MAX_COINS,
            coins = if (coins >= 0L) formatNumber(coins) else "-",
            earned = formatNumber(getTotalCoins()),
            earnedPerHour = "${formatNumber(getCoinsPerHour())}/h",
            profit = formatNumber(getProfit()),
            profitPerHour = "${formatNumber(getProfitPerHour())}/h",
            maxedIn = maxedInText(coins),
            notEquipped = cachedCoaCoins == -1L,
            alpha = alphaBlocked,
            inventory = isCraftingScreenOpen(),
            lookNotice = DianaOverlay.showLookNotice()
        )
    }

    private fun legacyLines(view: View): List<OverlayTextLine> {
        val profitLine = OverlayTextLine("§7 - §aProfit: §b${view.profit} §7[§b${view.profitPerHour}§7]").onHover { drawContext, textRenderer ->
            val scaleFactor = mc.window.guiScale
            val mouseX = mc.mouseHandler.xpos() / scaleFactor
            val mouseY = mc.mouseHandler.ypos() / scaleFactor
            RenderUtils2D.drawHoveringString(drawContext, PROFIT_TOOLTIP, mouseX, mouseY, textRenderer)
        }

        val lines = mutableListOf(
            OverlayTextLine("§e§lCrown Of Avarice §7(§e${view.mode}§7)"),
            OverlayTextLine("§7 - §aCoins: §b${view.coins} §7/ 1B §8(${view.percent})"),
            OverlayTextLine("§7 - §aEarned: §b${view.earned} §7[§b${view.earnedPerHour}§7]"),
            profitLine,
            OverlayTextLine("§7 - §aMaxed In: §b${view.maxedIn}")
        )
        if (view.alpha) lines += OverlayTextLine("§7 - §cNot tracked on Alpha (Separate Alpha Data off)")
        else if (view.notEquipped) lines += OverlayTextLine("§7 - §cPrimary CoA not equipped")
        if (view.inventory) lines.add(0, changeView)
        return lines
    }

    private fun NodeBuilder.content(view: View) {
        val classes = buildString {
            append("coa").append(view.lookClasses)
        }
        div(className = classes, style = view.boxStyle) {
            div(className = "coa-head") {
                view.icon?.let { item(it, className = "coa-icon", decorations = false) }
                span(className = "coa-title") { +"Crown of Avarice" }
                span(className = if (view.inventory) "coa-mode clickable" else "coa-mode") { +view.mode }
            }
            div(className = "coa-progress") {
                div(className = if (view.maxed) "coa-bar maxed" else "coa-bar") {
                    div(className = "coa-fill", style = "width: ${view.fillWidth}%")
                }
                span(className = "coa-percent") { +view.percent }
            }
            row("Coins", view.coins, "/ 1B")
            row("Earned", view.earned, view.earnedPerHour)
            row("Profit", view.profit, view.profitPerHour, "profit", id = "profit")
            row("Maxed in", view.maxedIn)
            if (view.alpha) div(className = "coa-warn") { +"Not tracked on Alpha (Separate Alpha Data off)" }
            else if (view.notEquipped) div(className = "coa-warn") { +"Primary CoA not equipped" }
            if (view.inventory) div(className = "coa-hint") { +"Click the view to change it" }
            if (view.lookNotice) lookNotice("coa")
        }
    }

    private fun NodeBuilder.row(label: String, value: String, extra: String? = null, valueClass: String? = null, id: String? = null) {
        div(className = "coa-row", id = id) {
            span(className = "coa-label") { +label }
            span(className = if (valueClass != null) "coa-value $valueClass" else "coa-value") { +value }
            if (extra != null) span(className = "coa-extra") { +extra }
        }
    }

    /** Coins of the worn primary CoA, or the last known ones while it is not worn, -1 if unknown. */
    private fun shownCoins(): Long {
        if (cachedCoaCoins != -1L) return cachedCoaCoins
        return tracker?.items?.CURRENT_COA_START_COINS ?: -1L
    }

    private fun maxedInText(coins: Long): String {
        if (coins >= MAX_COINS) return "Maxed!"
        val hours = maxedIn(coins)
        // No estimate until something was earned in this view
        return if (hours.isFinite()) TimeUtil.formatTime((hours * 3_600_000).toLong()) else "-"
    }

    /** Profit/h = total CoA profit / hours played */
    fun getProfitPerHour(): Double = getProfitPerHour(tracker)

    /** CoA profit per hour of CoA playtime of [tracker]. The loot overlay passes its own tracker here. */
    fun getProfitPerHour(tracker: DianaTracker?): Double {
        val hours = (tracker?.items?.coaTime ?: 0L) / 3_600_000.0
        return if (hours > 0.0) getProfit(tracker) / hours else 0.0
    }

    /** Total profit from leveling COAs with this tracker */
    fun getProfit(): Double = getProfit(tracker)

    /** Total profit from leveling COAs with [tracker]. The loot overlay passes its own tracker here. */
    fun getProfit(tracker: DianaTracker?): Double {
        if (cleanCOAPrice <= 0L || maxCOAPrice <= 0L) updateCoaPrice()

        val profitPerCOA = maxCOAPrice - cleanCOAPrice
        return profitPerCOA * (tracker?.items?.COA_COINS ?: 0L) / MAX_COINS.toDouble()
    }

    /** Total coins made from leveling COAs with this tracker */
    private fun getTotalCoins(): Long = tracker?.items?.COA_COINS ?: 0L

    // Infinite while nothing was earned yet
    private fun maxedIn(coins: Long): Double = (MAX_COINS - coins.coerceAtLeast(0L)) / getCoinsPerHour()

    /** True while a CoA that is not maxed is worn. It consumes the coins you get, so the loot tracker does not count them as coins. */
    fun consumesCoins(): Boolean = getCurrentCoins() in 0L until MAX_COINS

    /** Current COA's coins, or -1 if the item isn't a CoA */
    private fun getCurrentCoins(item: ItemStack? = null): Long {
        val helmet = item ?: helmet
        if (!helmet.isCrownOfAvarice()) return -1L

        return ItemLookup(helmet!!).cleanLoreList
            .find { it.contains("Coins Consumed: ") } // Grab the Coins Consumed line
            ?.split(": ")?.lastOrNull() // Grab the number
            ?.replace(",", "")?.toLongOrNull() ?: 0L // Format it
    }

    private fun getCoinsPerHour(): Double {
        val ms = tracker?.items?.coaTime ?: 0L
        if (ms <= 0L) return 0.0

        return getTotalCoins() / (ms / 3_600_000.0)
    }

    private fun updateCoaPrice() {
        cleanCOAPrice = ItemPrices.getItemPrice("CROWN_OF_AVARICE")
        maxCOAPrice = ItemPrices.getItemPrice("CROWN_OF_AVARICE_MAXED")
    }

    // The click hint only shows in the inventory
    @SboEvent
    fun onGuiClose(event: GuiCloseEvent) {
        if (CRAFTING_PLAYER_INVENTORY_FILTER(event.screen)) updateLines()
    }

    @SboEvent
    fun onGuiOpen(event: GuiOpenEvent) {
        if (CRAFTING_PLAYER_INVENTORY_FILTER(event.screen)) updateLines()
    }
}
