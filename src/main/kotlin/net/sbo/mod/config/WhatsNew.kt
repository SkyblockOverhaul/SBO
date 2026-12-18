/*
 * Copyright 2026 Saotzuri and SkyblockOverhaul contributors
 * Licensed under the Apache License, Version 2.0
 * See LICENSE in the project root.
 */

package net.sbo.mod.config

/** The settings tagged with a `since` after [after] and up to [upTo], newest first. */
fun newSettings(config: Config, after: ModVersion, upTo: ModVersion): List<SearchHit> {
    val hits = mutableListOf<SearchHit>()
    fun visit(path: List<Category>) {
        var sub: Sub? = null
        for (element in path.last().elements) {
            if (element is Sub) sub = element
            val since = (element as? ConfigEntry<*>)?.since ?: continue
            if (since > after && since <= upTo) hits += SearchHit(path, sub, element)
        }
        path.last().children.forEach { visit(path + it) }
    }
    visit(listOf(config))
    return hits.sortedByDescending { (it.element as ConfigEntry<*>).since }
}

/** Whether [entry] can be switched on and off: on/off settings, and options with an [OffOption]. */
fun switchable(entry: ConfigEntry<*>): Boolean = when (entry) {
    is BooleanEntry -> true
    is OptionEntry<*> -> entry.off != null
    else -> false
}

/** True when [entry] is not off, for [switchable] entries. */
fun isOn(entry: ConfigEntry<*>): Boolean = when (entry) {
    is BooleanEntry -> entry.value
    is OptionEntry<*> -> !entry.value.isOff
    else -> false
}

/** Turns a [switchable] entry on (its default, or the first option that isn't off) or off. */
fun switchTo(entry: ConfigEntry<*>, on: Boolean) {
    when (entry) {
        is BooleanEntry -> entry.set(on)
        is OptionEntry<*> -> entry.switchTo(on)
        else -> {}
    }
}

/** What the settings screen shows under What's New. */
class WhatsNew(
    val title: String,
    val text: String,
    val hits: List<SearchHit>,
    /** Opens the screen on What's New instead of All Settings. */
    val openFirst: Boolean,
    /** Opened once already, the sidebar then shows it without the count. */
    val seen: Boolean,
    /** A setting shown above the new ones, e.g. the one that switches new settings off on their own. */
    val extra: ConfigElement?,
    val onOpened: () -> Unit,
)
