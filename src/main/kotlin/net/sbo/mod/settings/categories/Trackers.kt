package net.sbo.mod.settings.categories

import net.sbo.mod.config.Category
import net.sbo.mod.config.ObservableEntry
import net.sbo.mod.config.OffOption
import net.sbo.mod.config.Option
import net.sbo.mod.SBO.mc
import net.sbo.mod.guis.events.EventsGui
import net.sbo.mod.diana.LootshareParty
import net.sbo.mod.overlays.ArchfiendTracker
import net.sbo.mod.overlays.Chains
import net.sbo.mod.overlays.CrownOfAvarice
import net.sbo.mod.overlays.DianaLoot
import net.sbo.mod.overlays.DianaMobs
import net.sbo.mod.overlays.DianaStats
import net.sbo.mod.settings.previews.TrackerLookPreview

object Trackers : Category("Trackers") {
    override val section = "Diana"
    override val description = "The loot, mob, stats and magic find trackers. You can interact with the trackers in the inventory, /sbohud moves them."

    // Saved as the lower case names, the migration turns the names saved before into those

    enum class TrackerMode(override val label: String, override val description: String = "") : Option {
        @OffOption OFF("Off"),
        TOTAL("Total", "Everything you tracked, over all events."),
        EVENT("Event", "The current Diana event."),
        SESSION("Session", "Since you started the game, or since the last reset."),
    }

    enum class LootSort(override val label: String, override val description: String = "") : Option {
        DEFAULT("Default"),
        PRICE_DESC("Price ↓", "Most coins first."),
        PRICE_ASC("Price ↑", "Fewest coins first."),
        AMOUNT_DESC("Amount ↓", "Most dropped first."),
        AMOUNT_ASC("Amount ↑", "Fewest dropped first."),
        CUSTOM("Custom", "Your own order, set with the arrows on the lines in the inventory."),
    }

    /** What the Archfiend Helmet tracker shows. It is no Diana tracker, so it counts by SkyBlock year and not by Diana event. */
    enum class HelmetTrackerMode(override val label: String, override val description: String = "") : Option {
        @OffOption OFF("Off"),
        TOTAL("Total", "Everything the helmet did since you started tracking it."),
        YEAR("Year", "Since the current mayor was elected. It starts over with every election."),
        SESSION("Session", "Since you started the game, or since the last reset."),
    }

    /** Order of the items in the Archfiend Helmet tracker. */
    enum class ArchfiendSort(override val label: String, override val description: String = "") : Option {
        PRICE_DESC("Price ↓", "Most valuable item first."),
        PRICE_ASC("Price ↑", "Cheapest item first."),
        AMOUNT_DESC("Amount ↓", "Most doubled and deleted items first."),
        AMOUNT_ASC("Amount ↑", "Fewest doubled and deleted items first."),
        DOUBLED("Doubled ↓", "Most doubled items first."),
        DELETED("Deleted ↓", "Most deleted items first."),
    }

    // Order of the mob and stats tracker lines
    enum class LineSort(override val label: String, override val description: String = "") : Option {
        DEFAULT("Default"),
        HIGHEST("Highest ↓", "Highest count first."),
        LOWEST("Lowest ↑", "Lowest count first."),
        CUSTOM("Custom", "Your own order, set with the arrows on the lines in the inventory."),
    }

    enum class BazaarPrice(override val label: String, override val description: String) : Option {
        INSTASELL("Instasell", "What you get selling to buy orders right away."),
        SELLOFFER("Sell Offer", "What you get with a sell offer."),
    }

    // Was the two switches NPC Price Overrides and Ironman Overrides
    enum class PriceSource(override val label: String, override val description: String) : Option {
        MARKET("Bazaar & AH", "The market price of every item."),
        NPC_ITEMS("NPC for some items", "NPC prices for the pet item drops (Cretan Urn, Dwarf Turtle Shelmet, Antique Remedies, Washed Up Souvenir, Crochet Tiger Plushie) and the Hilt of Revelations, useful if you NPC sell them."),
        NPC_ONLY("NPC only (Ironman)", "Only NPC prices, items without one have no value."),
    }

    enum class TrackerFont(override val label: String) : Option {
        MINECRAFT("Minecraft"), INTER("Inter"),
    }

    // The trackers with a WeaveUI look, for the look settings that apply to several of them
    enum class TrackerLook(override val label: String) : Option {
        LOOT("Loot"), MOBS("Mobs"), STATS("Stats"), COA("CoA"), CHAINS("Chains"), LOOTSHARE("Lootshare"), ARCHFIEND("Archfiend Helmet"),
    }

    // The box of tracker.css and coa.css, rgba(14, 14, 16, 0.78)
    private const val DEFAULT_BACKGROUND_OPACITY = 78

    // The trackers with a compact look, in both looks
    enum class CompactTracker(override val label: String) : Option {
        LOOT("Loot"), MOBS("Mobs"), STATS("Stats"),
    }

    init {
        button {
            title = "Open Events"
            text = "Open Events"
            description = "Opens the Events menu: the running Diana event, your saved trackers of previous events and the total, with details and comparisons. You can also open it with /sboevents."
            onClick {
                mc.schedule { EventsGui.open() }
            }
        }

        sub {
            this.title = "Trackers"
        }
    }

    var lootTracker by ObservableEntry(
        option(TrackerMode.EVENT) {
            this.name = literal("Loot Tracker")
            this.description = literal(
                """
                Shows your Diana loot, /sbohud to move the overlay.
                §bNOTE!: You can interact with the tracker in the inventory!!!§r
                By clicking on a loot line you can hide/unhide it.
                Hovering over some lines may display additional information.
                """.trimIndent()
            )
        }
    ) { old, new ->
        if (old != new && new != TrackerMode.OFF) {
            DianaLoot.updateLines()
        }
    }

    var lootPlaytimeInHours by ObservableEntry(
        boolean(false) {
            this.name = literal("Playtime in Hours")
            this.since = "0.8.1-beta.2"
            this.description = literal("Shows Diana playtime in the Diana Loot HUD in hours and minutes for durations under a week, instead of going to days after 24h. E.g., instead of 1d 2h 30m, it will be 26h 30m to know exactly how many hours you've spent upfront. Durations over a week still turn to days to not show overly excessive amount of hours.")
            depends(notOff(::lootTracker))
        }
    ) { old, new ->
        if (old != new && lootTracker != TrackerMode.OFF) {
            DianaLoot.updateLines()
        }
    }

    var mobTracker by ObservableEntry(
        option(TrackerMode.OFF) {
            this.name = literal("Mob Tracker")
            this.description = literal(
                """
                Shows your Diana mob kills, /sbohud to move the overlay.
                §bNOTE!: You can interact with the tracker in the inventory!!!§r
                By clicking on a mob line you can hide/unhide it.
                Hovering over some lines may display additional information.
                """.trimIndent()
            )
        }
    ) { old, new ->
        if (old != new && new != TrackerMode.OFF) {
            DianaMobs.updateLines()
        }
    }

    var coaTracker by ObservableEntry(
        option(TrackerMode.OFF) {
            this.name = literal("CoA Tracker")
            this.since = "0.7.2-beta.1"
            this.description = literal(
                "Shows a tracker for the Crown of Avarice. \n" +
                    "/sbohud to move the overlay.\n"
            )
        }
    ) { old, new ->
        if (old != new && new != TrackerMode.OFF) {
            CrownOfAvarice.updateLines()
        }
    }

    var archfiendTracker by ObservableEntry(
        option(HelmetTrackerMode.OFF) {
            this.name = literal("Archfiend Helmet Tracker")
            this.since = "0.8.1"
            this.description = literal(
                "Shows how many items your High Class Archfiend Helmet doubled and deleted, and the coins that made or cost you at current prices. A tracker of its own: it counts every drop, not only Diana loot, and has its own resets (/sboresetarchfiendsession, /sboresetarchfiendyear). Only shown while you wear it. \n" +
                    "/sbohud to move the overlay.\n"
            )
        }
    ) { old, new ->
        if (old != new && new != HelmetTrackerMode.OFF) {
            ArchfiendTracker.updateLines()
        }
    }

    var archfiendMinPriceCoins by ObservableEntry(
        int(1_000_000) {
            this.name = literal("Minimum Item Price")
            this.since = "0.8.1"
            depends(notOff(::archfiendTracker))
            this.description = literal("The Archfiend Helmet Tracker lists every item worth at least this many coins, with how many were doubled and deleted. 250000 is 250k and 0 lists all items. The totals below always count every item.")
        }
    ) { old, new ->
        if (old != new) ArchfiendTracker.updateLines()
    }

    var archfiendItemLimit by ObservableEntry(
        int(10) {
            this.name = literal("Items Shown")
            this.since = "0.8.1"
            this.range = 1..100
            depends(notOff(::archfiendTracker))
            this.description = literal("How many items the Archfiend Helmet Tracker shows at once. With more items than that, scroll over the tracker in the inventory or chat to see the others.")
        }
    ) { old, new ->
        if (old != new) ArchfiendTracker.updateLines()
    }

    var archfiendSort by ObservableEntry(
        option(ArchfiendSort.PRICE_DESC) {
            this.name = literal("Archfiend Helmet Sort")
            this.since = "0.8.1"
            depends(notOff(::archfiendTracker))
            this.description = literal("Order of the items in the Archfiend Helmet Tracker. It can also be changed by clicking Sort above the tracker in the inventory.")
        }
    ) { old, new ->
        if (old != new) ArchfiendTracker.updateLines()
    }

    var archfiendItemCoins by ObservableEntry(
        boolean(true) {
            this.name = literal("Item Coins")
            this.since = "0.8.1"
            depends(notOff(::archfiendTracker))
            this.description = literal("Shows in brackets how many coins the doubled and deleted items in the Archfiend Helmet Tracker are worth.")
        }
    ) { old, new ->
        if (old != new) ArchfiendTracker.updateLines()
    }

    var archfiendCompactLoot by ObservableEntry(
        boolean(false) {
            this.name = literal("Compact Loot")
            this.since = "0.8.1"
            depends(notOff(::archfiendTracker))
            this.description = literal("Shows only what is left of each item in the Archfiend Helmet Tracker: 8 doubled and 7 deleted are +1, with the profit or loss of both together. The amount sorts use that number too. Hover over an item in the inventory or chat to see everything.")
        }
    ) { old, new ->
        if (old != new) ArchfiendTracker.updateLines()
    }

    var archfiendResetSessionOnRestart by boolean(false) {
        this.name = literal("Reset Helmet Session on Game Restart")
        this.since = "0.8.1"
        depends(notOff(::archfiendTracker))
        this.description = literal("Resets the session of the Archfiend Helmet Tracker when you restart Minecraft. The Diana trackers have their own setting for that.")
    }

    var statsTracker by boolean(false) {
        this.name = literal("Diana Stats Tracker")
        this.description = literal("Shows stats like Mobs since Inquisitor, Inquisitors since Chimera, /sbohud to move the overlay.")
    }

    var magicFindTracker by boolean(false) {
        this.name = literal("Magic Find Tracker")
        this.description = literal("Shows your highest magic find for sticks and chimeras (only after you dropped it once), /sbohud to move the overlay.")
    }

    init {
        sub {
            this.title = "Lines"
        }
    }

    var hideUnobtainedItems by ObservableEntry(
        boolean(true) {
            this.name = literal("Hide Unobtained Items")
            this.preview = { TrackerLookPreview(TrackerLook.LOOT) }
            dependsAny(notOff(::mobTracker), notOff(::lootTracker))
            this.description = literal("Hides any loot or mob lines that have not been tracked yet (value is 0) to reduce clutter in the overlays.")
        }
    ) { old, new ->
        if (old != new) {
            if (lootTracker != TrackerMode.OFF) {
                DianaLoot.updateLines()
            }
            if (mobTracker != TrackerMode.OFF) {
                DianaMobs.updateLines()
            }
        }
    }

    var combineLootLines by ObservableEntry(
        boolean(false) {
            this.name = literal("Combine LS Loot")
            this.preview = { TrackerLookPreview(TrackerLook.LOOT) }
            depends(notOff(::lootTracker))
            this.description = literal("Combines the base item and the Loot Share (LS) variant into a single line. The individual LS count is shown on hover.")
        }
    ) { old, new ->
        if (old != new && lootTracker != TrackerMode.OFF) {
            DianaLoot.updateLines()
        }
    }

    var hideLsStats by ObservableEntry(boolean(false) {
            this.name = literal("Hide LS Stats")
            this.preview = { TrackerLookPreview(TrackerLook.MOBS) }
            dependsAny(notOff(::mobTracker), on(::statsTracker))
            this.description = literal("Hides the Loot Share (LS) portion of the Diana stats lines.")
        }
    ) { old, new ->
        if (old != new) {
            DianaStats.updateLines()
        }
    }

    var lootSort by ObservableEntry(
        option(LootSort.DEFAULT) {
            this.name = literal("Loot Sort")
            this.since = "0.7.2-beta.2"
            depends(notOff(::lootTracker))
            this.description = literal(
                "Order of the loot tracker lines: the default order, by price or by amount (highest or lowest first), or your own order.\n" +
                    "It can also be changed by clicking the sort badge of the tracker in the inventory. With Custom, the arrows next to each line move it up or down there (new look only)."
            )
        }
    ) { old, new ->
        if (old != new && lootTracker != TrackerMode.OFF) {
            DianaLoot.updateLines()
        }
    }

    var mobSort by ObservableEntry(
        option(LineSort.DEFAULT) {
            this.name = literal("Mob Sort")
            this.since = "0.7.2-beta.2"
            depends(notOff(::mobTracker))
            this.description = literal(
                "Order of the mob tracker lines: the default order, by kills (most or fewest first), or your own order.\n" +
                    "It can also be changed by clicking the sort badge of the tracker in the inventory. With Custom, the arrows next to each line move it up or down there (new look only)."
            )
        }
    ) { old, new ->
        if (old != new && mobTracker != TrackerMode.OFF) {
            DianaMobs.updateLines()
        }
    }

    var statsSort by ObservableEntry(
        option(LineSort.DEFAULT) {
            this.name = literal("Stats Sort")
            this.since = "0.7.2-beta.2"
            depends(on(::statsTracker))
            this.description = literal(
                "Order of the Diana stats lines: the default order, by count (highest or lowest first), or your own order.\n" +
                    "It can also be changed by clicking the sort badge of the tracker in the inventory. With Custom, the arrows next to each line move it up or down there (new look only)."
            )
        }
    ) { old, new ->
        if (old != new) {
            DianaStats.updateLines()
        }
    }

    init {
        sub {
            this.title = "Look"
            this.sharedByDefault = false
        }

        panel(
            "Tracker Look",
            "How the trackers look: font, background, text outline, the compact look and the legacy look.",
            preview = { TrackerLookPreview(TrackerLook.LOOT) },
        )
    }

    var legacyTrackers by ObservableEntry(options<TrackerLook> {
            this.under = "Tracker Look"
            this.name = literal("Legacy Look")
            this.since = "0.7.2-beta.2"
            this.description = literal("The trackers shown as Minecraft text lines like the other overlays instead of the new box. Slightly better performance: plain text is the cheapest overlay to draw every frame.")
        }
    ) { old, new ->
        if (old != new) onTrackerLookChanged()
    }

    var compactTrackers by ObservableEntry(options<CompactTracker> {
            this.under = "Tracker Look"
            this.name = literal("Compact Look")
            this.since = "0.7.2-beta.3"
            this.description = literal(
                "The trackers that take as little space as possible: a few lines with short names and several entries per line, only the rare mobs and the main loot, no prices or percentages. " +
                    "Works with the legacy and the new look. In the inventory the full tracker is shown, to hide lines and change the view or sort.\n" +
                    "Lootshare counts are added after a +, in the stats after a /."
            )
        }
    ) { old, new ->
        if (old != new) onTrackerLookChanged()
    }

    var trackerFont by ObservableEntry(option(TrackerFont.MINECRAFT) {
            this.under = "Tracker Look"
            this.name = literal("Font")
            this.since = "0.7.2-beta.2"
            depends(state(::legacyTrackers, "not all legacy") { it.size < TrackerLook.entries.size })
            this.description = literal("Font of the trackers with the new look. Minecraft has better performance (about 30% less work per frame than Inter), Inter looks smoother.")
        }
    ) { old, new ->
        if (old != new) onTrackerLookChanged()
    }

    private val trackerBackground by ObservableEntry(options(TrackerLook.entries) {
            this.under = "Tracker Look"
            this.name = literal("Background")
            this.since = "0.7.2-beta.2"
            depends(state(::legacyTrackers, "not all legacy") { it.size < TrackerLook.entries.size })
            this.description = literal("The trackers with the new look that get a dark box behind them. The others show only the text, with a shadow so it stays readable, and slightly better performance since the box isn't drawn.")
        }
    ) { old, new ->
        if (old != new) onTrackerLookChanged()
    }

    var trackerBackgroundOpacity by ObservableEntry(int(DEFAULT_BACKGROUND_OPACITY) {
            this.name = literal("Opacity")
            this.since = "0.7.2-beta.3"
            this.range = 10..100
            depends(state(::trackerBackground, "enabled for a modern tracker") { backgrounds ->
                backgrounds.any { !isLegacy(it) }
            })
            this.description = literal("How dark the box behind the trackers is, in percent ($DEFAULT_BACKGROUND_OPACITY is the normal look). Lower lets more of the game through, about 30% still keeps the text readable.")
        }
    ) { old, new ->
        if (old != new) onTrackerLookChanged()
    }

    var trackerOutline by ObservableEntry(options<TrackerLook> {
            this.under = "Tracker Look"
            this.name = literal("Text Outline")
            this.since = "0.7.2-beta.3"
            depends(state(::legacyTrackers, "not all legacy") { it.size < TrackerLook.entries.size })
            this.description = literal("The trackers with the new look whose text gets a black outline instead of the shadow, readable on any ground even without a box. Slightly more work per frame: the text is drawn five times.")
        }
    ) { old, new ->
        if (old != new) onTrackerLookChanged()
    }

    fun isLegacy(look: TrackerLook): Boolean = look in legacyTrackers

    fun hasBackground(look: TrackerLook): Boolean = look in trackerBackground

    fun hasOutline(look: TrackerLook): Boolean = look in trackerOutline

    const val MINECRAFT_FONT = "minecraft"

    /** [trackerFont] as its CSS font family. */
    val fontKey: String get() = if (trackerFont == TrackerFont.INTER) "inter" else MINECRAFT_FONT

    /** The color of the box with "Tracker Background Opacity". */
    val boxColor: Int get() = (trackerBackgroundOpacity * 255 / 100 shl 24) or 0x0E0E10

    /** The classes of [look]'s box for the look settings: font, background and outline. [font] overrides the font setting. */
    fun lookClasses(look: TrackerLook, font: String = fontKey): String = buildString {
        if (font != MINECRAFT_FONT) append(" inter")
        if (!hasBackground(look)) append(" no-bg")
        if (look in trackerOutline) append(" outline")
    }

    /** The inline style of [look]'s box for "Tracker Background Opacity", null for the stylesheet's own. */
    fun boxStyle(look: TrackerLook): String? =
        if (hasBackground(look) && trackerBackgroundOpacity != DEFAULT_BACKGROUND_OPACITY) "background-color: rgba(14, 14, 16, ${trackerBackgroundOpacity / 100f})"
        else null

    fun isCompact(tracker: CompactTracker): Boolean = tracker in compactTrackers

    // The trackers pick the changed look up on their next tick, the settings can also change while the config loads
    fun onTrackerLookChanged() {
        DianaLoot.onLookChanged()
        DianaMobs.onLookChanged()
        DianaStats.onLookChanged()
        CrownOfAvarice.onLookChanged()
        Chains.onLookChanged()
        LootshareParty.onLookChanged()
        ArchfiendTracker.onLookChanged()
    }

    init {
        sub {
            this.title = "Prices"
        }
    }

    var priceSource by option(PriceSource.MARKET) {
        this.name = literal("Prices")
        this.since = "0.7.2-beta.2"
        this.description = literal("Where the loot prices come from, hover an option for what it does.")
    }

    var bazaarSettingDiana by option(BazaarPrice.SELLOFFER) {
        this.name = literal("Bazaar Setting")
        this.description = literal("Bazaar setting to set the price for loot.")
    }

    var excludeCoaFromProfit by boolean(false) {
        this.name = literal("Exclude CoA from Profit")
        this.since = "0.8.1-beta.4"
        this.description = literal("Excludes the Crown of Avarice profit from the loot tracker profit, profit/h and profit/burrow. The CoA Coins line still shows it.")
    }

    val npcOnlyPrices: Boolean get() = priceSource == PriceSource.NPC_ONLY

    init {
        sub {
            this.title = "Tracking"
        }
    }

    var assumeAllLS by boolean(false) {
        this.name = literal("Assume All LS")
        this.description = literal("Assumes you get loot share on all Kings, Inquisitors and Manticores. This works around the LOOT SHARE! message not being always sent by the server, but might inflate your numbers if you don't actually do enough damage to these mobs for lootshare. To reduce false positives a bit (not fully!), you need to be 32 blocks nearby the rare mob when it died.")
    }

    var fourEyedFish by boolean(false) {
        this.name = literal("Four-Eyed Fish")
        this.description = literal("Set if you have a Four-Eyed Fish on your griffin pet.")
    }

    var resetSessionOnGameRestart by boolean(false) {
        this.name = literal("Reset Session on Game Restart")
        this.description = literal("Resets the Diana session tracker when you restart Minecraft.")
    }
}
