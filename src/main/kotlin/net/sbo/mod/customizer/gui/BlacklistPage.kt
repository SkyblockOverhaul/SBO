package net.sbo.mod.customizer.gui

import net.sbo.mod.customizer.SboCustomizer
import net.sbo.mod.guis.look.useFitScale
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.configs.sbo.CustomizerScope
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.header
import net.sbo.weaveui.core.dsl.img
import net.sbo.weaveui.core.dsl.input
import net.sbo.weaveui.core.dsl.scroll
import net.sbo.weaveui.core.dsl.select
import net.sbo.weaveui.core.dsl.span

private val USERNAME = Regex("[A-Za-z0-9_]{1,16}")

internal data class BlacklistProps(val back: () -> Unit)

internal val BlacklistPage = component<BlacklistProps>("CustomizerBlacklist") { props ->
    val fit = useFitScale("customizer-blacklist")
    val data = DataManager.sboData
    var entries by useState(data.customizerBlacklist)
    var selected by useState(entries.keys.firstOrNull())
    var draft by useState("")
    var scope by useState(CustomizerScope.EVERYWHERE)
    val name = draft.trim()
    val error = when {
        name.isEmpty() -> null
        !USERNAME.matches(name) -> "Use up to 16 letters, numbers or underscores."
        entries.keys.any { it.equals(name, ignoreCase = true) } -> "Already listed. Select the player below to edit their rule."
        else -> null
    }

    fun save(updated: Map<String, CustomizerScope>, focus: String?) {
        entries = updated
        selected = focus
        data.customizerBlacklist = updated
        data.save()
        SboCustomizer.relook()
    }

    fun add() {
        if (name.isEmpty() || error != null) return
        save(entries + (name to scope), name)
        draft = ""
    }

    div(className = "cz-window cz-blacklist", ref = fit.ref, style = fit.style) {
        header(className = "cz-header") {
            img(LOGO, className = "cz-logo")
            span(className = "cz-title") { +"Name blacklist" }
            div(className = "cz-spacer")
            span(className = "cz-hint") { +"Saved automatically on this PC" }
            button(title = "Return to the Customizer (Esc)", onClick = { props.back() }) { +"Back" }
        }
        div(className = "cz-body") {
            div(className = "cz-bl-editor") {
                section("Add a player", "Choose where to hide their custom name and rank.")
                div(className = "cz-inline cz-note") {
                    input(value = draft, placeholder = "Username", className = "cz-blacklist-input",
                        onInput = { draft = it.value; selected = null }, onKeyDown = { if (it.key == "Enter") add() })
                    scopePicker(scope) { scope = it; selected = null }
                    button(className = "cz-primary", disabled = name.isEmpty() || error != null, onClick = { add() }) { +"Add" }
                }
                if (error != null) div(className = "cz-hint cz-note") { +error }
                section("Players (${entries.size})", "Select a name to preview it. Hover over a rule for details.")
                scroll(className = "cz-bl-list weaveui-autohide") {
                    if (entries.isEmpty()) div(className = "cz-center") { +"No players added yet" }
                    for ((player, rule) in entries) {
                        val active = player == selected
                        div(className = "cz-row cz-inline cz-bl-row" + if (active) " cz-bl-active" else "", key = player) {
                            button(className = "cz-bl-name", title = "Preview $player", onClick = { selected = player }) { +player }
                            scopePicker(rule) { save(entries + (player to it), player) }
                            button(title = "Remove $player from the blacklist", onClick = {
                                val remaining = entries - player
                                save(remaining, if (active) remaining.keys.firstOrNull() else selected)
                            }) { +"Remove" }
                        }
                    }
                }
            }
            val player = selected
            val previewName = player ?: name.takeIf { USERNAME.matches(it) } ?: "Example"
            BlacklistPreview(BlacklistPreviewProps(previewName, entries[player] ?: scope, player == null), key = player ?: "new-player")
        }
    }
}

private fun NodeBuilder.scopePicker(scope: CustomizerScope, selectScope: (CustomizerScope) -> Unit) {
    div(title = scope.description) {
        select(value = scope.name, className = "cz-blacklist-scope", onChange = { selectScope(CustomizerScope.valueOf(it.value)) }) {
            CustomizerScope.entries.forEach { option(it.name, it.label, title = it.description) }
        }
    }
}
