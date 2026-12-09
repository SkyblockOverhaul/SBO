/*
 * Copyright 2026 Saotzuri and SkyblockOverhaul contributors
 * Licensed under the Apache License, Version 2.0
 * See LICENSE in the project root.
 */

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
import kotlin.math.roundToInt
import net.sbo.mod.guis.look.closeButton
import net.sbo.mod.guis.ScreenBack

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
        ScreenBack.open { GuiLib.open(app(config, title, onBack, whatsNew, start, query, focus, escapeBack), STYLES, title) }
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
    ) = LeftAt().let { left ->
        component(title) { App(AppProps(config, onBack, whatsNew?.takeIf { it.hits.isNotEmpty() }, page, query, focus, escapeBack, left)) }
    }
}

/**
 * Where the screen was left. Escape on a screen opened from the settings sets this screen again, see [ScreenBack],
 * and it renders new. It then opens on the page it was left on instead of its start page.
 */
private class LeftAt {
    var page: Category? = null
    var showNew = false
}

private class Ui(
    val changed: () -> Unit,
    val show: (Category, ConfigElement) -> Unit,
    /** Shows [ConfigElement] wherever it is, used by the requirement links. */
    val jump: (ConfigElement) -> Unit,
    /** Opens [StringsEntry] in the big editor. */
    val edit: (StringsEntry) -> Unit,
    /** Runs the action right away, or after the player accepted the [ConfigEntry.warning] when there is one. */
    val confirm: (ConfigEntry<*>, () -> Unit) -> Unit,
    /** Shows what [ConfigElement] does in the panel on the right while the mouse is on it. */
    val hover: (ConfigElement) -> Unit,
    /** The mouse left [ConfigElement]. The panel goes back to the picked one. */
    val unhover: (ConfigElement) -> Unit,
    /** Picks [ConfigElement] for the panel, or unpicks it when it is picked already. It stays until another one is picked. */
    val select: (ConfigElement) -> Unit,
    /** Empties the panel when nothing is hovered. */
    val unselect: () -> Unit,
    /** A switch was turned on. A feature with options then opens in the panel. */
    val turnedOn: (ConfigEntry<*>) -> Unit,
)

/** The setting in the panel and the page it was picked on. It only shows while that page is open. */
private class Pick(val view: Any?, val element: ConfigElement)

private class PendingWarning(val entry: ConfigEntry<*>, val accept: () -> Unit)

private val UiContext = createContext<Ui?>(null, "ConfigUi")

/**
 * @property startPage the category shown first, the first category when null
 * @property startQuery typed into the search when the screen opens
 * @property focus the setting scrolled to and marked when the screen opens
 * @property escapeBack Escape runs onBack instead of closing the screen
 * @property left the page it was left on, see [LeftAt]
 */
private data class AppProps(
    val config: Config,
    val onBack: (() -> Unit)?,
    val whatsNew: WhatsNew?,
    val startPage: Category?,
    val startQuery: String,
    val focus: ConfigElement? = null,
    val escapeBack: Boolean = false,
    val left: LeftAt = LeftAt(),
)

private val App = component<AppProps>("ConfigApp") { (config, onBack, whatsNew, startPage, startQuery, focus, escapeBack, left) ->
    val hasGeneral = config.elements.isNotEmpty()
    // No All Settings page, it opens on the first category
    val returned by useState(left.page != null)
    var page by useState(left.page ?: startPage ?: config.children.firstOrNull())
    // What's New is shown instead of the page while this is on
    var showNew by useState(if (returned) left.showNew else startPage == null && startQuery.isEmpty() && whatsNew?.openFirst == true)
    left.page = page
    left.showNew = showNew
    // The count only marks it as not looked at yet
    var newSeen by useState(whatsNew?.seen == true)
    var query by useState(if (returned) "" else startQuery)
    var target by useState<ConfigElement?>(null)
    var editing by useState<StringsEntry?>(null)
    var warning by useState<PendingWarning?>(null)
    var picked by useState<Pick?>(null)
    var hovered by useState<Pick?>(null)
    var savesOpen by useState(false)
    var configOpen by useState(false)
    var configName by useState(DataManager.sboData.configName)

    fun applyConfigName(name: String) {
        configName = name
        DataManager.sboData.configName = name
        DataManager.sboData.save()
    }
    val revision = useState(0)
    val body = useElementRef()
    useSboScale()
    useSboTheme("settings")

    val view: Any? = when {
        query.isNotBlank() -> SEARCH_VIEW
        showNew -> NEW_VIEW
        else -> page
    }
    val shown = (picked?.takeIf { it.view == view } ?: hovered?.takeIf { it.view == view })?.element

    fun show(category: Category, element: ConfigElement) {
        page = category
        showNew = false
        query = ""
        val root = (element as? ConfigEntry<*>)?.let { nesting(category).root(it) } ?: element
        target = root
        picked = Pick(category, root)
    }

    val ui = useMemo(view) {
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
            edit = { editing = it },
            confirm = { entry, action -> if (entry.warning == null) action() else warning = PendingWarning(entry, action) },
            hover = { if (hovered?.element !== it || hovered?.view != view) hovered = Pick(view, it) },
            unhover = { if (hovered?.element === it) hovered = null },
            select = { picked = if (picked?.element === it && picked?.view == view) null else Pick(view, it) },
            unselect = { picked = null },
            turnedOn = { entry ->
                val nesting = categoryOf(config, entry)?.let(::nesting)
                if (nesting != null && entry !in nesting.parent && nesting.children.containsKey(entry)) picked = Pick(view, entry)
            },
        )
    }
    val hits = useMemo(query, revision.value) { search(config, query) }
    val searching = query.isNotBlank()

    // Typing and dragging only save when the screen closes
    useEffect { onCleanup { config.save() } }
    useEscapeBack(searching) { query = "" }
    useEscapeBack(escapeBack && onBack != null && !searching) { onBack?.invoke() }
    useEffect { if (!returned) focus?.let(ui.jump) }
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
                button(className = "cfg-saves-button", title = "Load, save and share your settings", onClick = { savesOpen = true }) {
                    span(className = "cfg-saves-label") { +"Save:" }
                    span(className = "cfg-saves-name") { +configName }
                }
                closeButton("cfg-close") { GuiLib.close() }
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
                        var section = ""
                        config.children.forEach { category ->
                            if (category.section.isNotEmpty() && category.section != section) {
                                div(className = "cfg-section", key = "section:${category.section}") { +category.section }
                            }
                            section = category.section
                            val count = hits.count { it.path.getOrNull(1) === category }
                            categoryLink(category.id, category.name, page === category && !showNew && !searching, count, searching) {
                                page = category
                                showNew = false
                                query = ""
                            }
                        }
                    }
                }

                // A click on empty space unpins the panel, tiles and rows stop their clicks before they get here
                scroll(className = "cfg-body guilib-autohide", ref = body, onClick = { ui.unselect() }) {
                    when {
                        searching -> results(query, hits, revision.value)
                        showNew && whatsNew != null -> whatsNewPage(whatsNew, revision.value, ui)
                        page === RecommendedPage -> recommendedPage(config, revision.value, ui)
                        page === config -> {
                            h1(className = "cfg-page-title") { +"General" }
                            featureGroups(config, revision.value, target, picked?.element, ui)
                        }
                        else -> page?.let { categoryPage(it, revision.value, target, picked?.element, ui) }
                    }
                }

                aside(className = "cfg-details") {
                    scroll(className = "cfg-details-scroll guilib-autohide") { details(config, shown, revision.value, ui) }
                }
            }

            editing?.let { entry ->
                StringsEditor(EditorProps(entry) {
                    editing = null
                    ui.changed()
                })
            }

            modal(open = savesOpen, onClose = { savesOpen = false }, className = "cfg-saves") {
                SettingsPanel(SettingsPanelProps(config, configName, revision.value, onSwitched = { name ->
                    applyConfigName(name)
                    ui.changed()
                }, onManage = {
                    savesOpen = false
                    configOpen = true
                }))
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

private const val SEARCH_VIEW = "search"
private const val NEW_VIEW = "new"

private fun NodeBuilder.categoryPage(category: Category, revision: Int, target: ConfigElement?, picked: ConfigElement?, ui: Ui) {
    h1(className = "cfg-page-title") { +category.name }
    if (category.description.isNotEmpty()) description(category.description, "cfg-page-description")
    featureGroups(category, revision, target, picked, ui)
    category.children.forEach { child ->
        h2(className = "cfg-child-category", key = "child:${child.id}") { +child.name }
        featureGroups(child, revision, target, picked, ui)
    }
}

/** The settings of [category] split at every [Sub]. The first group holds what comes before the first sub. */
private fun groups(category: Category): List<List<ConfigElement>> {
    val groups = mutableListOf<MutableList<ConfigElement>>()
    for (element in category.elements) {
        if (element is Sub || groups.isEmpty()) groups.add(mutableListOf())
        groups.last().add(element)
    }
    return groups
}

/**
 * Which setting sits under which in a category. A setting sits under the nearest setting before it in its group
 * that one of its requirements names. Those are its options. They only show in the panel of the setting they sit under.
 */
private class Nesting(category: Category) {
    val parent: Map<ConfigEntry<*>, ConfigElement>
    val children: Map<ConfigElement, List<ConfigEntry<*>>>

    init {
        val parents = LinkedHashMap<ConfigEntry<*>, ConfigElement>()
        for (group in groups(category)) {
            val panels = group.filterIsInstance<Button>().filter { it.panel }.associateBy { it.title }
            val entries = group.filterIsInstance<ConfigEntry<*>>()
            entries.forEachIndexed { i, entry ->
                val parent = entry.under?.let(panels::get) ?: entries.subList(0, i).lastOrNull { needs(entry, it) }
                parent?.let { parents[entry] = it }
            }
        }
        parent = parents
        children = parents.entries.groupBy({ it.value }, { it.key })
    }

    /** The feature on the page that [entry] is an option of, [entry] itself when it is on the page. */
    fun root(entry: ConfigEntry<*>): ConfigElement =
        generateSequence<ConfigElement>(entry) { (it as? ConfigEntry<*>)?.let(parent::get) }.last()

    /** Every option under [element] with how deep it sits, 1 for its own options. */
    fun options(element: ConfigElement, depth: Int = 1): List<Pair<ConfigEntry<*>, Int>> =
        children[element].orEmpty().flatMap { listOf(it to depth) + options(it, depth + 1) }

    private fun needs(entry: ConfigEntry<*>, other: ConfigEntry<*>) =
        entry.requirements.any { requirement -> requirement.conditions.any { it.entry === other } }
}

private val nestings = HashMap<Category, Nesting>()

/** Built once per category. The settings never change while the game runs. */
private fun nesting(category: Category) = nestings.getOrPut(category) { Nesting(category) }

/** Every group as a title and a grid of its features. Their options are not in the grid, they are in the panel. */
private fun NodeBuilder.featureGroups(category: Category, revision: Int, target: ConfigElement?, picked: ConfigElement?, ui: Ui) {
    val nesting = nesting(category)
    groups(category).forEachIndexed { g, group ->
        val sub = group.first() as? Sub
        if (sub != null && !sub.condition()) return@forEachIndexed
        val features = group.filter {
            when (it) {
                is Sub -> false
                is Button -> it.condition()
                is ConfigEntry<*> -> it !in nesting.parent
            }
        }
        if (features.isEmpty() && sub?.toggleable != true) return@forEachIndexed
        div(className = "cfg-group", key = "${category.id}:group:$g") {
            if (sub != null) SubHeader(SubHeaderProps(sub, sub.enabled, ui), key = "${category.id}:sub:$g")
            if (sub?.toggleable == true && !sub.enabled) return@div
            div(className = "cfg-grid") {
                packed(features).forEach { feature ->
                    val options = nesting.options(feature).map { it.first }
                    val disabled = options.count { switchable(it) && !isOn(it) }
                    Tile(TileProps(feature, revision, feature === target, feature === picked, options.size, disabled), key = "${category.id}:tile:${System.identityHashCode(feature)}")
                }
            }
        }
    }
}

/** Sliders, text and lists need the room of both grid columns. */
private fun isWide(element: ConfigElement) = element is ConfigEntry<*> && element !is BooleanEntry && element !is ColorEntry

/**
 * [features] in their order, except that a wide one waits while a row holds only one narrow one.
 * The next narrow one fills that row first, so the grid has no gaps.
 */
private fun packed(features: List<ConfigElement>): List<ConfigElement> {
    val out = mutableListOf<ConfigElement>()
    val waiting = mutableListOf<ConfigElement>()
    var rowOpen = false
    for (feature in features) {
        when {
            !isWide(feature) -> {
                out.add(feature)
                rowOpen = !rowOpen
                if (!rowOpen) {
                    out.addAll(waiting)
                    waiting.clear()
                }
            }
            rowOpen -> waiting.add(feature)
            else -> out.add(feature)
        }
    }
    out.addAll(waiting)
    return out
}

// enabled is part of the props so the header redraws when the sub is switched
private data class SubHeaderProps(val sub: Sub, val enabled: Boolean, val ui: Ui)

// A sub without a title only separates, there is nothing to click or switch
private val SubHeader = component<SubHeaderProps>("ConfigSub") { (sub, enabled, ui) ->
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

/**
 * @property options how many options sit under it, they open in the panel
 * @property picked shown in the panel right now
 */
/** @property disabled how many of its options are switches that are off */
private data class TileProps(
    val element: ConfigElement,
    val revision: Int,
    val highlighted: Boolean,
    val picked: Boolean,
    val options: Int,
    val disabled: Int,
)

/** A feature on a category page: its name and its control. A click opens it in the panel with its options. */
private val Tile = component<TileProps>("ConfigTile") { (element, _, highlighted, picked, options, disabled) ->
    val refresh = useForceUpdate()
    val ui = useContext(UiContext) ?: return@component
    val locked = element is ConfigEntry<*> && !element.requirementsMet(ignoreMasterToggle = true)
    val wide = isWide(element)
    val off = element is ConfigEntry<*> && switchable(element) && !isOn(element)
    val classes = listOfNotNull(
        "cfg-tile",
        "off".takeIf { off },
        "picked".takeIf { picked },
        "highlighted".takeIf { highlighted },
        "locked".takeIf { locked },
        "wide".takeIf { wide },
    ).joinToString(" ")
    div(
        className = classes,
        id = rowId(element),
        onClick = { e ->
            e.stopPropagation()
            ui.select(element)
        },
        onMouseEnter = { ui.hover(element) },
        onMouseLeave = { ui.unhover(element) },
    ) {
        val recommendedOff = off && element.recommended
        div(className = "cfg-tile-text") {
            div(className = "cfg-tile-name") { +rowName(element) }
            if (options > 0 || recommendedOff) {
                div(className = "cfg-tile-options") {
                    if (recommendedOff) span(className = "cfg-tile-recommended", title = "We recommend turning this on") { +"Recommended" }
                    if (recommendedOff && options > 0) +" · "
                    if (options > 0) +if (options == 1) "1 option" else "$options options"
                    if (disabled > 0 && !off) +" · $disabled disabled"
                }
            }
        }
        if (element !is Button || !element.panel) {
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
            val nesting = nesting(category)
            val found = group.mapTo(HashSet()) { it.element }
            fun parentOf(hit: SearchHit) = (hit.element as? ConfigEntry<*>)?.let { nesting.parent[it] }
            fun NodeBuilder.hitRow(hit: SearchHit, depth: Int) {
                Row(RowProps(hit.element, revision, false, hit, depth = depth), key = "hit:${category.id}:${System.identityHashCode(hit.element)}")
                group.filter { parentOf(it) === hit.element }.forEach { hitRow(it, depth + 1) }
            }
            // An option sits under its feature when that was found too, otherwise on its own
            group.filter { parentOf(it)?.let { parent -> parent !in found } ?: true }.forEach { hitRow(it, 0) }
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
 * @property depth how deep it sits under the feature in the panel
 * @property inPanel an option in the panel. Hovering or clicking it keeps the panel as it is. Text, text lists and
 *   dropdowns are too wide there next to their name, so they go below it.
 * @property showNeeds shows what it needs while it is locked
 * @property lastBranch the last option under its setting in the panel, its tree line ends at it
 */
private data class RowProps(
    val element: ConfigElement,
    val revision: Int,
    val highlighted: Boolean,
    val hit: SearchHit? = null,
    val depth: Int = 0,
    val inPanel: Boolean = false,
    val showNeeds: Boolean = true,
    val lastBranch: Boolean = false,
)

private val Row = component<RowProps>("ConfigRow") { (element, _, highlighted, hit, depth, inPanel, showNeeds, lastBranch) ->
    val refresh = useForceUpdate()
    val ui = useContext(UiContext) ?: return@component

    // Locked while a setting from depends(...) is off
    val locked = element is ConfigEntry<*> && !element.requirementsMet(ignoreMasterToggle = true)
    val off = element is ConfigEntry<*> && switchable(element) && !isOn(element)
    val classes = listOfNotNull(
        "cfg-row",
        "highlighted".takeIf { highlighted },
        "locked".takeIf { locked },
        "option".takeIf { inPanel },
        "nested".takeIf { inPanel && depth > 0 },
        "last".takeIf { inPanel && depth > 0 && lastBranch },
        "stacked".takeIf { inPanel && isWide(element) && element !is NumberEntry<*> },
        "option-hit".takeIf { hit != null && element is ConfigEntry<*> && element in nesting(hit.category).parent },
        "off".takeIf { off },
        "switch".takeIf { element is BooleanEntry },
    ).joinToString(" ")
    div(
        className = classes,
        id = if (inPanel) null else rowId(element),
        style = if (depth > 0) "margin-left: ${depth * OPTION_INDENT}px" else null,
        onClick = if (inPanel) null else { e ->
            e.stopPropagation()
            ui.select(element)
        },
        onMouseEnter = if (inPanel) null else { _ -> ui.hover(element) },
        onMouseLeave = if (inPanel) null else { _ -> ui.unhover(element) },
    ) {
        val tip = rowDescription(element).takeIf { inPanel && it.isNotEmpty() }
        div(className = "cfg-row-text", title = tip) {
            div(className = "cfg-row-name") { +rowName(element) }
            if (off && element.recommended) {
                div(className = "cfg-row-recommended", title = "We recommend turning this on") { +"Recommended" }
            }
            if (hit != null) {
                val place = listOfNotNull(placeName(hit.path), hit.sub?.title?.takeIf { it.isNotEmpty() }).joinToString(" › ")
                // The setting is hidden on the page while its sub is off, so that jumps to the sub instead
                val offSub = hit.sub?.takeIf { !it.enabled }
                // An option is only on its feature's panel, the link opens that
                val optionOf = (element as? ConfigEntry<*>)?.let { nesting(hit.category).parent[it] }
                val title = if (optionOf != null) "Show it in the options of ${rowName(optionOf)}" else "Show it in its category"
                span(className = "cfg-row-place", title = title, onClick = { ui.show(hit.category, offSub ?: element) }) {
                    if (optionOf != null) span(className = "cfg-row-option-of") { +"Option of ${rowName(optionOf)} · " }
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
            if (locked && showNeeds) needs(element, ui)
        }
        div(className = "cfg-row-control", onClick = { e -> e.stopPropagation() }) {
            when (element) {
                is Button -> if (!element.panel) {
                    button(className = "cfg-button", onClick = {
                        element.onClick()
                        ui.changed()
                    }) { +(element.text ?: "Open") }
                }
                is ConfigEntry<*> -> control(element, ui, refresh, locked)
                is Sub -> {}
            }
        }
    }
}

private const val OPTION_INDENT = 8

/**
 * The panel on the right: where the setting is, its switch, what it does and what it needs.
 * Below that its options and a reset for it and its options.
 */
private fun NodeBuilder.details(config: Config, element: ConfigElement?, revision: Int, ui: Ui) {
    if (element == null) {
        div(className = "cfg-details-empty") { +"Click a setting to see what it does and change its options." }
        return
    }
    val category = categoryOf(config, element)
    val entry = element as? ConfigEntry<*>
    val nesting = category?.let(::nesting)
    val options = nesting?.options(element).orEmpty()
    div(className = "cfg-details-card") {
        val place = listOfNotNull(
            category?.let { if (it === config) "General" else it.name },
            entry?.sub?.title?.takeIf { it.isNotEmpty() },
        ).joinToString(" › ")
        if (place.isNotEmpty()) div(className = "cfg-details-path") { +place }
        div(className = "cfg-details-head") {
            div(className = "cfg-details-name") { +rowName(element) }
            if (element is BooleanEntry) {
                div(className = "cfg-row-control") { control(element, ui, {}, !element.requirementsMet(ignoreMasterToggle = true)) }
            }
        }
        if (entry?.recommended == true || entry?.warning != null) {
            div(className = "cfg-details-tags") {
                if (entry.recommended) span(className = "cfg-tag recommended") { +"Recommended" }
                if (entry.warning != null) span(className = "cfg-tag risk") { +"Use at your own risk" }
            }
        }
        val text = rowDescription(element)
        if (text.isNotEmpty()) description(text, "cfg-details-text")
        entry?.caution?.let { caution ->
            div(className = "cfg-row-caution") {
                img(src = "sbo:ui/config/caution.svg", className = "cfg-row-caution-icon")
                span { +caution }
            }
        }
        if (entry != null && entry.requirements.isNotEmpty()) needs(entry, ui)
        if (options.isNotEmpty()) {
            div(className = "cfg-details-divider")
            val waiting = entry != null && switchable(entry) && !isOn(entry) && options.any { !it.first.requirementsMet(ignoreMasterToggle = true) }
            if (waiting) div(className = "cfg-details-note") { +"Turn it on to change these." }
            div(className = "cfg-options") {
                options.forEachIndexed { i, (option, depth) ->
                    val showNeeds = needsMoreThan(option, nesting?.parent?.get(option))
                    val last = options.drop(i + 1).takeWhile { it.second >= depth }.none { it.second == depth }
                    Row(RowProps(option, revision, false, depth = depth - 1, inPanel = true, showNeeds = showNeeds, lastBranch = last), key = "option:${option.id}")
                }
            }
        }
        div(className = "cfg-details-footer") {
            entry?.since?.let { span(className = "cfg-details-since") { +"Added in $it" } }
            if (entry != null || options.isNotEmpty()) {
                button(className = "cfg-button cfg-details-reset", title = "Set it and its options back to their defaults", onClick = {
                    (listOfNotNull(entry) + options.map { it.first }).forEach { it.reset() }
                    ui.changed()
                }) { +"Reset" }
            }
        }
    }
}

/**
 * Whether [option] needs something else than [parent] it sits under in the panel. Its tree line already shows that
 * it needs [parent], so only other requirements are worth a Needs line.
 */
private fun needsMoreThan(option: ConfigEntry<*>, parent: ConfigElement?): Boolean =
    option.requirements.any { requirement -> !requirement.isMet(ignoreMasterToggle = true) && requirement.conditions.none { it.entry === parent } }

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
                if (on) ui.turnedOn(entry)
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
/**
 * @property text the value as the slider shows it
 * @property set gets a typed value. It still has to be kept in the range.
 */
private data class SliderValueProps(val text: String, val set: (Double) -> Unit)

/**
 * The value next to a slider. A click turns it into a field to type an exact value.
 * Enter or clicking elsewhere sets it. Escape keeps the old value. Text that is no number is ignored.
 */
private val SliderValue = component<SliderValueProps>("ConfigSliderValue") { (text, set) ->
    var editing by useState(false)
    var draft by useState(text)
    if (!editing) {
        span(className = "cfg-slider-value", title = "Click to type a value", onClick = { e ->
            e.stopPropagation()
            draft = text
            editing = true
        }) { +text }
        return@component
    }
    fun commit() {
        draft.trim().replace(',', '.').toDoubleOrNull()?.let(set)
        editing = false
    }
    input(
        className = "cfg-slider-input",
        value = draft,
        autoFocus = true,
        onInput = { draft = it.value },
        onKeyDown = { e ->
            when (e.key) {
                "Enter" -> commit()
                "Escape" -> editing = false
            }
        },
        onBlur = { if (editing) commit() },
    )
}

/** Number fields ignore the mouse wheel. Scrolling the page over one would change its value. */
private fun NodeBuilder.number(entry: NumberEntry<*>, ui: Ui, refresh: () -> Unit) {
    val min = entry.range?.start?.toDouble()
    val max = entry.range?.endInclusive?.toDouble()
    when (val value = entry.value) {
        is Int -> {
            val low = min?.toInt()
            val high = max?.toInt()
            if (low != null && high != null && entry.slider) {
                div(className = "cfg-slider-field") {
                    slider(value = value, min = low, max = high, className = "cfg-slider",
                        onChange = { entry.setNumber(it); refresh() }, onChangeEnd = { ui.changed() })
                    SliderValue(SliderValueProps(value.toString()) { typed ->
                        entry.setNumber(typed.roundToInt().coerceIn(low, high))
                        ui.changed()
                    })
                }
            } else {
                numberInput(value = value, min = low ?: Int.MIN_VALUE, max = high ?: Int.MAX_VALUE,
                    className = "cfg-number", wheel = false, onChange = { entry.setNumber(it); ui.changed() })
            }
        }
        is Float, is Double -> {
            val step = if (min != null && max != null) niceStep(max - min) else 0.1
            fun set(v: Double) = entry.setNumber(v)
            if (min != null && max != null && entry.slider) {
                div(className = "cfg-slider-field") {
                    slider(value = value.toFloat(), min = min.toFloat(), max = max.toFloat(), step = step.toFloat(), className = "cfg-slider",
                        onChange = { set(it.toDouble()); refresh() }, onChangeEnd = { ui.changed() })
                    SliderValue(SliderValueProps(format(value.toDouble(), step)) { typed ->
                        set(typed.coerceIn(min, max))
                        ui.changed()
                    })
                }
            } else {
                numberInput(value = value.toDouble(), min = min ?: -Double.MAX_VALUE, max = max ?: Double.MAX_VALUE, step = step,
                    className = "cfg-number", wheel = false, onChange = { set(it); ui.changed() })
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
