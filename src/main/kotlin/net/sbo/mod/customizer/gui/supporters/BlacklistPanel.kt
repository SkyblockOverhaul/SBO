package net.sbo.mod.customizer.gui.supporters

import net.sbo.mod.guis.look.closeButton
import net.sbo.mod.utils.data.configs.sbo.CustomizerScope
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.classNames
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.input
import net.sbo.weaveui.core.dsl.select
import net.sbo.weaveui.core.dsl.span

private val USERNAME = Regex("[A-Za-z0-9_]{1,16}")

/** [picked] is the player the preview shows, null for the sample supporter. */
internal data class BlacklistProps(
    val entries: Map<String, CustomizerScope>,
    val picked: String?,
    val onPick: (String?) -> Unit,
    val save: (Map<String, CustomizerScope>) -> Unit,
)

internal val BlacklistPanel = component<BlacklistProps>("CustomizerBlacklist") { (entries, picked, onPick, save) ->
    var draft by useState("")
    var scope by useState(CustomizerScope.EVERYWHERE)
    val name = draft.trim()
    val error = when {
        name.isEmpty() -> null
        !USERNAME.matches(name) -> "Use up to 16 letters, numbers or underscores."
        entries.keys.any { it.equals(name, ignoreCase = true) } -> "Already listed. Change the rule beside the name."
        else -> null
    }

    val canAdd = name.isNotEmpty() && error == null
    fun add() {
        if (!canAdd) return
        save(entries + (name to scope))
        onPick(name)
        draft = ""
    }

    div(className = "cz-hint cz-note") { +"Click a player to preview their rule, click again to go back." }
    div(className = "cz-inline cz-bl-row") {
        input(value = draft, placeholder = "Username", className = "cz-blacklist-input",
            onInput = { draft = it.value }, onKeyDown = { if (it.key == "Enter") add() })
        scopePicker(scope) { scope = it }
        button(className = "cz-primary cz-bl-action", disabled = !canAdd, onClick = { add() }) { +"Add" }
    }
    if (error != null) div(className = "cz-hint cz-note") { +error }
    for ((player, rule) in entries) {
        div(
            className = classNames("cz-row cz-inline cz-bl-row", "cz-bl-on" to (player == picked)),
            key = player,
        ) {
            span(className = "cz-label", onClick = { onPick(player.takeUnless { it == picked }) }) { +player }
            scopePicker(rule) {
                save(entries + (player to it))
                onPick(player)
            }
            closeButton("cz-bl-action", title = "Remove $player from the blacklist") {
                if (player == picked) onPick(null)
                save(entries - player)
            }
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
