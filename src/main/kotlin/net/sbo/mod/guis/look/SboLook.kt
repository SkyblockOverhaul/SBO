package net.sbo.mod.guis.look

import net.sbo.weaveui.core.dsl.ComponentScope
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.modal
import net.sbo.weaveui.core.dsl.scroll
import net.sbo.weaveui.core.dsl.useClipboard
import net.sbo.mod.settings.Settings
import net.sbo.mod.settings.categories.Themes
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.save
import net.sbo.mod.utils.events.annotations.SboModule

/** Window sizes. A window's own size is null for the global one from the settings, [AUTO] for Minecraft's GUI scale. */
object UiScale {
    const val AUTO = 0f

    val GLOBAL_CHOICES: List<Float> = listOf(AUTO, 1f, 1.5f, 2f, 2.5f, 3f, 4f)

    val OWN_CHOICES: List<Float?> = listOf(null) + GLOBAL_CHOICES

    private val global: Float get() = parse(Themes.uiScale)?.takeIf { it in GLOBAL_CHOICES } ?: AUTO

    fun id(scale: Float?): String = when {
        scale == null -> "global"
        scale == AUTO -> "auto"
        scale % 1f == 0f -> scale.toInt().toString()
        else -> scale.toString()
    }

    fun parse(id: String): Float? = when (id) {
        "global" -> null
        "auto" -> AUTO
        else -> id.toFloatOrNull()?.takeIf { it in GLOBAL_CHOICES }
    }

    fun label(scale: Float?): String = when (scale) {
        null -> "Global (${label(global)})"
        AUTO -> "Auto"
        else -> id(scale)
    }

    fun own(stored: Float?): Float? = stored?.takeIf { it in GLOBAL_CHOICES }

    /** The scale WeaveUI gets, null = Minecraft's GUI scale. */
    fun resolve(own: Float?): Float? = (own(own) ?: global).takeIf { it != AUTO }
}

fun ComponentScope.useSboScale(own: Float? = null) = useScreenScale(UiScale.resolve(own))

/**
 * Puts the theme and the font on the body, so modals, tooltips and toasts follow them too, and applies the background
 * blur setting. window names the window for players' CSS (`body.sbo-window-<window>`). ownId and ownFont are a theme
 * and a font picked for this window, null uses the global one. Needs `sbo:ui/themes/themes.css` in the window's styles.
 * showProblems = false leaves out the popup with the mistakes in the player's CSS, for what can't be clicked.
 */
fun ComponentScope.useSboTheme(
    window: String,
    ownId: String? = null,
    ownFont: String? = null,
    showProblems: Boolean = true,
    backgroundBlur: Boolean = Themes.backgroundBlur
): SboThemes.Theme {
    val id = ownId ?: Themes.theme
    val theme = useMemo(id) { SboThemes.find(id) }
    val font = SboFonts.resolve(ownFont)
    useBackgroundBlur(backgroundBlur)
    useBodyClass("sbo")
    useBodyClass("sbo-window-$window")
    SboThemes.BASES.forEach { base -> useBodyClass("sbo-theme-$base", theme.base == base) }
    SboFonts.ALL.keys.forEach { fontId -> useBodyClass("sbo-font-$fontId", font == fontId) }
    useThemeCss(theme, showProblems)
    val document = useDocument()
    useEffect(theme) {
        val body = document.body
        // Kept here, the cleanup would read the next theme from the state
        val colors = theme.colors
        colors.forEach { (name, value) -> body.setStyleProperty("--$name", value) }
        onCleanup { colors.keys.forEach { body.removeStyleProperty("--$it") } }
    }
    return theme
}

// The theme's CSS file and user.css after SBO's own CSS, user.css last; read again when one of them changes
private fun ComponentScope.useThemeCss(theme: SboThemes.Theme, showProblems: Boolean) {
    val user = SboThemes.userCss
    fun stamp() = listOfNotNull(theme.css, user).map { it.lastModified() to it.length() }
    val seen = useState(stamp())
    useInterval(1000) {
        val now = stamp()
        if (now != seen.value) seen.value = now
    }
    val themeCss = useMemo(theme, seen.value) { SboThemes.readCss(theme.css) }
    val userCss = useMemo(seen.value) { SboThemes.readCss(user) }
    val themeSheet = useStylesheet(themeCss, theme.css?.name ?: "theme.css")
    val userSheet = useStylesheet(userCss, user.name, order = 1)
    if (showProblems) cssProblems(listOfNotNull(themeSheet, userSheet).flatMap { it.problems }, themeCss to userCss)
}

// The CSS whose mistakes were closed, so other windows don't show them again until a file changes
private var closedCss: Pair<String?, String?>? = null

/** A popup with the mistakes in the player's CSS, when it is loaded or changed and has some. */
private fun ComponentScope.cssProblems(problems: List<String>, texts: Pair<String?, String?>) {
    val clipboard = useClipboard()
    var closedFor by useState(closedCss)
    fun close() {
        closedFor = texts
        closedCss = texts
    }
    modal(open = problems.isNotEmpty() && closedFor != texts, onClose = { close() }, className = "sbo-css-problems") {
        div(className = "sbo-css-problems-title") {
            +"Your CSS has ${problems.size} ${if (problems.size == 1) "mistake" else "mistakes"}"
        }
        div(className = "sbo-css-problems-text") {
            +"Only these lines are skipped, the rest still works. Fix them and save the file, this window checks again by itself."
        }
        scroll(className = "sbo-css-problems-log") {
            problems.forEach { div(className = "sbo-css-problems-line") { +it } }
        }
        div(className = "sbo-css-problems-buttons") {
            button(onClick = { SboThemes.openFolder() }) { +"Open theme folder" }
            button(onClick = { clipboard.set(problems.joinToString("\n")) }) { +"Copy" }
            button(className = "sbo-css-problems-close", onClick = { close() }) { +"Close" }
        }
    }
}

@SboModule
object SboLook {
    const val STYLE = "sbo:ui/themes/themes.css"

    fun init() {
        moveTheme()
        moveFont()
    }

    /** Before the global theme existed, the party finder had its own theme. It becomes the global theme once. */
    private fun moveTheme() {
        if (Themes.inFile) return
        val config = DataManager.partyFinderConfigState
        val old = config.theme ?: return
        if (old != SboThemes.DEFAULT && SboThemes.find(old).id == old) {
            Themes.theme = old
            Settings.save()
        }
        config.theme = null
        config.save()
    }

    /**
     * Before the global font existed, the party finder had its own font. It becomes the global font once, unless a
     * global font was already picked. Inter was the default there, so it is not moved.
     */
    private fun moveFont() {
        val config = DataManager.partyFinderConfigState
        val old = config.font ?: return
        if (old != SboFonts.DEFAULT && old in SboFonts.ALL && Themes.font == SboFonts.DEFAULT) {
            Themes.font = old
            Settings.save()
        }
        config.font = null
        config.save()
    }
}
