/*
 * Copyright 2026 Saotzuri and SkyblockOverhaul contributors
 * Licensed under the Apache License, Version 2.0
 * See LICENSE in the project root.
 */

package net.sbo.mod.config

class SearchHit(val path: List<Category>, val sub: Sub?, val element: ConfigElement) {
    val category: Category get() = path.last()
}

private val FORMATTING = Regex("§.")

internal fun String.stripFormatting() = replace(FORMATTING, "")

private fun ownText(element: ConfigElement): List<String> = when (element) {
    is Button -> listOfNotNull(element.title, element.description, element.text)
    is ConfigEntry<*> -> listOf(element.name, element.description, element.id)
    is Sub -> emptyList()
}

/**
 * The settings whose own name, description or id hold every word of [query]. Category and group names do not count,
 * otherwise a group title finds every setting in that group.
 */
fun search(config: Config, query: String): List<SearchHit> {
    val words = query.lowercase().split(' ').filter { it.isNotBlank() }
    if (words.isEmpty()) return emptyList()
    val hits = mutableListOf<SearchHit>()

    fun visit(path: List<Category>) {
        val category = path.last()
        var sub: Sub? = null
        for (element in category.elements) {
            if (element is Sub) {
                sub = element
                continue
            }
            val text = ownText(element).joinToString(" ").stripFormatting().lowercase()
            if (words.all { it in text }) hits += SearchHit(path, sub, element)
        }
        category.children.forEach { visit(path + it) }
    }

    visit(listOf(config))
    return hits
}
