package net.sbo.mod.config

import com.mojang.blaze3d.platform.InputConstants
import net.sbo.guilib.core.dom.component
import net.sbo.guilib.core.dom.createContext
import net.sbo.guilib.core.dsl.NodeBuilder
import net.sbo.guilib.core.dsl.aside
import net.sbo.guilib.core.dsl.button
import net.sbo.guilib.core.dsl.colorInput
import net.sbo.guilib.core.dsl.div
import net.sbo.guilib.core.dsl.h1
import net.sbo.guilib.core.dsl.h2
import net.sbo.guilib.core.dsl.header
import net.sbo.guilib.core.dsl.img
import net.sbo.guilib.core.dsl.input
import net.sbo.guilib.core.dsl.modal
import net.sbo.guilib.core.dsl.multiSelect
import net.sbo.guilib.core.dsl.numberInput
import net.sbo.guilib.core.dsl.scroll
import net.sbo.guilib.core.dsl.select
import net.sbo.guilib.core.dsl.slider
import net.sbo.guilib.core.dsl.span
import net.sbo.guilib.core.dsl.switch
import net.sbo.guilib.core.dsl.textarea
import net.sbo.guilib.core.dsl.useClipboard
import net.sbo.guilib.core.dsl.useEscapeBack
import net.sbo.guilib.core.event.MouseEvent
import net.sbo.guilib.fabric.GuiLib
import net.sbo.guilib.fabric.GuiLibScreen
import net.sbo.mod.guis.look.SboLook
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.guis.look.useSboScale
import net.sbo.mod.guis.look.useSboTheme
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.nio.file.FileAlreadyExistsException
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

object ConfigGui {
    private val STYLES = listOf("sbo:ui/config/config.css", SboLook.STYLE)

    /**
     * @param onBack run by the back button, no back button when null
     * @param whatsNew the What's New page, opened first when it asks for that and there is no [page] or [query]
     * @param page the category to open on, the first category when null
     * @param query typed into the search
     * @param focus the setting to scroll to and mark. Its category opens unless [page] is given
     * @param escapeBack Escape runs [onBack] instead of closing the screen
     */
    fun open(
        config: Config,
        title: String,
        onBack: (() -> Unit)? = null,
        whatsNew: WhatsNew? = null,
        page: Category? = null,
        query: String = "",
        focus: ConfigElement? = null,
        escapeBack: Boolean = false,
    ) {
        val start = page ?: focus?.let { categoryOf(config, it) }
        GuiLib.open(app(config, title, onBack, whatsNew, start, query, focus, escapeBack), STYLES, title)
    }

    /** The setting with the id [id] anywhere in [config]. Null when there is none. */
    fun find(config: Category, id: String): ConfigEntry<*>? =
        config.elements.firstOrNull { it is ConfigEntry<*> && it.id == id } as ConfigEntry<*>?
            ?: config.children.firstNotNullOfOrNull { find(it, id) }

    fun screen(config: Config, title: String, onBack: (() -> Unit)? = null, whatsNew: WhatsNew? = null): GuiLibScreen =
        GuiLib.screen(app(config, title, onBack, whatsNew), STYLES, title)

    private fun app(
        config: Config,
        title: String,
        onBack: (() -> Unit)?,
        whatsNew: WhatsNew?,
        page: Category? = null,
        query: String = "",
        focus: ConfigElement? = null,
        escapeBack: Boolean = false,
    ) = component(title) { App(AppProps(config, onBack, whatsNew?.takeIf { it.hits.isNotEmpty() }, page, query, focus, escapeBack)) }
}

private class Ui(
    val changed: () -> Unit,
    val show: (Category, ConfigElement) -> Unit,
    /** Shows [ConfigElement] wherever it is, used by the requirement links. */
    val jump: (ConfigElement) -> Unit,
    /** The subs opened, every other one shows only its title till it is clicked. */
    val expanded: Set<String>,
    val toggle: (String) -> Unit,
    /** Opens [StringsEntry] in the big editor. */
    val edit: (StringsEntry) -> Unit,
    /** Runs the action right away, or after the player accepted the [ConfigEntry.warning] when there is one. */
    val confirm: (ConfigEntry<*>, () -> Unit) -> Unit,
    /** Shows what [ConfigElement] does in the bar on the right. */
    val hover: (ConfigElement) -> Unit,
)

private class PendingWarning(val entry: ConfigEntry<*>, val accept: () -> Unit)

private val UiContext = createContext<Ui?>(null, "ConfigUi")

/**
 * @property startPage the category shown first, the first category when null
 * @property startQuery typed into the search when the screen opens
 * @property focus the setting scrolled to and marked when the screen opens
 * @property escapeBack Escape runs onBack instead of closing the screen
 */
private data class AppProps(
    val config: Config,
    val onBack: (() -> Unit)?,
    val whatsNew: WhatsNew?,
    val startPage: Category?,
    val startQuery: String,
    val focus: ConfigElement? = null,
    val escapeBack: Boolean = false,
)

private val App = component<AppProps>("ConfigApp") { (config, onBack, whatsNew, startPage, startQuery, focus, escapeBack) ->
    val hasGeneral = config.elements.isNotEmpty()
    // No All Settings page, it opens on the first category
    var page by useState(startPage ?: config.children.firstOrNull())
    // What's New is shown instead of the page while this is on
    var showNew by useState(startPage == null && startQuery.isEmpty() && whatsNew?.openFirst == true)
    // The count only marks it as not looked at yet
    var newSeen by useState(whatsNew?.seen == true)
    var query by useState(startQuery)
    var target by useState<ConfigElement?>(null)
    var editing by useState<StringsEntry?>(null)
    var warning by useState<PendingWarning?>(null)
    // The last hovered setting, it stays so its links can be clicked
    var detail by useState<ConfigElement?>(null)
    var configOpen by useState(false)
    var configName by useState(DataManager.sboData.configName)

    fun applyConfigName(name: String) {
        configName = name
        DataManager.sboData.configName = name
        DataManager.sboData.save()
    }
    var expanded by useState<Set<String>>(DataManager.sboData.expandedSettings.toSet())
    val revision = useState(0)
    val body = useElementRef()
    useSboScale()
    useSboTheme("settings")

    fun setExpanded(keys: Set<String>) {
        expanded = keys
        DataManager.sboData.expandedSettings = keys.toMutableSet()
        DataManager.sboData.save()
    }

    fun show(category: Category, element: ConfigElement) {
        page = category
        showNew = false
        query = ""
        target = element
        // Jumping from the search into a collapsed sub opens it
        // Jumping to a subsetting opens the setting it is under too
        val keys = listOfNotNull(collapseKeyOf(category, element), subsKeyOf(category, element))
        if (keys.isNotEmpty()) setExpanded(expanded + keys)
    }

    val ui = useMemo(expanded) {
        Ui(
            changed = {
                revision.update { it + 1 }
                config.save()
            },
            show = ::show,
            jump = { element ->
                categoryOf(config, element)?.let { category ->
                    // A setting in a switched off sub is hidden, so that goes to the sub instead
                    val offSub = (element as? ConfigEntry<*>)?.sub?.takeIf { !it.enabled }
                    show(category, offSub ?: element)
                }
            },
            expanded = expanded,
            toggle = { key -> setExpanded(if (key in expanded) expanded - key else expanded + key) },
            edit = { editing = it },
            confirm = { entry, action -> if (entry.warning == null) action() else warning = PendingWarning(entry, action) },
            hover = { if (detail !== it) detail = it },
        )
    }
    val hits = useMemo(query, revision.value) { search(config, query) }
    val searching = query.isNotBlank()

    // Typing and dragging only save when the screen closes
    useEffect { onCleanup { config.save() } }
    useEscapeBack(searching) { query = "" }
    useEscapeBack(escapeBack && onBack != null && !searching) { onBack?.invoke() }
    useEffect { focus?.let(ui.jump) }
    useEffect(page, searching, showNew) { body.current?.scrollTop = 0f }
    useEffect(showNew) {
        if (!showNew) return@useEffect
        whatsNew?.onOpened()
        newSeen = true
    }
    useEffect(target) {
        val element = target ?: return@useEffect
        // A few frames later the category page is laid out
        setTimeout(60) {
            val container = body.current ?: return@setTimeout
            val row = container.querySelector("#${rowId(element)}") ?: return@setTimeout
            container.scrollTop += row.getBoundingClientRect().y - container.getBoundingClientRect().y - 24f
        }
        setTimeout(2000) { target = null }
    }

    UiContext.Provider(ui) {
        div(className = "cfg-window") {
            header(className = "cfg-header") {
                if (onBack != null) {
                    button(className = "cfg-back", title = "Back", onClick = { onBack() }) { +"‹" }
                }
                span(className = "cfg-title") { +config.name }
                div(className = "cfg-search") {
                    input(
                        className = "cfg-search-input",
                        value = query,
                        placeholder = "Search all settings…",
                        autoFocus = false,
                        onInput = { query = it.value },
                    )
                    if (searching) {
                        button(className = "cfg-search-clear", title = "Clear the search", onClick = { query = "" }) { +"✕" }
                    }
                }
                button(className = "cfg-close", title = "Close", onClick = { GuiLib.close() }) { +"x" }
            }

            div(className = "cfg-main") {
                aside(className = "cfg-sidebar") {
                    scroll(className = "cfg-categories guilib-autohide") {
                        if (whatsNew != null) {
                            val classes = listOfNotNull("cfg-category", "home", "whats-new", "active".takeIf { showNew && !searching }).joinToString(" ")
                            button(className = classes, key = "cat:new", onClick = {
                                showNew = true
                                query = ""
                            }) {
                                span(className = "cfg-category-name") { +"What's New" }
                                if (!newSeen) span(className = "cfg-count") { +whatsNew.hits.size.toString() }
                            }
                        }
                        // Recommended features that are off, the link goes away once they are all on
                        val recommended = recommendedOff(config)
                        if (recommended.isNotEmpty() || page === RecommendedPage) {
                            val classes = listOfNotNull("cfg-category", "home", "active".takeIf { page === RecommendedPage && !showNew && !searching }).joinToString(" ")
                            button(className = classes, key = "cat:recommended", onClick = {
                                page = RecommendedPage
                                showNew = false
                                query = ""
                            }) {
                                span(className = "cfg-category-name") { +"Recommended" }
                                if (recommended.isNotEmpty()) span(className = "cfg-count") { +recommended.size.toString() }
                            }
                        }
                        if (hasGeneral) {
                            categoryLink(config.id, "General", page === config && !showNew && !searching, hits.count { it.path.size == 1 }, searching) {
                                page = config
                                showNew = false
                                query = ""
                            }
                        }
                        config.children.forEach { category ->
                            val count = hits.count { it.path.getOrNull(1) === category }
                            categoryLink(category.id, category.name, page === category && !showNew && !searching, count, searching) {
                                page = category
                                showNew = false
                                query = ""
                            }
                        }
                    }
                }

                scroll(className = "cfg-body guilib-autohide", ref = body) {
                    when {
                        searching -> results(query, hits, revision.value)
                        showNew && whatsNew != null -> whatsNewPage(whatsNew, revision.value, ui)
                        page === RecommendedPage -> recommendedPage(config, revision.value, ui)
                        page === config -> {
                            h1(className = "cfg-page-title") { +"General" }
                            elements(config, revision.value, target, ui)
                        }
                        else -> page?.let { categoryPage(it, revision.value, target, ui) }
                    }
                }

                aside(className = "cfg-details") {
                    scroll(className = "cfg-details-scroll guilib-autohide") { details(detail, ui) }
                    SettingsPanel(SettingsPanelProps(config, configName, revision.value, onSwitched = { name ->
                        applyConfigName(name)
                        ui.changed()
                    }, onManage = { configOpen = true }))
                }
            }

            editing?.let { entry ->
                StringsEditor(EditorProps(entry) {
                    editing = null
                    ui.changed()
                })
            }

            if (configOpen) ConfigSaver(ConfigSaverProps(config, configName, onClose = { name ->
                configOpen = false
                if (name != null) {
                    applyConfigName(name)
                    ui.changed()
                }
            }, onRenamed = { from, to -> if (from == configName) applyConfigName(to) }))

            val pending = warning
            modal(open = pending != null, onClose = { warning = null }, className = "cfg-warning") {
                if (pending != null) {
                    div(className = "cfg-warning-title") { +"⚠ Use at your own risk" }
                    description(pending.entry.warning.orEmpty(), "cfg-warning-text")
                    div(className = "cfg-warning-text") { +"SBO does not guarantee that you won't get banned for using ${pending.entry.name}." }
                    div(className = "cfg-warning-buttons") {
                        button(className = "cfg-button", onClick = { warning = null }) { +"Cancel" }
                        button(className = "cfg-button cfg-warning-accept", onClick = {
                            warning = null
                            pending.accept()
                        }) { +"I understand" }
                    }
                }
            }
        }
    }
}

private fun NodeBuilder.categoryLink(
    id: String,
    label: String,
    active: Boolean,
    count: Int,
    searching: Boolean,
    onClick: () -> Unit,
) {
    val classes = listOfNotNull(
        "cfg-category",
        "active".takeIf { active },
        "no-hits".takeIf { searching && count == 0 },
    ).joinToString(" ")
    button(className = classes, key = "cat:$id", onClick = { onClick() }) {
        span(className = "cfg-category-name") { +label }
        if (searching && count > 0) span(className = "cfg-count") { +count.toString() }
    }
}

// The Recommended page, only a marker for the page state, it has no settings of its own
private object RecommendedPage : Category("sbo:recommended")

private fun recommendedOff(config: Category): List<BooleanEntry> =
    allCategories(config).asSequence().flatMap { it.entries }.filterIsInstance<BooleanEntry>().filter { it.recommended && !it.value }.toList()

private fun allCategories(category: Category): List<Category> = listOf(category) + category.children.flatMap(::allCategories)

private fun NodeBuilder.recommendedPage(config: Category, revision: Int, ui: Ui) {
    h1(className = "cfg-page-title") { +"Recommended" }
    val off = recommendedOff(config)
    if (off.isEmpty()) {
        description("You use every feature we recommend.", "cfg-page-description")
        return
    }
    description("Features we think every Diana player should use. You have these turned off.", "cfg-page-description")
    div(className = "cfg-new-actions") {
        button(className = "cfg-button", title = "Turn every feature below on", onClick = {
            // Settings with a warning are only turned on one at a time, after their popup
            off.forEach { if (it.warning == null) it.set(true) }
            ui.changed()
        }) { +"Enable all" }
    }
    off.forEach { Row(RowProps(it, revision, false), key = "rec:${it.id}") }
}

private data class ConfigSaverProps(val config: Config, val current: String, val onClose: (String?) -> Unit, val onRenamed: (String, String) -> Unit)

// Saves the settings under a name and loads, renames and deletes saved ones; onClose gets the config's name after a save or load
private val ConfigSaver = component<ConfigSaverProps>("ConfigSaver") { (config, current, onClose, onRenamed) ->
    var name by useState("")
    // The menu opens on the saved settings, the name field only shows after Save as New
    var saving by useState(false)
    var error by useState<String?>(null)
    // Deleting takes a second click, the armed button says what it does
    var armed by useState<Pair<String, String>?>(null)
    var renaming by useState<String?>(null)
    var newName by useState("")
    var listVersion by useState(0)
    val saved = useMemo(listVersion) { runCatching { config.savedConfigs() }.getOrDefault(emptyList()) }

    fun validName(text: String): String? {
        val clean = text.trim()
        if (clean.isNotEmpty() && clean.length <= MAX_CONFIG_NAME) return clean
        error = "The name needs 1 to $MAX_CONFIG_NAME characters"
        return null
    }

    fun NodeBuilder.armedButton(savedName: String, action: String, label: String, confirm: String, run: () -> Unit) {
        val sure = armed == savedName to action
        button(className = if (sure) "cfg-button cfg-warning-accept" else "cfg-button", onClick = {
            if (sure) {
                armed = null
                run()
            } else {
                armed = savedName to action
            }
        }) { +if (sure) confirm else label }
    }

    fun save() {
        val clean = validName(name) ?: return
        error = saveConfig(config, current, saved, clean)
        if (error == null) onClose(clean)
    }

    fun rename(savedName: String) {
        val clean = validName(newName) ?: return
        if (clean != savedName) {
            val failure = runCatching { config.renameSaved(savedName, clean) }.exceptionOrNull()
            if (failure != null) {
                error = if (failure is FileAlreadyExistsException) "$clean is already there" else "Could not rename: ${failure.message}"
                return
            }
            onRenamed(savedName, clean)
        }
        renaming = null
        listVersion++
    }

    modal(open = true, onClose = { onClose(null) }, className = "cfg-config-saver") {
        div(className = "cfg-config-saver-title") { +"Load/Save Settings" }
        div(className = "cfg-config-saver-current") { +"Current Settings: $current" }
        if (saved.isEmpty()) {
            div(className = "cfg-warning-text") { +"No saved settings yet. Save as New keeps every setting in here under a name, not your trackers or anything else." }
        } else {
            div(className = "cfg-warning-text") { +"The blue one is in use, your changes save into it by themselves." }
            scroll(className = "cfg-config-saver-list guilib-autohide") {
                saved.forEach { savedName ->
                    div(className = "cfg-config-saver-item", key = savedName) {
                        if (renaming == savedName) {
                            input(className = "cfg-text cfg-config-saver-item-name", value = newName, onInput = {
                                newName = it.value
                                error = null
                            }, onKeyDown = { if (it.key == "Enter") rename(savedName) })
                            button(className = "cfg-button cfg-config-saver-save", onClick = { rename(savedName) }) { +"OK" }
                            button(className = "cfg-button", onClick = { renaming = null }) { +"Cancel" }
                        } else {
                            span(className = "cfg-config-saver-item-name") { +savedName }
                            // Blue like a switch that is on while it is the config in use
                            button(className = if (savedName == current) "cfg-button cfg-config-saver-active" else "cfg-button", onClick = {
                                armed = null
                                error = loadConfig(config, savedName)
                                if (error == null) onClose(savedName)
                            }) { +if (savedName == current) "Loaded" else "Load" }
                            button(className = "cfg-button", onClick = {
                                renaming = savedName
                                newName = savedName
                                armed = null
                            }) { +"Rename" }
                            armedButton(savedName, "delete", "Delete", "Delete?") {
                                runCatching { config.deleteSaved(savedName) }
                                    .onFailure { error = "Could not delete $savedName: ${it.message}" }
                                listVersion++
                            }
                        }
                    }
                }
            }
        }
        if (saving) {
            input(className = "cfg-text cfg-config-saver-name", value = name, placeholder = "Name for these settings", onInput = {
                name = it.value
                error = null
            }, onKeyDown = { if (it.key == "Enter") save() })
        }
        error?.let { div(className = "cfg-config-saver-error") { +it } }
        div(className = "cfg-warning-buttons") {
            if (saving) {
                button(className = "cfg-button", onClick = {
                    saving = false
                    error = null
                }) { +"Cancel" }
                button(className = "cfg-button cfg-config-saver-save", onClick = { save() }) { +"Save" }
            } else {
                button(className = "cfg-button", onClick = { onClose(null) }) { +"Close" }
                button(className = "cfg-button cfg-config-saver-save", onClick = {
                    saving = true
                    renaming = null
                    armed = null
                }) { +"Save as New" }
            }
        }
    }
}

private const val MAX_CONFIG_NAME = 48

private fun configNameError(clean: String) = if (clean.length in 1..MAX_CONFIG_NAME) null else "The name needs 1 to $MAX_CONFIG_NAME characters"

// What went wrong, null when it worked
private fun saveConfig(config: Config, current: String, saved: List<String>, clean: String): String? {
    // No copies of another config; the one in use follows every change, so saving it as a new one is fine once
    val twin = saved.firstOrNull { it != current && it != clean && runCatching { config.sameAsSaved(it) }.getOrDefault(false) }
    if (twin != null) return "$twin already has these settings"
    return runCatching { config.saveAs(clean) }.exceptionOrNull()?.let { "Could not save: ${it.message}" }
}

private fun loadConfig(config: Config, name: String): String? =
    runCatching { config.loadSaved(name) }.exceptionOrNull()?.let { "Could not load $name: ${it.message}" }

private data class SettingsPanelProps(
    val config: Config,
    val current: String,
    val revision: Int,
    val onSwitched: (String) -> Unit,
    val onManage: () -> Unit,
)

// Load/Save Settings at the bottom of the bar on the right: the saved settings to load and saving these as new ones.
// Renaming and deleting are in the window behind Manage
private val SettingsPanel = component<SettingsPanelProps>("SettingsPanel") { (config, current, revision, onSwitched, onManage) ->
    val clipboard = useClipboard()
    var name by useState("")
    var error by useState<String?>(null)
    var notice by useState<String?>(null)
    var making by useState(false)
    // The settings Import Save took from the clipboard, saved under the name typed next
    var imported by useState<String?>(null)
    val saved = useMemo(revision, current) { runCatching { config.savedConfigs() }.getOrDefault(emptyList()) }

    fun stop() {
        making = false
        imported = null
        name = ""
        error = null
    }

    fun save() {
        val clean = name.trim()
        val text = imported
        error = configNameError(clean) ?: if (text == null) saveConfig(config, current, saved, clean) else runCatching { config.importAs(clean, text) }.exceptionOrNull()?.let {
            if (it is FileAlreadyExistsException) "There already are settings named $clean" else "Could not import: ${it.message}"
        }
        if (error != null) return
        stop()
        if (text == null) onSwitched(clean) else {
            notice = "Imported as $clean"
            onSwitched(current)
        }
    }

    div(className = "cfg-settings-panel") {
        div(className = "cfg-config-box-title") { +"Load/Save Settings" }
        div(className = "cfg-config-box-name") { +"Current Settings: $current" }
        if (saved.isNotEmpty()) {
            scroll(className = "cfg-panel-list guilib-autohide") {
                saved.forEach { savedName ->
                    div(className = "cfg-panel-item", key = savedName) {
                        span(className = "cfg-config-saver-item-name") { +savedName }
                        // Blue like a switch that is on while it is the one in use
                        val loaded = savedName == current
                        button(className = if (loaded) "cfg-button cfg-panel-load cfg-config-saver-active" else "cfg-button cfg-panel-load", onClick = {
                            error = loadConfig(config, savedName)
                            notice = null
                            if (error == null) onSwitched(savedName)
                        }) { +if (loaded) "Loaded" else "Load" }
                    }
                }
            }
            button(className = "cfg-panel-manage", title = "Rename or delete saved settings", onClick = { onManage() }) { +"Manage" }
        }
        if (making) {
            input(className = "cfg-text cfg-panel-name", value = name, placeholder = if (imported == null) "Name for these settings" else "Name for the imported settings", onInput = {
                name = it.value
                error = null
            }, onKeyDown = { if (it.key == "Enter") save() })
        }
        error?.let { div(className = "cfg-config-saver-error") { +it } }
        notice?.let { div(className = "cfg-panel-notice") { +it } }
        if (making) {
            button(className = "cfg-button cfg-config-saver-save cfg-panel-wide", onClick = { save() }) { +"Save" }
            button(className = "cfg-button cfg-panel-wide", onClick = { stop() }) { +"Cancel" }
        } else {
            button(className = "cfg-button cfg-config-saver-save cfg-panel-wide", onClick = {
                making = true
                notice = null
            }) { +"Make New Save" }
            div(className = "cfg-panel-buttons") {
                button(className = "cfg-button", title = "Save the settings of a code from Export Save", onClick = {
                    val text = runCatching { clipboard.get() }.getOrNull().orEmpty()
                    notice = null
                    if (Config.decodeCode(text) != null) {
                        imported = text
                        making = true
                        error = null
                    } else error = "Copy a settings code from Export Save first"
                }) { +"Import Save" }
                button(className = "cfg-button", title = "Copy a code of these settings to share them", onClick = {
                    error = runCatching { clipboard.set(config.exportCode()) }.exceptionOrNull()?.let { "Could not copy: ${it.message}" }
                    notice = if (error == null) "Copied a code of $current" else null
                }) { +"Export Save" }
            }
        }
    }
}

// The settings added since the last version, with switches for all of them at once
private fun NodeBuilder.whatsNewPage(whatsNew: WhatsNew, revision: Int, ui: Ui) {
    h1(className = "cfg-page-title") { +whatsNew.title }
    if (whatsNew.text.isNotEmpty()) description(whatsNew.text, "cfg-page-description")
    val toggles = whatsNew.hits.asSequence().mapNotNull { it.element as? ConfigEntry<*> }.filter(::switchable).toList()
    if (toggles.isNotEmpty()) {
        div(className = "cfg-new-actions") {
            button(className = "cfg-button", title = "Turn every new feature below on", onClick = {
                // Settings with a warning are only turned on one at a time, after their popup
                toggles.forEach { if (it.warning == null) switchTo(it, true) }
                ui.changed()
            }) { +"Enable all" }
            button(className = "cfg-button", title = "Turn every new feature below off", onClick = {
                toggles.forEach { switchTo(it, false) }
                ui.changed()
            }) { +"Disable all" }
        }
    }
    whatsNew.extra?.let { Row(RowProps(it, revision, false), key = "new:extra") }
    whatsNew.hits.groupBy { (it.element as ConfigEntry<*>).since }.forEach { (since, group) ->
        div(className = "cfg-result-group", key = "new:$since") {
            h2(className = "cfg-result-category") { +"New in $since" }
            group.forEach { hit ->
                Row(RowProps(hit.element, revision, false, hit), key = "new:${System.identityHashCode(hit.element)}")
            }
        }
    }
}

private fun NodeBuilder.categoryPage(category: Category, revision: Int, target: ConfigElement?, ui: Ui) {
    h1(className = "cfg-page-title") { +category.name }
    if (category.description.isNotEmpty()) description(category.description, "cfg-page-description")
    elements(category, revision, target, ui)
    category.children.forEach { child ->
        h2(className = "cfg-child-category", key = "child:${child.id}") { +child.name }
        elements(child, revision, target, ui)
    }
}

// Every sub with its settings is a group, the groups below each other
private fun NodeBuilder.elements(category: Category, revision: Int, target: ConfigElement?, ui: Ui) {
    val cards = mutableListOf<MutableList<IndexedValue<ConfigElement>>>()
    for (element in category.elements.withIndex()) {
        if (element.value is Sub || cards.isEmpty()) cards.add(mutableListOf())
        cards.last().add(element)
    }
    div(className = "cfg-cards") { cards.forEach { card(category, it, revision, target, ui) } }
}

private fun NodeBuilder.card(category: Category, card: List<IndexedValue<ConfigElement>>, revision: Int, target: ConfigElement?, ui: Ui) {
    div(className = "cfg-card", key = "${category.id}:card:${card.first().index}") { cardElements(category, card, revision, target, ui) }
}

private fun NodeBuilder.cardElements(category: Category, card: List<IndexedValue<ConfigElement>>, revision: Int, target: ConfigElement?, ui: Ui) {
    var hidden = false
    // Whether the setting the next subsettings are under is opened
    var subsOpen = false
    card.forEach { (i, element) ->
        when (element) {
            is Sub -> {
                hidden = false
                if (!element.condition()) return@forEach
                val key = collapseKey(category, element)
                SubHeader(SubHeaderProps(element, element.enabled, key, ui), key = "${category.id}:sub:$i")
                hidden = element.toggleable && !element.enabled
            }
            is Button -> if (!hidden && element.condition()) Row(RowProps(element, revision, element === target), key = "${category.id}:btn:$i")
            is ConfigEntry<*> -> if (element.subsetting) {
                if (!hidden && subsOpen) Row(RowProps(element, revision, element === target, sub = true), key = "${category.id}:${element.id}")
            } else {
                val next = category.elements.getOrNull(i + 1)
                val subs = subsKey(category, element).takeIf { next is ConfigEntry<*> && next.subsetting }
                subsOpen = subs != null && subs in ui.expanded
                if (!hidden) Row(RowProps(element, revision, element === target, subs = subs, open = subsOpen), key = "${category.id}:${element.id}")
            }
        }
    }
}

// enabled is part of the props so the header redraws when the sub is switched
private data class SubHeaderProps(val sub: Sub, val enabled: Boolean, val key: String, val ui: Ui)

// A sub without a title only separates, there is nothing to click or switch
private val SubHeader = component<SubHeaderProps>("ConfigSub") { (sub, enabled, _, ui) ->
    val classes = listOfNotNull("cfg-sub", "collapsed".takeIf { !enabled }, "off".takeIf { !enabled }).joinToString(" ")
    div(className = classes, id = rowId(sub), onMouseEnter = { if (sub.description.isNotEmpty()) ui.hover(sub) }) {
        if (sub.toggleable) {
            div(className = "cfg-sub-head") {
                // Always open for now, the pill only shows on a sub that was turned off so it can be turned back on
                h2(className = "cfg-sub-title") { +sub.title }
                if (!enabled) button(
                    className = "cfg-sub-toggle",
                    title = if (enabled) "Turn off everything in ${sub.title}" else "Turn ${sub.title} back on",
                    onClick = {
                        sub.setEnabled(!enabled)
                        ui.changed()
                    },
                ) { +if (enabled) "ON" else "OFF" }
            }
        }
        // A titled sub's description is in the bar on the right
        if (!sub.toggleable && sub.description.isNotEmpty()) description(sub.description, "cfg-sub-description")
    }
}

// By title, so it stays open when settings are added or moved
private fun collapseKey(category: Category, sub: Sub) = "${category.id}/${sub.title.stripFormatting()}"

private fun collapseKeyOf(category: Category, element: ConfigElement): String? {
    for (owner in listOf(category) + category.children) {
        var current: Sub? = null
        for (e in owner.elements) {
            if (e is Sub) current = e.takeIf { it.title.isNotEmpty() && it.condition() }
            if (e === element) return current?.let { collapseKey(owner, it) }
        }
    }
    return null
}

// By id, a sub's key is its title so they never clash
private fun subsKey(category: Category, entry: ConfigEntry<*>) = "${category.id}#${entry.id}"

private fun subsKeyOf(category: Category, element: ConfigElement): String? {
    if ((element as? ConfigEntry<*>)?.subsetting != true) return null
    for (owner in listOf(category) + category.children) {
        val index = owner.elements.indexOf(element)
        if (index < 0) continue
        val parent = owner.elements.subList(0, index).lastOrNull { it !is ConfigEntry<*> || !it.subsetting } as? ConfigEntry<*>
        return parent?.let { subsKey(owner, it) }
    }
    return null
}

private fun NodeBuilder.results(query: String, hits: List<SearchHit>, revision: Int) {
    if (hits.isEmpty()) {
        div(className = "cfg-empty") { +"No settings match \"${query.trim()}\"." }
        return
    }
    div(className = "cfg-results-info") { +if (hits.size == 1) "1 setting found" else "${hits.size} settings found" }
    hits.groupBy { it.category }.forEach { (category, group) ->
        div(className = "cfg-result-group", key = "group:${category.id}") {
            h2(className = "cfg-result-category") { +placeName(group.first().path) }
            group.forEach { hit ->
                Row(RowProps(hit.element, revision, false, hit), key = "hit:${category.id}:${System.identityHashCode(hit.element)}")
            }
        }
    }
}

private fun placeName(path: List<Category>) = if (path.size == 1) "General" else path.asSequence().drop(1).joinToString(" › ") { it.name }

private fun NodeBuilder.description(text: String, className: String) {
    div(className = className) {
        text.lines().forEach { line -> div(className = "cfg-line") { +line.ifEmpty { " " } } }
    }
}

private fun rowId(element: ConfigElement) = "cfg-row-${System.identityHashCode(element)}"

/**
 * @property subs the key of the subsettings under it, null without any
 * @property open whether its subsettings are shown
 * @property sub whether it is a subsetting
 */
private data class RowProps(
    val element: ConfigElement,
    val revision: Int,
    val highlighted: Boolean,
    val hit: SearchHit? = null,
    val subs: String? = null,
    val open: Boolean = false,
    val sub: Boolean = false,
)

private val Row = component<RowProps>("ConfigRow") { (element, _, highlighted, hit, subs, open, sub) ->
    val refresh = useForceUpdate()
    val ui = useContext(UiContext) ?: return@component

    // Locked while a setting from depends(...) is off
    val locked = element is ConfigEntry<*> && !element.requirementsMet(ignoreMasterToggle = true)
    val classes = listOfNotNull(
        "cfg-row",
        "highlighted".takeIf { highlighted },
        "locked".takeIf { locked },
        "subsetting".takeIf { sub },
        "has-subs".takeIf { subs != null },
        "switch".takeIf { element is BooleanEntry },
    ).joinToString(" ")
    // The whole row opens the subsettings
    val rowClick: ((MouseEvent) -> Unit)? = subs?.let { { _ -> ui.toggle(it) } }
    div(className = classes, id = rowId(element), onClick = rowClick, onMouseEnter = { ui.hover(element) }) {
        div(className = "cfg-row-text") {
            if (subs != null) {
                val hint = if (open) "Hide its settings" else "Show its settings"
                div(className = if (open) "cfg-row-name has-subs open" else "cfg-row-name has-subs") {
                    // The name opens its subsettings too, the arrow alone is a small target
                    span(className = "cfg-row-name-text", title = hint) { +rowName(element) }
                    span(className = "cfg-subs-arrow", title = hint) { span(className = "cfg-row-arrow") }
                }
            } else {
                div(className = "cfg-row-name") { +rowName(element) }
            }
            if (hit != null) {
                val place = listOfNotNull(placeName(hit.path), hit.sub?.title?.takeIf { it.isNotEmpty() }).joinToString(" › ")
                // The setting is hidden on the page while its sub is off, so that jumps to the sub instead
                val offSub = hit.sub?.takeIf { !it.enabled }
                span(className = "cfg-row-place", title = "Show it in its category", onClick = { ui.show(hit.category, offSub ?: element) }) {
                    +if (offSub != null) "$place · off ↗" else "$place ↗"
                }
            }
            (element as? ConfigEntry<*>)?.caution?.let { caution ->
                div(className = "cfg-row-caution") {
                    img(src = "sbo:ui/config/caution.svg", className = "cfg-row-caution-icon")
                    span { +caution }
                }
            }
            // Only while it can't be used, otherwise it's just noise
            if (locked) needs(element, ui)
        }
        // Using the control doesn't open the subsettings too
        div(className = "cfg-row-control", onClick = { e -> e.stopPropagation() }) {
            when (element) {
                is Button -> button(className = "cfg-button", onClick = {
                    element.onClick()
                    ui.changed()
                }) { +(element.text ?: "Open") }
                is ConfigEntry<*> -> control(element, ui, refresh, locked)
                is Sub -> {}
            }
        }
    }
}

// What the hovered setting does, the rows only show their names
private fun NodeBuilder.details(element: ConfigElement?, ui: Ui) {
    if (element == null) {
        div(className = "cfg-details-empty") { +"Hover over a setting to see what it does." }
        return
    }
    div(className = "cfg-details-card") {
        div(className = "cfg-details-name") { +rowName(element) }
        val text = rowDescription(element)
        if (text.isNotEmpty()) description(text, "cfg-details-text")
        if (element is ConfigEntry<*>) {
            if (element.requirements.isNotEmpty()) needs(element, ui)
            element.since?.let { div(className = "cfg-details-since") { +"Added in $it" } }
        }
    }
}

// Every required setting links to itself, green when it is as needed and red when not
private fun NodeBuilder.needs(entry: ConfigEntry<*>, ui: Ui) {
    div(className = "cfg-row-needs") {
        +"Needs: "
        entry.requirements.forEachIndexed { i, requirement ->
            if (i > 0) +", "
            val met = requirement.isMet(ignoreMasterToggle = true)
            val conditions = requirement.conditions.mapNotNull { condition -> condition.entry?.let { condition to it } }
            if (requirement.any && conditions.size > 1) +"one of "
            conditions.forEachIndexed { j, (condition, required) ->
                if (j > 0) +if (requirement.any) " or " else ", "
                val state = when {
                    condition.isMet(ignoreMasterToggle = true) -> "ok"
                    // In a met "one of" the others don't need to change
                    met -> "idle"
                    else -> "missing"
                }
                val label = listOf(required.name, condition.state).asSequence().filter { it.isNotEmpty() }.joinToString(" ")
                span(className = "cfg-needs-link $state", title = "Show ${required.name}", onClick = { ui.jump(required) }) { +label }
            }
        }
    }
}

private fun categoryOf(category: Category, element: ConfigElement): Category? =
    if (element in category.elements) category else category.children.firstNotNullOfOrNull { categoryOf(it, element) }

private fun rowName(element: ConfigElement) = when (element) {
    is Button -> element.title
    is ConfigEntry<*> -> element.name
    is Sub -> element.title
}

private fun rowDescription(element: ConfigElement) = when (element) {
    is Button -> element.description
    is ConfigEntry<*> -> element.description
    is Sub -> element.description
}

private fun NodeBuilder.control(entry: ConfigEntry<*>, ui: Ui, refresh: () -> Unit, locked: Boolean) {
    when (entry) {
        is BooleanEntry -> switch(checked = entry.value, disabled = locked, onChange = {
            val on = it.checked
            fun apply() {
                entry.set(on)
                ui.changed()
            }
            if (on) ui.confirm(entry, ::apply) else apply()
        })
        is NumberEntry<*> -> number(entry, ui, refresh)
        is ColorEntry -> colorInput(value = entry.value, alpha = entry.allowAlpha, onChange = {
            entry.set(it)
            ui.changed()
        })
        is StringEntry -> input(className = "cfg-text", value = entry.value, onInput = {
            entry.set(it.value)
            refresh()
        })
        is StringsEntry -> strings(entry, ui, refresh)
        is KeybindEntry -> KeybindControl(KeybindProps(entry, entry.value, entry.conflicts(), locked, ui.changed, ui.confirm))
        is ChoiceEntry -> {
            val options = entry.options()
            select(value = entry.value, className = "cfg-select", onChange = { event ->
                entry.set(event.value)
                ui.changed()
            }) {
                options.forEach { option(it.id, it.label, title = it.description.ifEmpty { null }) }
            }
        }
        is OptionEntry<*> -> {
            select(value = entry.value.name, className = "cfg-select", onChange = { event ->
                entry.setName(event.value)
                ui.changed()
            }) {
                entry.constants.forEach { option(it.name, it.optionLabel, title = it.optionDescription.ifEmpty { null }) }
            }
        }
        is OptionsEntry<*> -> {
            multiSelect(values = entry.value.map { it.name }, className = "cfg-select", placeholder = "None", onChange = { names ->
                entry.setNames(names)
                ui.changed()
            }) {
                entry.constants.forEach { option(it.name, it.optionLabel, title = it.optionDescription.ifEmpty { null }) }
            }
        }
    }
}

@Suppress("UNCHECKED_CAST")
private fun NodeBuilder.number(entry: NumberEntry<*>, ui: Ui, refresh: () -> Unit) {
    val range = entry.range
    when (val value = entry.value) {
        is Int -> {
            val e = entry as NumberEntry<Int>
            val r = range as ClosedRange<Int>?
            if (r != null && e.slider) {
                slider(value = value, min = r.start, max = r.endInclusive, showValue = true, className = "cfg-slider",
                    onChange = { e.set(it); refresh() }, onChangeEnd = { ui.changed() })
            } else {
                numberInput(value = value, min = r?.start ?: Int.MIN_VALUE, max = r?.endInclusive ?: Int.MAX_VALUE,
                    className = "cfg-number", onChange = { e.set(it); ui.changed() })
            }
        }
        is Float, is Double -> {
            val min = range?.start?.toDouble()
            val max = range?.endInclusive?.toDouble()
            val step = if (min != null && max != null) niceStep(max - min) else 0.1
            fun set(v: Double) = when (value) {
                is Float -> (entry as NumberEntry<Float>).set(v.toFloat())
                else -> (entry as NumberEntry<Double>).set(v)
            }
            if (min != null && max != null && entry.slider) {
                slider(value = value.toFloat(), min = min.toFloat(), max = max.toFloat(), step = step.toFloat(), showValue = true,
                    format = { format(it.toDouble(), step) }, className = "cfg-slider",
                    onChange = { set(it.toDouble()); refresh() }, onChangeEnd = { ui.changed() })
            } else {
                numberInput(value = value.toDouble(), min = min ?: -Double.MAX_VALUE, max = max ?: Double.MAX_VALUE, step = step,
                    className = "cfg-number", onChange = { set(it); ui.changed() })
            }
        }
        else -> span(className = "cfg-unsupported") { +value.toString() }
    }
}

private fun niceStep(span: Double): Double {
    if (span <= 0) return 0.1
    val raw = span / 100
    val power = 10.0.pow(floor(log10(raw)))
    val factor = listOf(1.0, 2.0, 5.0, 10.0).first { it * power >= raw - 1e-12 }
    return BigDecimal.valueOf(factor * power).round(MathContext(1)).toDouble()
}

private fun format(value: Double, step: Double): String {
    val decimals = BigDecimal.valueOf(step).stripTrailingZeros().scale().coerceAtLeast(0)
    return BigDecimal.valueOf(value).setScale(decimals, RoundingMode.HALF_UP).toPlainString()
}

// One line of the field is one entry of the setting
private fun NodeBuilder.strings(entry: StringsEntry, ui: Ui, refresh: () -> Unit) {
    div(className = "cfg-strings") {
        textarea(className = "cfg-textarea", value = entry.value.joinToString("\n"), rows = 2, onInput = {
            entry.set(it.value.split("\n").toTypedArray())
            refresh()
        })
        div(className = "cfg-strings-actions") {
            button(className = "cfg-strings-action", title = "Edit in a bigger field", onClick = { ui.edit(entry) }) {
                img("sbo:ui/config/expand.svg", className = "cfg-strings-icon")
            }
            entry.template?.let { template ->
                button(className = "cfg-strings-action", title = "Insert the template", onClick = {
                    entry.set(template.split("\n").toTypedArray())
                    refresh()
                }) { img("sbo:ui/config/template.svg", className = "cfg-strings-icon") }
                button(className = "cfg-strings-action", title = "Reset to default", onClick = {
                    entry.reset()
                    refresh()
                }) { img("sbo:ui/config/reset.svg", className = "cfg-strings-icon") }
            }
        }
    }
}

/**
 * The props change with the key and its conflicts, GuiLib only draws the control again when they do.
 *
 * @property entry the key setting the control changes
 * @property value the key of [entry]
 * @property conflicts everything else bound to [value], see [KeybindEntry.conflicts]
 * @property locked true while a requirement of [entry] isn't met, the control is disabled then
 * @property changed called after [entry] got a new key
 */
private data class KeybindProps(
    val entry: KeybindEntry,
    val value: String,
    val conflicts: List<String>,
    val locked: Boolean,
    val changed: () -> Unit,
    val confirm: (ConfigEntry<*>, () -> Unit) -> Unit,
)

/** The key of a [KeybindEntry]: click it, then press a key or click it again with a mouse button. Escape unbinds. */
private val KeybindControl = component<KeybindProps>("ConfigKeybind") { (entry, value, conflicts, locked, changed, confirm) ->
    var listening by useState(false)
    // The click after binding the left button must not start listening again
    val boundByClick = useRef(false)

    fun bind(key: InputConstants.Key) {
        listening = false
        fun apply() {
            entry.set(key.name)
            changed()
        }
        // Only binding an unbound key asks, changing or unbinding it doesn't
        if (key != InputConstants.UNKNOWN && value == KeybindEntry.UNBOUND) confirm(entry, ::apply) else apply()
    }

    div(className = "cfg-keybind") {
        // Left of the key, so the keys of every row stay lined up
        val conflictText = if (conflicts.isEmpty()) null else "Also bound to: ${conflicts.joinToString(", ")}"
        if (conflictText != null) span(className = "cfg-keybind-conflict", title = conflictText) { +"⚠" }
        if (value != entry.default) {
            button(className = "cfg-strings-action", title = "Reset to default", disabled = locked, onClick = {
                listening = false
                entry.reset()
                changed()
            }) { img("sbo:ui/config/reset.svg", className = "cfg-strings-icon") }
        }
        val label = if (listening) "> Press a key <" else KeybindEntry.keyOf(value).displayName.string
        button(
            className = listOfNotNull("cfg-button cfg-keybind-button", "listening".takeIf { listening }, "conflict".takeIf { conflictText != null })
                .joinToString(" "),
            title = conflictText,
            disabled = locked,
            onClick = {
                if (boundByClick.current) boundByClick.current = false
                else listening = true
            },
            onMouseDown = { e ->
                if (listening) {
                    e.preventDefault()
                    e.stopPropagation()
                    boundByClick.current = e.button == 0
                    bind(InputConstants.Type.MOUSE.getOrCreate(minecraftButton(e.button)))
                }
            },
            onKeyDown = { e ->
                if (listening) {
                    // Also keeps Escape from going back
                    e.preventDefault()
                    e.stopPropagation()
                    bind(if (e.key == "Escape") InputConstants.UNKNOWN else InputConstants.Type.KEYSYM.getOrCreate(e.keyCode))
                }
            },
            onBlur = { listening = false },
        ) { +label }
    }
}

/** GuiLib's [domButton] (0 left, 1 middle, 2 right, like the DOM) as Minecraft's button number (GLFW, SDL from 26.3). */
private fun minecraftButton(domButton: Int): Int =
    //#if MC >= 26.3
    //$$ domButton + 1
    //#else
    when (domButton) {
        1 -> 2
        2 -> 1
        else -> domButton
    }
    //#endif

private data class EditorProps(val entry: StringsEntry, val close: () -> Unit)

// Covers the whole window, Escape or Done goes back
private val StringsEditor = component<EditorProps>("ConfigStringsEditor") { (entry, close) ->
    val refresh = useForceUpdate()
    useEscapeBack { close() }
    div(className = "cfg-editor") {
        div(className = "cfg-editor-header") {
            span(className = "cfg-editor-title") { +entry.name }
            button(className = "cfg-editor-done", onClick = { close() }) { +"Done" }
        }
        if (entry.description.isNotEmpty()) description(entry.description, "cfg-row-description")
        textarea(className = "cfg-editor-text", value = entry.value.joinToString("\n"), rows = 12, autoFocus = true, onInput = {
            entry.set(it.value.split("\n").toTypedArray())
            refresh()
        })
    }
}
