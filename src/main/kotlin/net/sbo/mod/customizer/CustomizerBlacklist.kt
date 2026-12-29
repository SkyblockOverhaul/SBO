package net.sbo.mod.customizer

import net.sbo.mod.utils.data.configs.sbo.CustomizerScope

/** Match names case-insensitively without changing the spelling shown in the editor. */
internal class CustomizerBlacklist(entries: Map<String, CustomizerScope>) {
    private val scopes = entries.mapKeys { it.key.lowercase() }

    fun hidesSender(name: String) = scopes[name.lowercase()] == CustomizerScope.EVERYWHERE

    fun hidesMention(name: String): Boolean = when (scopes[name.lowercase()]) {
        CustomizerScope.MENTIONS, CustomizerScope.SENDER_ONLY, CustomizerScope.EVERYWHERE -> true
        else -> false
    }

    fun hidesOutsideChat(name: String): Boolean = when (scopes[name.lowercase()]) {
        CustomizerScope.OUTSIDE_CHAT, CustomizerScope.SENDER_ONLY, CustomizerScope.EVERYWHERE -> true
        else -> false
    }
}
