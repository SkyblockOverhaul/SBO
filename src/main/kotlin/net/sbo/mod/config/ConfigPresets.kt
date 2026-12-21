/*
 * Copyright 2026 Saotzuri and SkyblockOverhaul contributors
 * Licensed under the Apache License, Version 2.0
 * See LICENSE in the project root.
 */

package net.sbo.mod.config

import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.checkbox
import net.sbo.weaveui.core.dsl.details
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.input
import net.sbo.weaveui.core.dsl.modal
import net.sbo.weaveui.core.dsl.scroll
import net.sbo.weaveui.core.dsl.segmented
import net.sbo.weaveui.core.dsl.span
import net.sbo.weaveui.core.dsl.useClipboard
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

/** A status line under the list. Every message is a new object, so the same text again restarts its timer. */
private class Notice(val text: String)

/** The page the presets menu shows. */
private sealed interface PresetPage {
    object Overview : PresetPage
    object New : PresetPage
    object Import : PresetPage
    object Share : PresetPage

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
    var notice by useState<Notice?>(null)
    var renaming by useState<String?>(null)
    var deleting by useState<String?>(null)
    var listVersion by useState(0)
    var skipped by useState(emptySet<SettingChange>())
    var sharing by useState(emptySet<String>())
    var opened by useState(emptySet<String>())
    useEffect(notice) {
        if (notice != null) setTimeout(NOTICE_MS) { notice = null }
    }
    val saved = useMemo(listVersion, current) { runCatching { config.savedConfigs() }.getOrDefault(emptyList()) }
    val full = saved.size >= MAX_PRESETS
    val parts = useMemo(config) { config.parts() }

    /** Back to the list with fresh fields. */
    fun toList(message: String? = null) {
        page = PresetPage.Overview
        name = ""
        code = ""
        error = null
        renaming = null
        deleting = null
        notice = message?.let(::Notice)
        listVersion++
    }

    fun create() {
        val clean = name.trim()
        error = (if (full) FULL else null) ?: nameError(clean, saved) ?: runCatching { config.saveAs(clean) }.exceptionOrNull()?.let { "Could not save: ${it.message}" }
        if (error != null) return
        onSwitched(clean)
        toList("Created $clean. Your changes now go into it.")
    }

    fun compare(preset: String) {
        config.save()
        runCatching { config.diffWithSaved(preset) }
            .onSuccess {
                page = PresetPage.Compare(preset, it)
                skipped = emptySet()
                error = null
                notice = null
            }
            .onFailure { error = "Could not read $preset: ${it.message}" }
    }

    fun importCode() {
        val clean = name.trim()
        error = (if (full) FULL else null) ?: nameError(clean, saved) ?: if (config.decodeCode(code) == null) BAD_CODE else null
        if (error != null) return
        error = runCatching { config.importAs(clean, code.trim()) }.exceptionOrNull()?.let {
            if (it is FileAlreadyExistsException) "There already is a preset named $clean" else "Could not import: ${it.message}"
        }
        if (error != null) return
        listVersion++
        val same = runCatching { config.diffWithSaved(clean).isEmpty() }.getOrDefault(false)
        if (same) toList("Imported $clean. It has the same settings as you have now.") else compare(clean)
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

    fun applyPicked(taken: List<SettingChange>) {
        val failure = runCatching { config.apply(taken) }.exceptionOrNull()
        if (failure != null) {
            error = "Could not change the settings: ${failure.message}"
            return
        }
        onSwitched(current)
        onClose()
    }

    fun copyCode() {
        val picked = parts.filter { it.key in sharing }
        error = when {
            picked.isEmpty() -> "Tick at least one part"
            else -> runCatching { clipboard.set(config.exportCode(picked.takeIf { it.size < parts.size })) }.exceptionOrNull()?.let { "Could not copy: ${it.message}" }
        }
        val what = when {
            picked.size == parts.size -> current
            picked.size == 1 -> "1 part of $current"
            else -> "${picked.size} parts of $current"
        }
        if (error == null) toList("Copied the code of $what. Others add it with Import Code.")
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
        notice?.let { div(className = "cfg-preset-notice") { +it.text } }
    }

    fun NodeBuilder.listPage() {
        div(className = "cfg-preset-title") { +"Presets" }
        div(className = "cfg-preset-text") {
            +"A preset is a full copy of your settings. The one in use saves every change you make. Load another one to switch."
        }
        scroll(className = "cfg-preset-list weaveui-autohide") { saved.forEach { presetRow(it) } }
        if (full) div(className = "cfg-preset-text") { +FULL }
        messages()
        div(className = "cfg-preset-actions") {
            button(className = "cfg-button cfg-preset-primary", disabled = full, title = "Copy your current settings into a new preset", onClick = {
                page = PresetPage.New
                error = null
                notice = null
            }) { +"New Preset" }
            button(className = "cfg-button", disabled = full, title = "Add a preset from a code someone shared", onClick = {
                page = PresetPage.Import
                opened = emptySet()
                error = null
                notice = null
            }) { +"Import Code" }
            button(className = "cfg-button", title = "Pick what of $current to share and copy its code", onClick = {
                page = PresetPage.Share
                sharing = parts.filter { part -> topOf(config, part).sharedByDefault && part.sub?.sharedByDefault != false }.mapTo(HashSet()) { it.key }
                opened = emptySet()
                error = null
                notice = null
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

    /** Ticks for [available] by sidebar category. Pick opens the sections of a category. */
    fun NodeBuilder.partsTree(available: List<SettingsPart>, picked: Set<String>, onPick: (Set<String>) -> Unit) {
        div(className = "cfg-preset-bulk") {
            span(className = "cfg-preset-count") { +"${available.count { it.key in picked }} of ${available.size} parts" }
            button(className = "cfg-preset-icon", onClick = { onPick(available.mapTo(HashSet()) { it.key }) }) { +"All" }
            button(className = "cfg-preset-icon", onClick = { onPick(emptySet()) }) { +"None" }
        }
        scroll(className = "cfg-share weaveui-autohide") {
            (listOf<Category>(config) + config.children).forEach { top ->
                val own = available.filter { topOf(config, it) === top }
                if (own.isEmpty()) return@forEach
                val count = own.count { it.key in picked }
                val open = top.id in opened
                div(className = "cfg-share-category", key = "top:${top.id}") {
                    checkbox(checked = count == own.size, label = if (top === config) "General" else top.name, onChange = {
                        val keys = own.map { it.key }.toSet()
                        onPick(if (count == own.size) picked - keys else picked + keys)
                    })
                    if (own.size > 1) {
                        span(className = "cfg-share-count") { +"$count/${own.size}" }
                        button(className = "cfg-preset-icon", onClick = { opened = if (open) opened - top.id else opened + top.id }) {
                            +if (open) "Hide" else "Pick"
                        }
                    }
                }
                if (open && own.size > 1) {
                    own.forEach { part ->
                        val label = if (part.category === top) part.sub?.title ?: "Other settings" else config.partName(part)
                        div(className = "cfg-share-part", key = part.key) {
                            checkbox(checked = part.key in picked, label = label, onChange = {
                                onPick(if (part.key in picked) picked - part.key else picked + part.key)
                            })
                        }
                    }
                }
            }
        }
    }

    fun NodeBuilder.importPage() {
        div(className = "cfg-preset-title") { +"Import Code" }
        div(className = "cfg-preset-text") { +"Paste a code from Copy Code. Before loading it you pick what to take." }
        input(className = "cfg-preset-input", value = name, placeholder = "Name for the new preset", autoFocus = true, onInput = {
            name = it.value
            error = null
        }, onKeyDown = { if (it.key == "Enter") importCode() })
        div(className = "cfg-preset-code") {
            input(className = "cfg-preset-input", value = code, placeholder = "SBO2:…", onInput = {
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
            config.decodeCode(code) == null -> div(className = "cfg-preset-error") { +BAD_CODE }
            else -> div(className = "cfg-preset-valid") { +"Valid settings code" }
        }
        messages()
        div(className = "cfg-preset-footer") {
            button(className = "cfg-button", onClick = { toList() }) { +"Back" }
            button(className = "cfg-button cfg-preset-primary", onClick = { importCode() }) { +"Import" }
        }
    }

    fun NodeBuilder.comparePage(compare: PresetPage.Compare) {
        val changes = compare.changes
        val taken = changes.filter { it !in skipped }
        div(className = "cfg-preset-title") { +"Load ${compare.name}?" }
        if (changes.isEmpty()) {
            div(className = "cfg-preset-text") { +"${compare.name} has the same settings as you have now." }
        } else {
            div(className = "cfg-preset-text") { +"Pick per setting which value you want to keep." }
            div(className = "cfg-preset-bulk") {
                span(className = "cfg-diff-count") { +"${changes.size} ${if (changes.size == 1) "difference" else "differences"}" }
            }
            scroll(className = "cfg-diff weaveui-autohide") {
                changes.groupBy { it.category }.forEach { (category, group) ->
                    val fromPreset = group.count { it !in skipped }
                    details(
                        summary = {
                            span(className = "cfg-diff-area-title") { +if (category === config) "General" else category.name }
                            span(className = "cfg-diff-area-count") { +"${group.size}" }
                            div(className = "cfg-diff-spacer")
                            if (fromPreset > 0) span(className = "cfg-diff-area-taken") { +"$fromPreset from ${compare.name}" }
                        },
                        defaultOpen = true,
                        className = "cfg-diff-area",
                        key = "cat:${category.id}",
                    ) {
                        div(className = "cfg-diff-field cfg-diff-columns") {
                            span { +"Setting" }
                            div(className = "cfg-diff-pick-head") {
                                span { +"Now" }
                                span { +compare.name }
                            }
                        }
                        group.forEachIndexed { i, change ->
                            val element = change.element
                            val label = if (element is Sub) "${element.title} (section)" else (element as ConfigEntry<*>).name
                            div(className = "cfg-diff-field", key = "${category.id}:$i") {
                                span(className = "cfg-diff-label", title = label) { +label }
                                segmented(value = if (change in skipped) NOW else PRESET, onChange = {
                                    skipped = if (it == NOW) skipped + change else skipped - change
                                }, className = "cfg-diff-pick") {
                                    option(NOW, valueText(element, change.from), title = "Now")
                                    option(PRESET, valueText(element, change.to), title = compare.name)
                                }
                            }
                        }
                    }
                }
            }
        }
        messages()
        div(className = "cfg-preset-footer") {
            button(className = "cfg-button", onClick = { toList() }) { +"Back" }
            if (changes.isNotEmpty()) {
                button(className = "cfg-button", title = "Keep every value you have now", onClick = { skipped = changes.toSet() }) { +"All now" }
                button(className = "cfg-button", title = "Take every value of ${compare.name}", onClick = { skipped = emptySet() }) { +"All from ${compare.name}" }
            }
            div(className = "cfg-diff-spacer")
            when {
                taken.size == changes.size -> button(className = "cfg-button cfg-preset-primary", title = "Switch to ${compare.name}", onClick = { load(compare.name) }) { +"Load ${compare.name}" }
                else -> button(
                    className = "cfg-button cfg-preset-primary",
                    disabled = taken.isEmpty(),
                    title = "Change only the picked settings and stay on $current",
                    onClick = { applyPicked(taken) },
                ) { +"Apply ${taken.size} to $current" }
            }
        }
    }

    fun NodeBuilder.sharePage() {
        div(className = "cfg-preset-title") { +"Copy Code" }
        div(className = "cfg-preset-text") { +"Pick what of $current goes into the code. Others only get these parts." }
        partsTree(parts, sharing) { sharing = it }
        messages()
        div(className = "cfg-preset-footer") {
            button(className = "cfg-button", onClick = { toList() }) { +"Back" }
            button(className = "cfg-button cfg-preset-primary", disabled = sharing.isEmpty(), onClick = { copyCode() }) { +"Copy Code" }
        }
    }

    modal(open = true, onClose = onClose, className = if (page is PresetPage.Compare) "cfg-presets wide" else "cfg-presets") {
        when (val shown = page) {
            PresetPage.Overview -> listPage()
            PresetPage.New -> newPage()
            PresetPage.Import -> importPage()
            PresetPage.Share -> sharePage()
            is PresetPage.Compare -> comparePage(shown)
        }
    }
}

/** The category in the settings sidebar that [part] sits in. */
private fun topOf(config: Config, part: SettingsPart): Category =
    part.path.firstOrNull()?.let { id -> config.children.firstOrNull { it.id == id } } ?: config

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

private const val NOW = "now"
private const val PRESET = "preset"
private const val MAX_PRESETS = 5
private const val FULL = "You have $MAX_PRESETS presets, the most there can be. Delete one to add another."
private const val BAD_CODE = "This is not an SBO settings code. Get one with Copy Code in this menu."
private const val MAX_PRESET_NAME = 48
private const val MAX_VALUE_TEXT = 60
private const val NOTICE_MS = 5000L
