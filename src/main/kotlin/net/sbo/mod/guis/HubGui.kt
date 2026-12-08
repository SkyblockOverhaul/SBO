package net.sbo.mod.guis

import com.mojang.blaze3d.platform.InputConstants
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.minecraft.client.gui.screens.Screen
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.sbo.guilib.core.dom.component
import net.sbo.guilib.core.dsl.NodeBuilder
import net.sbo.guilib.core.dsl.button
import net.sbo.guilib.core.dsl.div
import net.sbo.guilib.core.dsl.h1
import net.sbo.guilib.core.dsl.h2
import net.sbo.guilib.core.dsl.img
import net.sbo.guilib.core.dsl.item
import net.sbo.guilib.core.dsl.modal
import net.sbo.guilib.core.dsl.scroll
import net.sbo.guilib.core.dsl.section
import net.sbo.guilib.core.dsl.span
import net.sbo.guilib.fabric.GuiLib
import net.sbo.guilib.fabric.GuiLibScreen
import net.sbo.mod.SBOKotlin
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.config.Category
import net.sbo.mod.config.ConfigGui
import net.sbo.mod.customizer.SboCustomizer
import net.sbo.mod.utils.data.cloud.CloudSync
import net.sbo.mod.general.HelpCommand
import net.sbo.mod.customizer.gui.CustomizerGui
import net.sbo.mod.diana.guide.GuideGui
import net.sbo.mod.guis.events.EventsGui
import net.sbo.mod.guis.look.SboLook
import net.sbo.mod.guis.look.useFitScale
import net.sbo.mod.guis.look.useSboScale
import net.sbo.mod.guis.look.useSboTheme
import net.sbo.mod.partyfinder.gui.PartyFinderGui
import net.sbo.mod.settings.Settings
import net.sbo.mod.settings.SettingsChanges
import net.sbo.mod.utils.overlay.OverlayEditScreen
import java.util.Collections
import java.util.WeakHashMap
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboModule

@SboModule
object HubGui {
    private val STYLES = listOf("sbo:ui/hub/hub.css", SboLook.STYLE)

    fun open() {
        GuiLib.open(App, STYLES, title = "Skyblock Overhaul")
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

    fun settingsScreen(): GuiLibScreen = ConfigGui.screen(Settings, "SBO Settings", onBack = ::open, whatsNew = SettingsChanges.whatsNew())

    private class Tile(
        val title: String,
        val description: String,
        val command: String?,
        val icon: Item,
        val escBackToHub: Boolean = true,
        val supporter: Supporter? = null,
        val open: () -> Unit,
    )

    private class Supporter(val who: String, val unlocked: () -> Boolean?)

    private val escBackToHub: MutableSet<Screen> = Collections.newSetFromMap(WeakHashMap())

    /** The words after /sbo that open the settings instead of the hub. */
    private val SETTINGS_WORDS = listOf("settings", "config")

    /**
     * Registers /sbo and /sbosettings.
     * /sbo opens the hub. /sbo settings opens the settings and can name a category or a search after it.
     */
    fun init() {
        // Fabric drops a screen's listeners when it initializes again (e.g. on resize)
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen in escBackToHub) listenForEsc(screen)
        }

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

    private fun openFromHub(tile: Tile) {
        val hub = GuiLib.currentScreen()
        tile.open()
        if (!tile.escBackToHub) return
        // Some tiles open their screen one task later
        mc.schedule {
            val screen = GuiLib.currentScreen()
            if (screen != null && screen !== hub && escBackToHub.add(screen)) listenForEsc(screen)
        }
    }

    // Esc that only closes a modal or leaves an input keeps the screen open, so only a closed screen goes back
    private fun listenForEsc(screen: Screen) {
        ScreenKeyboardEvents.allowKeyPress(screen).register { _, key ->
            if (key.key == InputConstants.KEY_ESCAPE) mc.schedule { if (GuiLib.currentScreen() == null) open() }
            true
        }
    }

    private class Link(val title: String, val description: String, val url: String)

    private val TILES = listOf(
        Tile("Settings", "Every option, with a search over all of them", "/sbosettings", Items.COMPARATOR) { openSettings() },
        Tile("Party Finder", "Join a party or create your own", "/sbopf", Items.PLAYER_HEAD) { PartyFinderGui.open() },
        Tile("Events", "Your Diana events, trackers and comparisons", "/sboevents", Items.CLOCK) { EventsGui.open() },
        Tile("Diana Guide", "Your gear next to the Diana guide, with tips", "/sboguide", Items.GOLDEN_SHOVEL) { GuideGui.open() },
        Tile("Achievements", "Everything you unlocked and what is left", "/sboachievements", Items.NETHER_STAR) { AchievementsGui.open() },
        Tile("Sounds", "Your own sounds for spawns and drops", "/sbosounds", Items.JUKEBOX) { SoundsGui.open() },
        Tile("Move Overlays", "Place and resize the on-screen overlays", "/sboguis", Items.ITEM_FRAME) { mc.gui.setScreen(OverlayEditScreen()) },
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
        Link("SkyHanni", "Spade Guess (bloxigus) and Arrow Guess (SidOfThe7Cs)", "https://github.com/hannibal002/SkyHanni"),
        Link("GuiLib", "UI library for these screens (SkyblockOverhaul)", "https://skyblockoverhaul.github.io/maven/guilib/"),
        Link("hm-api", "Hypixel Mod API wrapper (AzureAaron)", "https://github.com/AzureAaron/hm-api"),
        Link("RenderChest", "Glow API (AzureAaron)", "https://github.com/AzureAaron/RenderChest"),
        Link("Fabric API", "Modding API (FabricMC)", "https://github.com/FabricMC/fabric-api"),
        Link("Stat Icons", "From the Hypixel SkyBlock Resource Pack by Hypixel Inc., via the Hypixel SkyBlock Wiki", "https://github.com/skyblock-wiki/wiki-assets"),
        Link("NEU Repo", "Pet heads, pet lore and level tables (NotEnoughUpdates, MIT)", "https://github.com/NotEnoughUpdates/NotEnoughUpdates-REPO"),
    )

    private var openCommandsOnNextOpen = false

    private val App = component("Hub") {
        val settingsCount = useMemo { countEntries(Settings) }
        var showCommands by useState(openCommandsOnNextOpen)
        openCommandsOnNextOpen = false
        useSboScale()
        useSboTheme("hub")
        val fit = useFitScale()

        div(className = "hub-window", ref = fit.ref, style = fit.style) {
            div(className = "hub-hero") {
                div(className = "hub-hero-sweep")
                button(className = "hub-close", title = "Close", onClick = { GuiLib.close() }) { +"x" }
                div(className = "hub-hero-content") {
                    div(className = "hub-emblem") {
                        img("sbo:ui/hub/emblem.png", className = "hub-emblem-image", alt = "SBO")
                    }
                    div(className = "hub-hero-text") {
                        div(className = "hub-eyebrow") { +"Hypixel Skyblock · Diana · Party Finder" }
                        h1(className = "hub-title") { +"Skyblock Overhaul" }
                        div(className = "hub-tagline") { +"Find a party with the SBO Party Finder or use our Amazing Diana Features." }
                        div(className = "hub-chips") {
                            span(className = "hub-chip hub-chip-version") { +"SBO ${SBOKotlin.version}" }
                            span(className = "hub-chip") { +"Minecraft ${SBOKotlin.mcVersion}" }
                            span(className = "hub-chip") { +"$settingsCount settings" }
                        }
                    }
                }
            }

            div(className = "hub-body") {
                div(className = "hub-tiles") {
                    fun NodeBuilder.tileButton(tile: Tile, className: String, description: String, onClick: () -> Unit) {
                        button(className = className, key = tile.title, onClick = { onClick() }) {
                            div(className = "hub-tile-icon") {
                                // Item icons need a world, Mod Menu can open the screens from the title screen
                                if (mc.level != null) item(ItemStack(tile.icon), decorations = false)
                            }
                            div(className = "hub-tile-text") {
                                div(className = "hub-tile-title") { +tile.title }
                                div(className = "hub-tile-description") { +description }
                                if (tile.command != null) div(className = "hub-tile-command") { +tile.command }
                            }
                            if (className.contains("hub-featured")) span(className = "hub-featured-arrow") { +"→" }
                            tile.supporter?.let { supporterChip(it) }
                        }
                    }

                    val (supporterTiles, tiles) = TILES.partition { it.supporter != null }
                    val halves = (tiles.size - 1) % 3 == 2
                    tiles.forEachIndexed { i, tile ->
                        val className = when {
                            i == 0 -> "hub-tile hub-featured"
                            tile.title == "Party Finder" -> "hub-tile hub-highlight"
                            halves && i == tiles.lastIndex -> "hub-tile hub-half"
                            else -> "hub-tile"
                        }
                        val description = if (i == 0) "Search all $settingsCount settings at once" else tile.description
                        // Screens are switched after the click is handled, not in the middle of it
                        tileButton(tile, className, description) { mc.schedule { openFromHub(tile) } }
                    }
                    tileButton(COMMANDS, if (halves) "hub-tile hub-half" else "hub-tile", COMMANDS.description) { showCommands = true }
                    supporterTiles.forEach { tile ->
                        tileButton(tile, "hub-tile hub-half hub-supporter", tile.description) { mc.schedule { openFromHub(tile) } }
                    }
                }

                div(className = "hub-columns") {
                    section(className = "hub-card hub-support") {
                        h2(className = "hub-card-title") { +"Support SBO" }
                        div(className = "hub-card-text") { +"SBO is free. Donations keep the Party Finder and the server running." }
                        div(className = "hub-buttons") {
                            SUPPORT.forEach { linkButton(it, "hub-donate") }
                        }
                    }
                    section(className = "hub-card") {
                        h2(className = "hub-card-title") { +"Community" }
                        div(className = "hub-card-text") { +"Questions, ideas and updates." }
                        div(className = "hub-buttons") {
                            COMMUNITY.forEach { linkButton(it, "hub-link") }
                        }
                    }
                }

                section(className = "hub-card hub-credits") {
                    h2(className = "hub-card-title") { +"Credits" }
                    div(className = "hub-credit-list") {
                        CREDITS.forEach { credit ->
                            button(
                                className = "hub-credit",
                                key = credit.title,
                                title = credit.description,
                                onClick = { SBOKotlin.openInBrowser(credit.url) },
                            ) { +credit.title }
                        }
                    }
                    div(className = "hub-thanks") {
                        +"Special thanks to all our supporters and contributors, the people who helped testing and gave feedback, "
                        +"and all open source Skyblock mods and libraries we used."
                    }
                }

                div(className = "hub-footer") { +"Made by D4rkSwift, RolexDE and contributors" }
            }

            modal(open = showCommands, onClose = { showCommands = false }, className = "hub-commands") {
                div(className = "hub-commands-header") {
                    h2(className = "hub-card-title") { +"Commands" }
                    button(className = "hub-close-small", title = "Close", onClick = { showCommands = false }) { +"x" }
                }
                scroll(className = "hub-commands-list guilib-autohide") {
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

    private fun countEntries(category: Category): Int = category.entries.size + category.children.sumOf(::countEntries)

    private fun NodeBuilder.supporterChip(supporter: Supporter) {
        val unlocked = supporter.unlocked() == true
        span(
            className = if (unlocked) "hub-premium hub-premium-on" else "hub-premium",
            title = if (unlocked) "You have it, thank you for supporting SBO!" else "Supporter feature: only for ${supporter.who}.",
        ) {
            img(if (unlocked) "sbo:ui/achievements/check.svg" else "sbo:ui/partyfinder/lock.svg", className = "hub-premium-icon")
            +"Supporter"
        }
    }

    private fun NodeBuilder.linkButton(link: Link, className: String) {
        button(className = className, key = link.title, title = link.description, onClick = { SBOKotlin.openInBrowser(link.url) }) {
            +link.title
        }
    }

    fun openCommands() {
        openCommandsOnNextOpen = true
        open()
    }
}
