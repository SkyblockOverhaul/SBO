/*
 * Copyright 2026 Saotzuri and SkyblockOverhaul contributors
 * Licensed under the Apache License, Version 2.0
 * See LICENSE in the project root.
 */

package net.sbo.mod.config

import net.sbo.guilib.core.dom.component
import net.sbo.guilib.core.dsl.NodeBuilder
import net.sbo.guilib.core.dsl.button
import net.sbo.guilib.core.dsl.div
import net.sbo.guilib.core.dsl.input
import net.sbo.guilib.core.dsl.modal
import net.sbo.guilib.core.dsl.scroll
import net.sbo.guilib.core.dsl.span
import net.sbo.guilib.core.dsl.useClipboard
import java.nio.file.FileAlreadyExistsException
import java.util.Locale

/**
 * The props of [PresetsMenu].
 *
 * @property current the preset in use
 * @property onClose closes the menu
 * @property onSwitched gets the preset that is in use now after a load or a new preset
 * @property onRenamed gets the old and the new name of a renamed preset
 */
internal data class PresetsMenuProps(
    val config: Config,
    val current: String,
    val onClose: () -> Unit,
    val onSwitched: (String) -> Unit,
    val onRenamed: (String, String) -> Unit,
)

/** The page the presets menu shows. */
private sealed interface PresetPage {
    object Overview : PresetPage
    object New : PresetPage
    object Import : PresetPage

    /** What loading [name] changes, shown before it loads. */
    class Compare(val name: String, val changes: List<SettingChange>) : PresetPage
}

/**
 * The presets menu behind the Preset button in the top bar. A preset is a named copy of every setting. The one in
 * use gets every change. Loading another one first shows what it changes like a git diff.
 */
internal val PresetsMenu = component<PresetsMenuProps>("PresetsMenu") { (config, current, onClose, onSwitched, onRenamed) ->
    val clipboard = useClipboard()
    var page by useState<PresetPage>(PresetPage.Overview)
    var name by useState("")
    var code by useState("")
    var error by useState<String?>(null)
    var notice by useState<String?>(null)
    var renaming by useState<String?>(null)
    var deleting by useState<String?>(null)
    var listVersion by useState(0)
    val saved = useMemo(listVersion, current) { runCatching { config.savedConfigs() }.getOrDefault(emptyList()) }

    /** Back to the list with fresh fields. */
    fun toList(message: String? = null) {
        page = PresetPage.Overview
        name = ""
        code = ""
        error = null
        renaming = null
        deleting = null
        notice = message
        listVersion++
    }

    fun create() {
        val clean = name.trim()
        error = nameError(clean, saved) ?: runCatching { config.saveAs(clean) }.exceptionOrNull()?.let { "Could not save: ${it.message}" }
        if (error != null) return
        onSwitched(clean)
        toList("Created $clean. Your changes now go into it.")
    }

    fun importCode() {
        val clean = name.trim()
        error = nameError(clean, saved) ?: if (Config.decodeCode(code) == null) BAD_CODE else null
        if (error != null) return
        error = runCatching { config.importAs(clean, code.trim()) }.exceptionOrNull()?.let {
            if (it is FileAlreadyExistsException) "There already is a preset named $clean" else "Could not import: ${it.message}"
        }
        if (error == null) toList("Imported $clean. Load it to see what it changes.")
    }

    fun compare(preset: String) {
        config.save()
        runCatching { config.diffWithSaved(preset) }
            .onSuccess {
                page = PresetPage.Compare(preset, it)
                error = null
                notice = null
            }
            .onFailure { error = "Could not read $preset: ${it.message}" }
    }

    fun load(preset: String) {
        val failure = runCatching { config.loadSaved(preset) }.exceptionOrNull()
        if (failure != null) {
            error = "Could not load $preset: ${failure.message}"
            return
        }
        onSwitched(preset)
        onClose()
    }

    fun rename(from: String) {
        val clean = name.trim()
        if (clean != from) {
            error = nameError(clean, saved, from) ?: runCatching { config.renameSaved(from, clean) }.exceptionOrNull()?.let {
                if (it is FileAlreadyExistsException) "There already is a preset named $clean" else "Could not rename: ${it.message}"
            }
            if (error != null) return
            onRenamed(from, clean)
        }
        toList()
    }

    fun NodeBuilder.presetRow(preset: String) {
        val inUse = preset == current
        div(className = if (inUse) "cfg-preset-row in-use" else "cfg-preset-row", key = preset) {
            if (renaming == preset) {
                input(className = "cfg-preset-input", value = name, autoFocus = true, onInput = {
                    name = it.value
                    error = null
                }, onKeyDown = { if (it.key == "Enter") rename(preset) })
                button(className = "cfg-button cfg-preset-primary", onClick = { rename(preset) }) { +"Save" }
                button(className = "cfg-button", onClick = { toList() }) { +"Cancel" }
                return@div
            }
            span(className = "cfg-preset-name") { +preset }
            if (inUse) span(className = "cfg-preset-badge") { +"In use" }
            button(className = "cfg-preset-icon", title = "Rename $preset", onClick = {
                renaming = preset
                deleting = null
                name = preset
                error = null
            }) { +"Rename" }
            if (!inUse) {
                val sure = deleting == preset
                button(className = if (sure) "cfg-preset-icon danger" else "cfg-preset-icon", title = "Delete $preset for good", onClick = {
                    if (sure) {
                        val failure = runCatching { config.deleteSaved(preset) }.exceptionOrNull()
                        toList(if (failure == null) "Deleted $preset" else null)
                        error = failure?.let { "Could not delete $preset: ${it.message}" }
                    } else {
                        deleting = preset
                    }
                }) { +if (sure) "Sure?" else "Delete" }
                button(className = "cfg-button cfg-preset-load", title = "See what $preset changes, then load it", onClick = { compare(preset) }) { +"Load" }
            }
        }
    }

    fun NodeBuilder.messages() {
        error?.let { div(className = "cfg-preset-error") { +it } }
        notice?.let { div(className = "cfg-preset-notice") { +it } }
    }

    fun NodeBuilder.listPage() {
        div(className = "cfg-preset-title") { +"Presets" }
        div(className = "cfg-preset-text") {
            +"A preset is a full copy of your settings. The one in use saves every change you make. Load another one to switch."
        }
        scroll(className = "cfg-preset-list guilib-autohide") { saved.forEach { presetRow(it) } }
        messages()
        div(className = "cfg-preset-actions") {
            button(className = "cfg-button cfg-preset-primary", title = "Copy your current settings into a new preset", onClick = {
                page = PresetPage.New
                error = null
                notice = null
            }) { +"New Preset" }
            button(className = "cfg-button", title = "Add a preset from a code someone shared", onClick = {
                page = PresetPage.Import
                error = null
                notice = null
            }) { +"Import Code" }
            button(className = "cfg-button", title = "Copy a code of $current to share it", onClick = {
                error = runCatching { clipboard.set(config.exportCode()) }.exceptionOrNull()?.let { "Could not copy: ${it.message}" }
                notice = if (error == null) "Copied the code of $current. Others add it with Import Code." else null
            }) { +"Copy Code" }
        }
    }

    fun NodeBuilder.newPage() {
        div(className = "cfg-preset-title") { +"New Preset" }
        div(className = "cfg-preset-text") {
            +"Copies your current settings into a new preset and switches to it. $current keeps the settings it has now."
        }
        div(className = "cfg-preset-label") { +"Name" }
        input(className = "cfg-preset-input", value = name, placeholder = "e.g. Diana or Mining", autoFocus = true, onInput = {
            name = it.value
            error = null
        }, onKeyDown = { if (it.key == "Enter") create() })
        messages()
        div(className = "cfg-preset-footer") {
            button(className = "cfg-button", onClick = { toList() }) { +"Back" }
            button(className = "cfg-button cfg-preset-primary", onClick = { create() }) { +"Create" }
        }
    }

    fun NodeBuilder.importPage() {
        div(className = "cfg-preset-title") { +"Import Code" }
        div(className = "cfg-preset-text") {
            +"Adds a preset from a code made with Copy Code. Your settings stay the same until you load it."
        }
        div(className = "cfg-preset-label") { +"Name" }
        input(className = "cfg-preset-input", value = name, placeholder = "Name for the new preset", autoFocus = true, onInput = {
            name = it.value
            error = null
        }, onKeyDown = { if (it.key == "Enter") importCode() })
        div(className = "cfg-preset-label") { +"Code" }
        div(className = "cfg-preset-code") {
            input(className = "cfg-preset-input", value = code, placeholder = "SBO1:…", onInput = {
                code = it.value
                error = null
            }, onKeyDown = { if (it.key == "Enter") importCode() })
            button(className = "cfg-button", title = "Paste the code from your clipboard", onClick = {
                code = runCatching { clipboard.get() }.getOrDefault("").trim()
                error = null
            }) { +"Paste" }
        }
        when {
            code.isBlank() -> Unit
            Config.decodeCode(code) == null -> div(className = "cfg-preset-error") { +BAD_CODE }
            else -> div(className = "cfg-preset-valid") { +"Valid settings code" }
        }
        messages()
        div(className = "cfg-preset-footer") {
            button(className = "cfg-button", onClick = { toList() }) { +"Back" }
            button(className = "cfg-button cfg-preset-primary", onClick = { importCode() }) { +"Import" }
        }
    }

    fun NodeBuilder.comparePage(compare: PresetPage.Compare) {
        div(className = "cfg-preset-title") { +"Load ${compare.name}?" }
        val changes = compare.changes
        if (changes.isEmpty()) {
            div(className = "cfg-preset-text") { +"${compare.name} has the same settings as you have now." }
        } else {
            div(className = "cfg-preset-text") {
                +"${changes.size} ${if (changes.size == 1) "setting changes" else "settings change"}. "
                +"Red is what you have now. Green is what ${compare.name} has."
            }
            scroll(className = "cfg-diff guilib-autohide") {
                changes.groupBy { it.category }.forEach { (category, group) ->
                    div(className = "cfg-diff-category", key = "cat:${category.id}") { +category.name }
                    group.forEachIndexed { i, change -> diffRow(change, "${category.id}:$i") }
                }
            }
        }
        messages()
        div(className = "cfg-preset-footer") {
            button(className = "cfg-button", onClick = { toList() }) { +"Back" }
            button(className = "cfg-button cfg-preset-primary", onClick = { load(compare.name) }) { +"Load ${compare.name}" }
        }
    }

    modal(open = true, onClose = onClose, className = "cfg-presets") {
        when (val shown = page) {
            PresetPage.Overview -> listPage()
            PresetPage.New -> newPage()
            PresetPage.Import -> importPage()
            is PresetPage.Compare -> comparePage(shown)
        }
    }
}

/** One changed setting: its name, then the old value in red and the new one in green. */
private fun NodeBuilder.diffRow(change: SettingChange, key: String) {
    val element = change.element
    div(className = "cfg-diff-item", key = key) {
        div(className = "cfg-diff-name") { +if (element is Sub) "${element.title} (section)" else (element as ConfigEntry<*>).name }
        diffLine("removed", "-", element, change.from)
        diffLine("added", "+", element, change.to)
    }
}

private fun NodeBuilder.diffLine(kind: String, sign: String, element: ConfigElement, value: Any?) {
    div(className = "cfg-diff-line $kind") {
        span(className = "cfg-diff-sign") { +sign }
        if (element is ColorEntry && value is Int) span(className = "cfg-diff-swatch", style = "background: ${rgbHex(value)}") {}
        span(className = "cfg-diff-value") { +valueText(element, value) }
    }
}

/** How the settings screen would show [value] of [element], cut to one short line. */
private fun valueText(element: ConfigElement, value: Any?): String {
    val text = when {
        element is Sub -> onOff(value == true)
        element is KeybindEntry -> (value as? String)?.takeUnless { it == KeybindEntry.UNBOUND }
            ?.let { KeybindEntry.keyOf(it).displayName.string } ?: "Not bound"
        element is ChoiceEntry -> element.options().firstOrNull { it.id == value }?.label ?: value.toString()
        element is ColorEntry && value is Int -> colorText(value, element.allowAlpha)
        value is Boolean -> onOff(value)
        value is Enum<*> -> value.optionLabel
        value is Collection<*> -> value.filterIsInstance<Enum<*>>().joinToString { it.optionLabel }.ifEmpty { "None" }
        value is Array<*> -> value.joinToString(", ").ifEmpty { "Empty" }
        value is String -> value.ifEmpty { "Empty" }
        else -> value.toString()
    }
    return if (text.length > MAX_VALUE_TEXT) text.take(MAX_VALUE_TEXT - 1) + "…" else text
}

private fun onOff(on: Boolean) = if (on) "On" else "Off"

private fun rgbHex(argb: Int) = "#%06X".format(Locale.ROOT, argb and 0xFFFFFF)

private fun colorText(argb: Int, alpha: Boolean): String {
    val opacity = (argb ushr 24) * 100 / 255
    return if (alpha && opacity < 100) "${rgbHex(argb)} at $opacity%" else rgbHex(argb)
}

/** Why [name] cannot be the name of a new preset, null when it can. [renamed] is the preset that gets the name. */
private fun nameError(name: String, saved: List<String>, renamed: String? = null): String? = when {
    name.isEmpty() -> "Give the preset a name"
    name.length > MAX_PRESET_NAME -> "Names can have at most $MAX_PRESET_NAME characters"
    saved.any { it.equals(name, ignoreCase = true) && it != renamed } -> "There already is a preset named $name"
    else -> null
}

private const val BAD_CODE = "This is not an SBO settings code. Get one with Copy Code in this menu."
private const val MAX_PRESET_NAME = 48
private const val MAX_VALUE_TEXT = 60
