package net.sbo.mod.diana.guide

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.a
import net.sbo.weaveui.core.dsl.b
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.footer
import net.sbo.weaveui.core.dsl.header
import net.sbo.weaveui.core.dsl.img
import net.sbo.weaveui.core.dsl.playerHead
import net.sbo.weaveui.core.dsl.scroll
import net.sbo.weaveui.core.dsl.span
import net.sbo.weaveui.core.dsl.tabs
import net.sbo.weaveui.fabric.WeaveUI
import net.sbo.mod.SBO
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.guide.attributes.AttributeMenuReader
import net.sbo.mod.diana.guide.attributes.AttributeShopping
import net.sbo.mod.diana.guide.attributes.ShardStock
import net.sbo.mod.diana.guide.attributes.attributesTab
import net.sbo.mod.diana.guide.menus.EquipmentReader
import net.sbo.mod.diana.guide.menus.PetReader
import net.sbo.mod.diana.guide.tabs.loadoutTab
import net.sbo.mod.diana.guide.tabs.magicFindTab
import net.sbo.mod.diana.guide.tabs.petRulesTab
import net.sbo.mod.diana.guide.tabs.techniqueTab
import net.sbo.mod.diana.guide.tabs.trackingTab
import net.sbo.mod.guis.HubGui
import net.sbo.mod.guis.look.SboLook
import net.sbo.mod.guis.look.useSboScale
import net.sbo.mod.guis.look.useSboTheme
import net.sbo.mod.partyfinder.ProblemText
import net.sbo.mod.partyfinder.gui.StatView
import net.sbo.mod.partyfinder.gui.uuidOf
import net.sbo.mod.profileviewer.DisplayItemStacks
import net.sbo.mod.profileviewer.PlayerItems
import net.sbo.mod.profileviewer.ProfileViewerApi
import net.sbo.mod.profileviewer.ViewedProfile
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.time.TimeUtil
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.guis.look.closeButton
import net.sbo.mod.guis.ScreenBack

/**
 * The Diana guide window (`/sboguide`). It shows the gear of the player next to the inhouse Diana Guide.
 * Pet rules, tracking and the written technique chapter have their own tabs.
 * The advice comes from [GuideData] and the items of the player from [GearScan].
 */
@SboModule
object GuideGui {
    private val STYLES = listOf("sbo:ui/dianaguide/dianaguide.css", SboLook.STYLE)

    private val TABS = listOf(
        "loadout" to "Loadout",
        "mf" to "Magic Find",
        "tracking" to "Tracking",
        "attributes" to "Attributes",
        "pets" to "Pet Rules",
        "technique" to "Technique",
    )

    /**
     * The loading screen only shows when no profile is cached yet. Then it stays at least this long so the window does
     * not flash while the data comes in.
     */
    private const val MIN_LOADING_MS = 1500L
    private const val LOADING_TICK_MS = 250L

    /** The tab the next open starts on. */
    private var startTab = "loadout"

    /** The scroll position the next open starts at. Set when a setting link left the guide. */
    private var startScroll: Float? = null

    /** The open Technique sections by title. Null until the player opens or closes one. */
    internal var openSections: Set<String>? = null
        private set

    /** Remembers that the Technique section [title] is [open] so the next open shows the same sections. */
    internal fun toggleSection(guide: DianaGuide, title: String, open: Boolean) {
        val now = openSections ?: setOfNotNull(guide.technique.firstOrNull()?.title)
        openSections = if (open) now + title else now - title
    }

    /**
     * Opens the SBO setting [id]. Back and Escape there open the guide again on [tab] at [scrollTop]. Off SkyBlock
     * they close the settings instead because the guide does not open there.
     */
    private fun openSetting(id: String, tab: String, scrollTop: Float) {
        val opened = HubGui.openSetting(id) {
            if (!GearScan.onSkyblock()) return@openSetting WeaveUI.close()
            startScroll = scrollTop
            open(tab)
        }
        if (!opened) Chat.chat("§6[SBO] §cThat setting is not in this SBO version.")
    }

    /**
     * Opens the window on [tab]. Must run on the client thread. Outside SkyBlock the live gear means nothing, so it does
     * not open and says so in chat.
     */
    fun open(tab: String = "loadout") {
        if (!GearScan.onSkyblock()) {
            Chat.chat("§6[SBO] §cThe Diana Guide only opens on SkyBlock.")
            return
        }
        startTab = tab
        GuideData.fetch()
        ScreenBack.open { WeaveUI.open(App, STYLES, title = "SBO Diana Guide") }
    }

    fun init() {
        Register.command("sboguide") { mc.schedule { open() } }
        AttributeMenuReader.register()
        ShardStock.register()
        AttributeShopping.register()
        EquipmentReader.register()
        PetReader.register()
        GuideData.fetch()
    }

    private val App = component("DianaGuide") {
        val guide = GuideData.guide
        var chapter by useState(startTab)
        var profile by useState<PlayerItems?>(null)
        var attributeLevels by useState<Map<String, Int>?>(null)
        var loading by useState(true)
        var error by useState<String?>(null)
        var viewed by useState<ViewedProfile?>(null)
        var reload by useState(0)
        var fromHypixel by useState(false)
        var stacksBuilt by useState(0)
        val now = useState(TimeUtil.currentTimeMillis())
        val openedAt = useState(TimeUtil.currentTimeMillis()).value
        val startedEmpty = useState(ProfileViewerApi.cached(Player.getName() ?: Player.accountName()) == null).value
        val waiting = useState(startedEmpty)
        val main = useElementRef()
        useSboScale()
        useSboTheme("dianaguide")
        useInterval(1000) { now.set(TimeUtil.currentTimeMillis()) }
        useInterval(LOADING_TICK_MS) { if (waiting.value) now.set(TimeUtil.currentTimeMillis()) }
        useEffect {
            val top = startScroll ?: return@useEffect
            startScroll = null
            setTimeout(60) { main.current?.scrollTop = top }
        }

        fun show(loaded: ViewedProfile) {
            viewed = loaded
            profile = loaded.items
            attributeLevels = readAttributeLevels(loaded)
            AttributeShopping.profileLevels = attributeLevels
            GuideApi.update(loaded)
        }

        useEffect(reload) {
            val refresh = fromHypixel
            fromHypixel = false
            loading = true
            error = null
            val name = Player.getName() ?: Player.accountName()
            if (!refresh) ProfileViewerApi.cached(name)?.let(::show)
            ProfileViewerApi.player(name, refresh, onError = { e ->
                error = ProblemText.error(e)
                loading = false
            }) { loaded ->
                show(loaded)
                loading = false
            }
        }
        useEffect(profile) {
            val items = profile ?: return@useEffect
            DisplayItemStacks.prepare(items.all(), items.stored()) { stacksBuilt++ }
        }

        val stillLoading = startedEmpty &&
            (TimeUtil.currentTimeMillis() - openedAt < MIN_LOADING_MS || viewed == null && error == null)
        useEffect(stillLoading) { waiting.set(stillLoading) }

        val scanned = useMemo(profile, stacksBuilt, reload, PetReader.version) { GearScan.scan(guide.slots, profile) }
        val owned = useMemo(profile, reload) { GearScan.ownedIds(profile) }
        val anywhere = useMemo(profile, stacksBuilt, reload) { GearScan.anywhere(guide.slots, profile) }

        div(className = "dg-window") {
            header(className = "dg-header") {
                div(className = "dg-head-row") {
                    span(className = "dg-title") { +"Diana Guide" }
                    viewed?.let { shown ->
                        div(className = "dg-who") {
                            playerHead(uuidOf(shown.uuid), className = "dg-head")
                            span(className = "dg-who-name") { +shown.name }
                            shown.profile?.let { span(className = "dg-profile", title = "The SkyBlock profile the guide reads") { +it } }
                        }
                    }
                    div(className = "dg-spacer")
                    val wait = viewed?.refreshWaitMillis() ?: 0L
                    span(className = "dg-read", title = "When SBO last loaded your data from Hypixel") { +readText(loading, viewed?.dataAt, now.value) }
                    if (wait > 0) span(className = "dg-read dg-wait") { +minutesSeconds(wait) }
                    button(
                        className = if (loading) "dg-icon-button loading" else "dg-icon-button",
                        disabled = loading || wait > 0,
                        title = if (wait > 0) "You can load your data again in ${minutesSeconds(wait)}" else "Load the newest data from Hypixel",
                        onClick = {
                            fromHypixel = true
                            reload++
                        }
                    ) { img(src = "${StatView.ICONS}/refresh.svg", className = "dg-icon") }
                    closeButton("dg-close") { WeaveUI.close() }
                }
                tabs(value = chapter, onChange = { chapter = it }, className = "dg-tabs") {
                    TABS.forEach { (value, label) -> tab(value, label) }
                }
            }

            if (stillLoading) {
                div(className = "dg-main dg-loading") {
                    img(src = "${StatView.ICONS}/refresh.svg", className = "dg-loading-icon")
                    span { +"Loading your gear and SBO profile..." }
                }
            } else scroll(className = "dg-main weaveui-autohide", ref = main) {
                if (!GearScan.onSkyblock()) banner("You are not on SkyBlock. Armor and inventory come from your SBO profile and can be a few minutes old.")
                error?.let { message ->
                    div(className = "dg-banner bad") {
                        span(className = "dg-banner-text") { +"Could not load your SBO profile: $message Equipment and pets show as unknown." }
                        button(disabled = loading, onClick = { reload++ }) { +"Retry" }
                    }
                }
                when (chapter) {
                    "loadout" -> loadoutTab(guide, scanned, owned)
                    "mf" -> magicFindTab(guide, scanned, anywhere, owned, now.value)
                    "attributes" -> attributesTab(guide, attributeLevels, now.value)
                    "pets" -> petRulesTab(guide, now.value)
                    "tracking" -> trackingTab(guide, scanned, anywhere, owned, now.value)
                    else -> techniqueTab(guide) { id -> openSetting(id, chapter, main.current?.scrollTop ?: 0f) }
                }
            }

            footer(className = "dg-footer") {
                span(className = "dg-footer-text") {
                    +"Based on the "
                    b { +guide.credit.guide }
                    +" by "
                    b { +guide.credit.author }
                    +", with support from "
                    b { +guide.credit.support }
                }
                link("Open guide", guide.credit.url)
            }
        }
    }

    private fun NodeBuilder.banner(text: String) {
        div(className = "dg-banner") { span(className = "dg-banner-text") { +text } }
    }

    /** The `dianaAttributes` breakdown of the Diana stats. Null when the backend did not send it. */
    /** The attribute levels of the own SBO profile in the cache. Null before it was loaded. */
    internal fun cachedAttributeLevels(): Map<String, Int>? =
        ProfileViewerApi.cached(Player.getName() ?: Player.accountName())?.let(::readAttributeLevels)

    private fun readAttributeLevels(loaded: ViewedProfile): Map<String, Int>? {
        val levels = loaded.stats["diana"]?.get("")?.get("dianaAttributes") as? JsonObject ?: return null
        return levels.mapNotNull { (key, value) -> (value as? JsonPrimitive)?.intOrNull?.let { key to it } }.toMap()
    }

    private fun readText(loading: Boolean, dataAt: Long?, now: Long): String = when {
        dataAt != null -> "Updated ${ago(now - dataAt)}" + if (loading) ", loading..." else ""
        loading -> "Loading..."
        else -> "Profile not loaded"
    }

    private fun minutesSeconds(ms: Long): String {
        val seconds = ms / 1000
        return if (seconds >= 60) "${seconds / 60}m ${seconds % 60}s" else "${seconds}s"
    }
}

/** How long ago something was read like "just now" or "5 min ago". */
internal fun ago(ms: Long): String {
    val minutes = ms / 60_000
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        else -> "${minutes / 60} h ago"
    }
}

/**
 * A link that opens in the browser. The `a` of WeaveUI does not navigate by itself. Its tooltip names the site and not
 * the whole URL. A long URL has no spaces to wrap at and ran off the screen.
 */
internal fun NodeBuilder.link(label: String, url: String) {
    val site = url.substringAfter("://").substringBefore('/')
    a(className = "dg-link", title = "Opens $site in your browser", onClick = { SBO.openInBrowser(url) }) { +"$label ↗" }
}
