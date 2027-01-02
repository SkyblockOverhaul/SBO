package net.sbo.mod.customizer.data

import net.sbo.mod.utils.data.configs.sbo.CustomizerScope

/** Match names case-insensitively without changing the spelling shown in the editor. */
internal class CustomizerBlacklist(entries: Map<String, CustomizerScope>) {
    private val scopes = entries.mapKeys { it.key.lowercase() }

    fun hidesSender(name: String) = scopes[name.lowercase()] == CustomizerScope.EVERYWHERE

    fun hidesMention(name: String) = scopes[name.lowercase()]?.hidesMentions == true
    fun hidesOutsideChat(name: String) = scopes[name.lowercase()]?.hidesOutsideChat == true
}
