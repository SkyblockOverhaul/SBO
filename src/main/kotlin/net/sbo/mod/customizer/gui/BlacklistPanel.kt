package net.sbo.mod.customizer.gui

import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.configs.sbo.CustomizerScope
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.input
import net.sbo.weaveui.core.dsl.select
import net.sbo.weaveui.core.dsl.span

private val USERNAME = Regex("[A-Za-z0-9_]{1,16}")

internal data class BlacklistProps(val hoverPlayer: (String, Boolean) -> Unit, val onChanged: () -> Unit)

internal val BlacklistPanel = component<BlacklistProps>("CustomizerBlacklist") { (hoverPlayer, onChanged) ->
    val data = DataManager.sboData
    var entries by useState(data.customizerBlacklist)
    var draft by useState("")
    var scope by useState(CustomizerScope.EVERYWHERE)
    val name = draft.trim()
    val error = when {
        name.isEmpty() -> null
        !USERNAME.matches(name) -> "Use up to 16 letters, numbers or underscores."
        entries.keys.any { it.equals(name, ignoreCase = true) } -> "Already listed. Change the rule beside the name."
        else -> null
    }

    fun save(updated: Map<String, CustomizerScope>) {
        entries = updated
        data.customizerBlacklist = updated
        onChanged()
    }

    fun add() {
        if (name.isEmpty() || error != null) return
        save(entries + (name to scope))
        draft = ""
    }

    section("Name blacklist", "Hover over a player to preview their rule on the left. Changes stay on this PC.")
    div(className = "cz-inline cz-note") {
        input(value = draft, placeholder = "Username", className = "cz-blacklist-input",
            onInput = { draft = it.value }, onKeyDown = { if (it.key == "Enter") add() })
        scopePicker(scope) { scope = it }
        button(className = "cz-primary", disabled = name.isEmpty() || error != null, onClick = { add() }) { +"Add" }
    }
    if (error != null) div(className = "cz-hint cz-note") { +error }
    for ((player, rule) in entries) {
        div(
            className = "cz-row cz-inline cz-bl-row",
            key = player,
            onMouseEnter = { hoverPlayer(player, true) },
            onMouseLeave = { hoverPlayer(player, false) },
        ) {
            span(className = "cz-label", title = rule.description) { +player }
            scopePicker(rule) { save(entries + (player to it)) }
            button(title = "Remove $player from the blacklist", onClick = {
                hoverPlayer(player, false)
                save(entries - player)
            }) { +"Remove" }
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
