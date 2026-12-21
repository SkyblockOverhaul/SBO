package net.sbo.mod.guis

import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.classNames
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.h1
import net.sbo.weaveui.core.dsl.h2
import net.sbo.weaveui.core.dsl.img
import net.sbo.weaveui.core.dsl.item
import net.sbo.weaveui.core.dsl.modal
import net.sbo.weaveui.core.dsl.playerHead
import net.sbo.weaveui.core.dsl.scroll
import net.sbo.weaveui.core.dsl.span
import net.sbo.weaveui.fabric.WeaveUI
import net.sbo.weaveui.fabric.WeaveUIScreen
import net.sbo.mod.SBO
import net.sbo.mod.SBO.mc
import net.sbo.mod.config.Category
import net.sbo.mod.config.ConfigGui
import net.sbo.mod.customizer.SboCustomizer
import net.sbo.mod.utils.data.cloud.CloudSync
import net.sbo.mod.general.HelpCommand
import net.sbo.mod.customizer.gui.CustomizerGui
import net.sbo.mod.diana.guide.GuideGui
import net.sbo.mod.guis.addons.AddonCatalog
import net.sbo.mod.guis.addons.AddonsGui
import net.sbo.mod.guis.events.EventsGui
import net.sbo.mod.guis.look.SboLook
import net.sbo.mod.guis.look.useFitScale
import net.sbo.mod.guis.look.useSboScale
import net.sbo.mod.guis.look.useSboTheme
import net.sbo.mod.partyfinder.api.PartyFinderApi
import net.sbo.mod.partyfinder.gui.PartyFinderGui
import net.sbo.mod.settings.Settings
import net.sbo.mod.settings.SettingsChanges
import net.sbo.mod.utils.overlay.TapestryBridge
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.guis.look.closeButton

@SboModule
object HubGui {
    private val STYLES = listOf("sbo:ui/hub/hub.css", SboLook.STYLE)

    fun open() {
        ScreenBack.open { WeaveUI.open(App, STYLES, title = "Skyblock Overhaul") }
    }

    /** [whatsNew] opens on What's New even when it was seen already. */
    fun openSettings(whatsNew: Boolean = false) {
        ConfigGui.open(Settings, "SBO Settings", onBack = ::open, whatsNew = SettingsChanges.whatsNew(force = whatsNew))
    }

    /** The settings categories as typed after /sboconfig: "rare_mobs". */
    val settingsPages: List<String> get() = Settings.children.map { it.name.lowercase().replace(' ', '_') }

    /** Opens the settings on the category [arg] names, or with [arg] in the search when it names none. */
    fun openSettings(arg: String) {
        if (arg.isBlank()) return openSettings()
        val key = pageKey(arg)
        val page = Settings.children.firstOrNull { pageKey(it.name) == key }
        ConfigGui.open(Settings, "SBO Settings", onBack = ::open, whatsNew = SettingsChanges.whatsNew(), page = page, query = if (page == null) arg else "")
    }

    /** [name] in lower case without spaces or "_", so "Rare Mobs", "rare_mobs" and "raremobs" name the same category. */
    private fun pageKey(name: String) = name.lowercase().filter { it.isLetterOrDigit() }

    /** Opens the settings on [page], back goes to [onBack]. */
    fun openSettings(page: Category, onBack: () -> Unit) {
        ConfigGui.open(Settings, "SBO Settings", onBack = onBack, whatsNew = SettingsChanges.whatsNew(), page = page)
    }

    /**
     * Opens the settings on the setting with the id [id] and marks it. Back and Escape run [onBack].
     * False when no setting has that id.
     */
    fun openSetting(id: String, onBack: () -> Unit): Boolean {
        val entry = ConfigGui.find(Settings, id) ?: return false
        ConfigGui.open(Settings, "SBO Settings", onBack = onBack, whatsNew = SettingsChanges.whatsNew(), focus = entry, escapeBack = true)
        return true
    }

    fun settingsScreen(): WeaveUIScreen = ConfigGui.screen(Settings, "SBO Settings", onBack = ::open, whatsNew = SettingsChanges.whatsNew())

    private class Tile(
        val title: String,
        val description: String,
        val command: String?,
        /** Null shows the face of the player instead of an item. */
        val icon: Item?,
        val supporter: Supporter? = null,
        val open: () -> Unit,
    )

    private class Supporter(val who: String, val unlocked: () -> Boolean?)

    /** The words after /sbo that open the settings instead of the hub. */
    private val SETTINGS_WORDS = listOf("settings", "config")

    /**
     * Registers /sbo and /sbosettings.
     * /sbo opens the hub. /sbo settings opens the settings and can name a category or a search after it.
     */
    fun init() {
        Register.command("sbo", argName = "settings", completions = { previous ->
            when {
                previous.isEmpty() -> SETTINGS_WORDS
                previous.size == 1 && previous[0].lowercase() in SETTINGS_WORDS -> settingsPages
                else -> emptyList()
            }
        }) { args ->
            val settings = args.firstOrNull()?.lowercase() in SETTINGS_WORDS
            val rest = args.drop(1).joinToString(" ")
            mc.schedule { if (settings) openSettings(rest) else open() }
        }
        Register.command("sbosettings", "sboconfig", argName = "category|search", completions = { if (it.isEmpty()) settingsPages else emptyList() }) { args ->
            mc.schedule { openSettings(args.joinToString(" ")) }
        }
    }

    private class Link(val title: String, val description: String, val url: String)

    private val TILES = listOf(
        Tile("Settings", "Every option, with a search over all of them", "/sbosettings", Items.COMPARATOR) { openSettings() },
        Tile("Party Finder", "Join a party or create your own", "/sbopf", null) { PartyFinderGui.open() },
        Tile("Events", "Your Diana events, trackers and comparisons", "/sboevents", Items.CLOCK) { EventsGui.open() },
        Tile("Diana Guide", "Your gear next to the Diana guide, with tips", "/sboguide", Items.GOLDEN_SHOVEL) { GuideGui.open() },
        Tile("Achievements", "Everything you unlocked and what is left", "/sboachievements", Items.NETHER_STAR) { AchievementsGui.open() },
        Tile("Sounds", "Your own sounds for spawns and drops", "/sbosounds", Items.JUKEBOX) { SoundsGui.open() },
        Tile("HUD Editor", "Place and resize HUD elements", "/sbohud", Items.ITEM_FRAME) { ScreenBack.open { TapestryBridge.createEditor().also { mc.gui.setScreen(it) } } },
        Tile(
            "Cloud Sync", "Keep your settings and trackers on every PC", "/sbocloud", Items.ENDER_CHEST,
            supporter = Supporter("Patreon and Ko-fi supporters and server boosters") {
                if (CloudSync.premium() == true || SboCustomizer.hasAccess() == true) true else CloudSync.premium()
            },
        ) { CloudSyncGui.open() },
        Tile(
            "SBO Customizer", "Your customizer, name look and player size", "/sbocustomizer", Items.NAME_TAG,
            supporter = Supporter("Patreon and Ko-fi supporters, maintainers and moderators") { SboCustomizer.hasAccess() },
        ) { CustomizerGui.open() },
    )

    /** The two large tiles at the top. Every other tile is a small one below them. */
    private val MAIN_TILES = setOf("Settings", "Party Finder")

    /** Commands has no screen of its own. Its tile goes after this many small tiles, before the supporter ones. */
    private const val TOOLS_BEFORE_COMMANDS = 5

    private val COMMANDS = Tile("Commands", "Every SBO command and what it does", "/sbohelp", Items.COMMAND_BLOCK) {}

    private val SUPPORT = listOf(
        Link("Patreon", "Support our development and keep the server running", "https://www.patreon.com/Skyblock_Overhaul"),
        Link("Ko-fi", "Buy us a coffee", "https://ko-fi.com/skyblock_overhaul"),
    )

    private val COMMUNITY = listOf(
        Link("Discord", "Support, updates and parties", "https://discord.gg/QvM6b9jsJD"),
        Link("GitHub", "Releases and source code", "https://github.com/SkyblockOverhaul/SBO/releases"),
        Link("Website", "Read about us and our Projects", "https://skyblockoverhaul.com/"),
    )

    private val CREDITS = listOf(
        Link("WeaveUI", "UI library for these screens (SkyblockOverhaul)", "https://skyblockoverhaul.github.io/maven/weaveui/"),
        Link("hm-api", "Hypixel Mod API wrapper (AzureAaron)", "https://github.com/AzureAaron/hm-api"),
        Link("RenderChest", "Glow API (AzureAaron)", "https://github.com/AzureAaron/RenderChest"),
        Link("SkyHanni", "The original Arrow Guess (SidOfThe7Cs)", "https://github.com/SkyHanniStudios/SkyHanni"),
        Link("Fabric API", "Modding API (FabricMC)", "https://github.com/FabricMC/fabric-api"),
        Link("Stat Icons", "From the Hypixel SkyBlock Resource Pack by Hypixel Inc., via the Hypixel SkyBlock Wiki", "https://github.com/skyblock-wiki/wiki-assets"),
        Link("NEU Repo", "Pet heads, pet lore and level tables (NotEnoughUpdates, MIT)", "https://github.com/NotEnoughUpdates/NotEnoughUpdates-REPO"),
    )

    private var openCommandsOnNextOpen = false

    /**
     * The open parties from the last time the hub loaded them. The hub starts with it, so the Party Finder tile has its
     * final text in the first frame. Its description takes two lines and the count one, so the window would shrink.
     */
    private var lastOpenParties: Int? = null

    private val App = component("Hub") {
        val settingsCount = useMemo { countEntries(Settings) }
        var showCommands by useState(openCommandsOnNextOpen)
        var showCredits by useState(false)
        var openParties by useState(lastOpenParties)
        useEffect {
            val failed = {
                lastOpenParties = null
                openParties = null
            }
            PartyFinderApi.counts(onError = { failed() }) {
                lastOpenParties = totalParties(it)
                openParties = lastOpenParties
            }
        }
        val notes = useMemo { SettingsChanges.releaseNotes() }
        val news = useMemo { SettingsChanges.newSettings() }
        var unseenAddons by useState(AddonCatalog.hasUnseen())
        openCommandsOnNextOpen = false
        useSboScale()
        useSboTheme("hub")
        val fit = useFitScale("hub")

        div(className = "hub-window", ref = fit.ref, style = fit.style) {
            div(className = "hub-hero") {
                div(className = "hub-brand") {
                    div(className = "hub-emblem-badge") {
                        img("sbo:ui/hub/emblem.png", className = "hub-emblem", alt = "SBO")
                    }
                    div(className = "hub-hero-text") {
                        h1(className = "hub-title") { +"Skyblock Overhaul" }
                        div(className = "hub-tagline") { +"Version ${SBO.version}" }
                    }
                }
                button(
                    className = classNames("hub-addons-btn", "hub-addons-pulse" to unseenAddons),
                    title = "Browse and install official SBO addons like Tapestry (/sboaddons)",
                    onClick = {
                        unseenAddons = false
                        AddonCatalog.markAllSeen()
                        mc.schedule { AddonsGui.open() }
                    },
                ) {
                    img("sbo:ui/addons/addons.svg", className = "hub-addons-icon", alt = "Addons")
                    span(className = "hub-addons-label") { +"Addons" }
                    if (unseenAddons) span(className = "hub-addons-new") { +"NEW" }
                }
                closeButton { WeaveUI.close() }
            }

            div(className = "hub-body") {
                val (main, tools) = TILES.partition { it.title in MAIN_TILES }
                div(className = "hub-main") {
                    main.forEach { tile ->
                        val description = when (tile.title) {
                            "Settings" -> "Search all $settingsCount settings"
                            "Party Finder" -> openParties?.let { if (it == 1) "1 party open now" else "$it parties open now" } ?: tile.description
                            else -> tile.description
                        }
                        val className = if (tile.title == "Settings") "hub-tile hub-featured" else "hub-tile hub-big"
                        // Screens are switched after the click is handled, not in the middle of it
                        button(className = className, key = tile.title, onClick = { mc.schedule { tile.open() } }) {
                            tileIcon(tile)
                            div(className = "hub-tile-text") {
                                div(className = "hub-tile-title") { +tile.title }
                                val parties = tile.title == "Party Finder" && openParties != null
                                div(className = if (parties) "hub-tile-description hub-parties" else "hub-tile-description") { +description }
                                if (tile.command != null) div(className = "hub-tile-command") { +tile.command }
                            }
                            span(className = "hub-featured-arrow") { +"→" }
                        }
                    }
                }

                div(className = "hub-lower") {
                    div(className = "hub-tools") {
                        tools.take(TOOLS_BEFORE_COMMANDS).forEach { toolTile(it) { mc.schedule { it.open() } } }
                        toolTile(COMMANDS) { showCommands = true }
                        tools.drop(TOOLS_BEFORE_COMMANDS).forEach { toolTile(it) { mc.schedule { it.open() } } }
                    }
                    whatsNew(notes, news)
                }
            }

            div(className = "hub-footer") {
                span(className = "hub-footer-text") { +"SBO is free. Support it on" }
                SUPPORT.forEach { linkButton(it, "hub-footer-link") }
                span(className = "hub-footer-dot") { +"·" }
                COMMUNITY.forEach { linkButton(it, "hub-footer-link") }
                div(className = "hub-footer-spacer")
                button(className = "hub-footer-link", title = "Credits and thanks", onClick = { showCredits = true }) { +"Credits" }
            }

            modal(open = showCredits, onClose = { showCredits = false }, className = "hub-commands hub-credits") {
                div(className = "hub-commands-header") {
                    h2(className = "hub-card-title") { +"Credits" }
                    closeButton { showCredits = false }
                }
                scroll(className = "hub-commands-list weaveui-autohide") {
                    CREDITS.forEach { credit ->
                        button(className = "hub-credit", key = credit.title, title = "Open ${credit.url}", onClick = { SBO.openInBrowser(credit.url) }) {
                            div(className = "hub-command-name") { +credit.title }
                            div(className = "hub-command-description") { +credit.description }
                        }
                    }
                    div(className = "hub-thanks") {
                        +"Special thanks to all our supporters and contributors, the people who helped testing and gave feedback, "
                        +"and all open source Skyblock mods and libraries we used."
                    }
                    div(className = "hub-made-by") { +"Made by D4rkSwift, RolexDE and contributors" }
                }
            }

            modal(open = showCommands, onClose = { showCommands = false }, className = "hub-commands") {
                div(className = "hub-commands-header") {
                    h2(className = "hub-card-title") { +"Commands" }
                    closeButton { showCommands = false }
                }
                scroll(className = "hub-commands-list weaveui-autohide") {
                    HelpCommand.commands.forEach { command ->
                        div(className = "hub-command", key = command["cmd"]) {
                            div(className = "hub-command-name") { +"/${command["cmd"]}" }
                            div(className = "hub-command-description") { +command["desc"].orEmpty() }
                        }
                    }
                }
            }
        }
    }

    /** The parties of every party type. Keys with a "/" are subtypes and already counted in their type. */
    private fun totalParties(counts: Map<String, Int>): Int = counts.filterKeys { '/' !in it }.values.sum()

    /**
     * The card next to the tools with the [notes] and the new settings of this update, as name and description. The
     * list fills the card and scrolls. A note shows its description under the name, a setting has it as tooltip. Its
     * button opens What's New in the settings.
     * Without new settings it links the release notes instead.
     */
    private fun NodeBuilder.whatsNew(notes: List<Pair<String, String>>, news: List<Pair<String, String>>) {
        div(className = "hub-news") {
            div(className = "hub-news-title") { +"What's new" }
            div(className = "hub-news-version") { +SBO.version }
            scroll(className = "hub-news-list weaveui-autohide") {
                if (notes.isEmpty() && news.isEmpty()) div(className = "hub-news-empty") { +"No new settings since your last update." }
                notes.forEachIndexed { index, (name, description) ->
                    div(className = "hub-news-item hub-news-note", key = "note-$index-$name") {
                        div(className = "hub-news-note-name") { +name }
                        div(className = "hub-news-note-text") { +description }
                    }
                }
                news.forEach { (name, description) ->
                    div(className = "hub-news-item", key = name, title = description.ifEmpty { null }) { +name }
                }
            }
            if (news.isEmpty()) {
                button(className = "hub-news-button", onClick = { SBO.openInBrowser(RELEASES) }) { +"Release notes" }
            } else {
                button(className = "hub-news-button", onClick = { mc.schedule { openSettings(whatsNew = true) } }) { +"See all in Settings" }
            }
        }
    }

    private const val RELEASES = "https://github.com/SkyblockOverhaul/SBO/releases"

    private fun countEntries(category: Category): Int = category.entries.size + category.children.sumOf(::countEntries)

    /**
     * The item icon of [tile] or the face of the player. Item icons need a world. Mod Menu can open the hub from the title screen.
     * The class hub-item-<title> lets hub.css nudge sprites that are not centred in their texture.
     */
    private fun NodeBuilder.tileIcon(tile: Tile) {
        div(className = "hub-tile-icon") {
            val className = "hub-item hub-item-${tile.title.lowercase().replace(' ', '-')}"
            when {
                tile.icon == null -> playerHead(mc.user.profileId, className = "$className hub-head")
                mc.level != null -> item(ItemStack(tile.icon), className = className, decorations = false)
            }
        }
    }

    /**
     * A small card with the icon, the name and the command. The description is its tooltip.
     * A supporter feature shows Supporter in place of the command and says who gets it in the tooltip.
     */
    private fun NodeBuilder.toolTile(tile: Tile, onClick: () -> Unit) {
        val unlocked = tile.supporter?.unlocked() == true
        val tooltip = when {
            tile.supporter == null -> "${tile.description}. ${tile.command.orEmpty()}"
            unlocked -> "${tile.description}. You have it, thank you for supporting SBO!"
            else -> "${tile.description}. Supporter feature: only for ${tile.supporter.who}."
        }
        button(className = "hub-tile hub-tool", key = tile.title, title = tooltip, onClick = { onClick() }) {
            tileIcon(tile)
            div(className = "hub-tile-text") {
                div(className = "hub-tile-title") { +tile.title }
                when {
                    tile.supporter == null -> div(className = "hub-tile-command") { +tile.command.orEmpty() }
                    unlocked -> div(className = "hub-premium hub-premium-on") { +"Supporter" }
                    else -> div(className = "hub-premium") { +"Supporter" }
                }
            }
        }
    }

    private fun NodeBuilder.linkButton(link: Link, className: String) {
        button(className = className, key = link.title, title = link.description, onClick = { SBO.openInBrowser(link.url) }) {
            +link.title
        }
    }

    fun openCommands() {
        openCommandsOnNextOpen = true
        open()
    }
}
