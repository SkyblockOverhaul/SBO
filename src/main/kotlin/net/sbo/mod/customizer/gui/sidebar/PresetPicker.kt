package net.sbo.mod.customizer.gui.sidebar

import net.sbo.mod.customizer.data.CustomizerPresets
import net.sbo.mod.customizer.data.CustomizerSettings
import net.sbo.mod.customizer.data.OwnCustomizerResponse
import net.sbo.mod.customizer.data.PresetClipboard
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.classNames
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.img
import net.sbo.weaveui.core.dsl.input
import net.sbo.weaveui.core.dsl.modal
import net.sbo.weaveui.core.dsl.select
import net.sbo.weaveui.core.dsl.useClipboard
import net.sbo.weaveui.core.dsl.useEscapeBack
import net.sbo.weaveui.core.dsl.useToast

internal data class PresetPickerProps(
    val book: CustomizerPresets,
    val account: OwnCustomizerResponse,
    val saving: Boolean,
    val commit: (CustomizerPresets) -> Boolean,
    val draft: CustomizerSettings,
    val replaceDraft: (CustomizerSettings) -> Unit,
)

private sealed interface PresetDialog {
    data class Switch(val number: Int) : PresetDialog
    data object Rename : PresetDialog
    data object Reset : PresetDialog
    data class Import(val settings: CustomizerSettings) : PresetDialog
}

internal val PresetPicker = component<PresetPickerProps>("CustomizerPresets") { (book, account, saving, commit, draft, replaceDraft) ->
    val clipboard = useClipboard()
    val toast = useToast()
    var dialog by useState<PresetDialog?>(null)
    var name by useState("")
    var source by useState(0)
    var menu by useState(false)
    val menuRef = useElementRef()
    useEscapeBack(menu) { menu = false }
    useDocumentEvent("mousedown") { if (menu && menuRef.current?.contains(it.target) != true) menu = false }
    val active = book.active
    val edited = active.settings?.let { it != draft } ?: (draft != CustomizerPresets.plain(account))
    fun label(number: Int): String {
        val slot = book.presets[number - 1]
        val label = if (slot.name == "Preset $number") slot.name else "#$number  ${slot.name}"
        val isDefault = slot.settings == null || slot.settings == CustomizerPresets.plain(account)
        return if (isDefault) "$label (unused)" else label
    }

    fun NodeBuilder.entry(label: String, enabled: Boolean = !saving, action: () -> Unit) {
        button(className = "cz-menu-entry", disabled = !enabled, onClick = { menu = false; action() }) { +label }
    }

    div(className = "cz-presets") {
        select(value = book.selectedPreset.toString(), disabled = saving, className = "cz-preset-select", onChange = {
            val number = it.value.toInt()
            if (number != book.selectedPreset) {
                source = 0
                if (!edited) {
                    if (book.presets[number - 1].settings == null) {
                        dialog = PresetDialog.Switch(number)
                    } else {
                        @Suppress("UNUSED_VARIABLE")
                        val committed = commit(book.select(number))
                    }
                } else dialog = PresetDialog.Switch(number)
            }
        }) {
            book.presets.indices.forEach { option((it + 1).toString(), label(it + 1)) }
        }
        div(className = "cz-menu-anchor", ref = menuRef) {
            button(className = classNames("cz-icon-button", "cz-on" to menu), title = "Preset options", onClick = { menu = !menu }) {
                img("sbo:ui/customizer/more.svg", className = "cz-icon")
            }
            if (menu) div(className = "cz-menu") {
                entry("Rename") { name = active.name; dialog = PresetDialog.Rename }
                entry("Import from Clipboard") {
                    try {
                        dialog = PresetDialog.Import(PresetClipboard.decode(clipboard.get(), account))
                    } catch (e: Exception) {
                        toast.error(e.message ?: "Could not read the clipboard.", title = "Import failed")
                    }
                }
                entry("Export to Clipboard", enabled = true) {
                    try {
                        clipboard.set(PresetClipboard.encode(draft))
                        toast.success("Copied ${active.name} to the clipboard.")
                    } catch (e: Exception) {
                        toast.error(e.message ?: "Could not write to the clipboard.", title = "Export failed")
                    }
                }
                entry("Restore Saved Preset", enabled = !saving && edited) { replaceDraft(book.effectiveSettings(book.selectedPreset, account)) }
                entry("Reset to Default Look") { dialog = PresetDialog.Reset }
            }
        }
    }
    val current = dialog
    modal(
        open = current != null,
        onClose = { dialog = null },
        className = "cz-modal",
        closeOnBackdropClick = current != PresetDialog.Rename,
    ) {
        div(className = "cz-modal-title") {
            +when (current) {
                is PresetDialog.Switch -> "Save preset before switching?"
                PresetDialog.Reset -> "Reset ${active.name}?"
                PresetDialog.Rename -> "Rename ${active.name}"
                is PresetDialog.Import -> "Replace ${active.name}?"
                null -> ""
            }
        }
        when (current) {
            is PresetDialog.Switch -> {
                div(className = "cz-modal-text") { +"Save changes to ${active.name} locally before switching?" }
                if (book.presets[current.number - 1].settings == null) {
                    div(className = "cz-modal-text") { +"Choose a starting look for this slot." }
                    select(value = source.toString(), onChange = { source = it.value.toInt() }) {
                        option("0", "Start with a clear preset")
                        book.presets.forEachIndexed { index, slot ->
                            if (slot.settings != null) option((index + 1).toString(), "Copy ${label(index + 1)}")
                        }
                    }
                }
            }
            PresetDialog.Reset -> div(className = "cz-modal-text") { +"Set every look setting of this preset back to the default, single letters too? Nothing changes until you save, Undo brings it back." }
            PresetDialog.Rename -> input(value = name, maxLength = CustomizerPresets.NAME_LIMIT, onInput = { name = it.value })
            is PresetDialog.Import -> div(className = "cz-modal-text") { +"Replace this slot's appearance with the preset from your clipboard?" }
            null -> Unit
        }
        div(className = "cz-modal-buttons") {
            button(onClick = { dialog = null }) { +"Cancel" }
            if (current is PresetDialog.Switch) {
                fun switch(base: CustomizerPresets) {
                    val slot = base.presets[current.number - 1]
                    val look = slot.settings ?: if (source == 0) CustomizerPresets.plain(account) else base.effectiveSettings(source, account)
                    val target = slot.copy(settings = look.takeUnless { it == CustomizerPresets.plain(account) })
                    if (commit(base.select(current.number, target))) dialog = null
                }
                if (edited) button(className = "cz-danger", onClick = {
                    val saved = book.select(book.selectedPreset, active.copy(settings = book.presets[book.selectedPreset - 1].settings))
                    val target = saved.presets[current.number - 1]
                    val look = target.settings ?: if (source == 0) CustomizerPresets.plain(account) else saved.effectiveSettings(source, account)
                    if (commit(saved.select(current.number, target.copy(settings = look.takeUnless { it == CustomizerPresets.plain(account) })))) dialog = null
                }) { +"Don't save" }
                button(className = "cz-primary", onClick = { switch(book.edit(draft)) }) { +"Save and switch" }
                return@div
            }
            button(
                className = "cz-primary",
                disabled = current == PresetDialog.Rename &&
                    (!CustomizerPresets.validName(name.trim()) || name.trim() == active.name),
                onClick = {
                when (current) {
                    PresetDialog.Rename -> if (!commit(book.select(book.selectedPreset, active.copy(name = name.trim())))) return@button
                    is PresetDialog.Import -> replaceDraft(current.settings)
                    PresetDialog.Reset -> replaceDraft(CustomizerPresets.plain(account))
                    else -> return@button
                }
                dialog = null
            }) {
                +when (current) {
                    PresetDialog.Reset -> "Reset"
                    PresetDialog.Rename -> "Rename"
                    else -> "Replace"
                }
            }
        }
    }
}
