package net.sbo.mod.customizer.gui.editor

import net.sbo.mod.customizer.data.CharLook
import net.sbo.mod.customizer.data.CustomizerEffect
import net.sbo.mod.customizer.data.CustomizerMotion
import net.sbo.mod.customizer.data.CustomizerPart
import net.sbo.mod.customizer.data.CustomizerSettings
import net.sbo.mod.customizer.data.OwnCustomizerResponse
import net.sbo.mod.customizer.data.PartColor
import net.sbo.mod.customizer.data.TeamTagPlace
import net.sbo.mod.customizer.gui.ALL_PARTS
import net.sbo.mod.customizer.gui.EFFECT_HINTS
import net.sbo.mod.customizer.gui.EFFECT_LABELS
import net.sbo.mod.customizer.gui.LINE
import net.sbo.mod.customizer.gui.MOTION_HINTS
import net.sbo.mod.customizer.gui.MOTION_LABELS
import net.sbo.mod.customizer.gui.PART_LABELS
import net.sbo.mod.customizer.gui.PLACES
import net.sbo.mod.customizer.gui.argb
import net.sbo.mod.customizer.gui.bracketOf
import net.sbo.mod.customizer.gui.fold
import net.sbo.mod.customizer.gui.hex
import net.sbo.mod.customizer.gui.palette
import net.sbo.mod.customizer.gui.row
import net.sbo.mod.customizer.gui.title
import net.sbo.mod.customizer.render.CustomizerEffects
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.chips
import net.sbo.weaveui.core.dsl.classNames
import net.sbo.weaveui.core.dsl.colorInput
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.select
import net.sbo.weaveui.core.dsl.span
import net.sbo.weaveui.core.dsl.switch

private const val DEFAULT_GRADIENT_END = "#FFD966"

/** The plus of the preview rank as Hypixel colors it, see SAMPLE_RANK. */
private const val HYPIXEL_PLUS = "#FF5555"

/** The color halfway between two hex colors, where a new color of a gradient starts. */
private fun between(a: String, b: String): String {
    val x = CustomizerEffects.parseHex(a)
    val y = CustomizerEffects.parseHex(b)
    fun channel(shift: Int) = ((x shr shift and 0xFF) + (y shr shift and 0xFF)) / 2 shl shift
    return hex(channel(16) or channel(8) or channel(0))
}

/** The gradient with color [k] of its [PartColor.stops] set to [hex]. */
private fun PartColor.withStop(k: Int, hex: String): PartColor {
    val last = stops.size - 1
    return when (k) {
        0 -> copy(color = hex)
        last -> copy(to = hex)
        else -> copy(mid = mid?.mapIndexed { j, m -> if (j == k - 1) hex else m })
    }
}

/** Restore this preset's last gradient for the part, or start with the default second color. */
private fun PartColor.withGradient(last: PartColor?): PartColor {
    if (to != null) return this
    return copy(to = last?.to ?: DEFAULT_GRADIENT_END, mid = last?.mid)
}

internal data class PartPanelProps(
    val customizer: OwnCustomizerResponse,
    val settings: CustomizerSettings,
    val pick: PartPick,
    val lastGradients: MutableMap<String, PartColor>,
    val opened: Set<String>,
    val onToggle: (String) -> Unit,
    val onEdit: (CustomizerSettings, String?) -> Unit,
)

/**
 * The editor of the picked part. A wave needs both colors, without the second one it stands still. A gradient shows a
 * swatch per color, the palette under them changes the one used last. Without their own colors the brackets flow with the
 * gradient and effect of the part. While the parts flow as one line they always do, so brackets and plus have no own
 * colors there.
 */
internal val PartPanel = component<PartPanelProps>("CustomizerPart") { (customizer, settings, pick, lastGradients, opened, onToggle, onEdit) ->
    val part = pick.section
    var lastStop by useState(0)
    fun onChange(next: CustomizerSettings) = onEdit(next, null)

    title(PART_LABELS.getValue(part), PART_HINTS.getValue(part)) {
        if (part == CustomizerPart.NAME) LetterTiles(LetterTilesProps(customizer, settings, pick))
    }
    if (part == CustomizerPart.NAME) {
        div(className = "cz-who") {
            val own = settings.colorOf(part).chars.orEmpty().count { it != CharLook.NONE }
            span(className = "cz-hint") {
                +when (own) {
                    0 -> "All letters share one look"
                    1 -> "1 letter has its own look"
                    else -> "$own letters have their own look"
                }
            }
            if (own > 0) resetAllLetters(settings, onEdit)
        }
    }
    if (part == CustomizerPart.STAT) {
        row("Logo Shows In", "The SBO logo: above your head, behind your name in the tab list and in chat.") {
            val logo = settings.placesOf(CustomizerPart.LOGO)
            chips(
                values = PLACES.map { it.first }.filter { it in logo },
                onChange = { picked -> onChange(settings.withPlaces(CustomizerPart.LOGO, picked.toSet())) },
                className = "cz-chips",
                key = "places-logo",
            ) { PLACES.forEach { (place, label) -> option(place, label) } }
        }
        row("Stat Above Head", "Your stat above your head, next to the logo if it shows there.") {
            val statAtHead = TeamTagPlace.HEAD in settings.placesOf(CustomizerPart.STAT)
            switch(checked = statAtHead, onChange = {
                onChange(settings.withPlaces(CustomizerPart.STAT, if (it.checked) setOf(TeamTagPlace.HEAD) else emptySet()))
            })
        }
        row("Stat", "Read from your SkyBlock profile.") {
            select(
                value = settings.stat,
                onChange = { onChange(settings.copy(stat = it.value)) },
                className = "cz-select",
                searchable = true,
                searchPlaceholder = "Search...",
            ) {
                customizer.stats.sortedWith(compareBy({ it.id != "none" }, { it.label.lowercase() })).forEach { option(it.id, it.label) }
            }
        }
    }

    val flows = flowsAsLine(settings)
    val target = if (flows && part in CustomizerPart.CHAINS) LINE else part
    val color = settings.colorOf(part)
    val effect = color.effectOf(part)
    val hypixel = target != LINE && color.keepsHypixel(part)
    div(className = "cz-block") {
        row(if (target == LINE) "Line Color" else "Color", if (target == LINE) "Tag, level, rank and name together." else COLOR_HINTS.getValue(part)) {
            div(className = "cz-inline") {
                if (customizer.gradient && !hypixel) {
                    button(
                        className = classNames("cz-toggle", "cz-on" to (color.to != null)),
                        title = "Colors the first one fades into; turned on again it comes back as it was",
                        onClick = {
                            val on = color.to == null
                            if (!on) lastGradients[target] = color
                            onChange(settings.edit(target) {
                                if (on) it.withGradient(lastGradients[target])
                                else it.copy(
                                    to = null,
                                    mid = null,
                                    effect = if (effect == CustomizerEffect.WAVE) CustomizerEffect.STATIC else it.effect,
                                )
                            })
                        },
                    ) { +"Gradient" }
                }
                if (target != LINE) defaultButton(customizer, settings, part, color, hypixel, ::onChange)
            }
        }
        if (!hypixel) {
            val stops = color.stops
            val active = lastStop.coerceAtMost(stops.size - 1)
            div(className = "cz-swatches") {
                stops.forEachIndexed { k, stop ->
                    div(className = classNames("cz-swatch-box", "cz-swatch-on" to (k == active && stops.size > 1)), key = "stop$k-$target", onMouseDown = { lastStop = k }) {
                        colorInput(
                            value = argb(stop),
                            onChange = { c -> onEdit(settings.edit(target) { it.withStop(k, hex(c)) }, "stop$k-$target") },
                            className = "cz-swatch",
                        )
                    }
                }
                if (customizer.gradient && color.to != null) {
                    if (stops.size < customizer.gradientColors) {
                        button(
                            className = "cz-step",
                            title = "Another color in the gradient, in front of the last one",
                            onClick = {
                                onChange(settings.edit(target) {
                                    val old = it.stops
                                    it.copy(mid = it.mid.orEmpty() + between(old[old.size - 2], old.last()))
                                })
                            },
                            key = "add-color-$target",
                        ) { +"+" }
                    }
                    if (!color.mid.isNullOrEmpty()) {
                        button(
                            className = "cz-step",
                            title = "Removes the color in front of the last one",
                            onClick = { onChange(settings.edit(target) { it.copy(mid = it.mid?.dropLast(1)?.takeIf { m -> m.isNotEmpty() }) }) },
                            key = "remove-color-$target",
                        ) { +"-" }
                    }
                }
            }
            if (color.to != null) div(className = "cz-bar", style = "background: linear-gradient(90deg, ${stops.joinToString()})")
            palette { picked -> onChange(settings.edit(target) { it.withStop(active, picked) }) }
        }
    }
    div(className = "cz-block") {
        row("Style", "Bold draws wider; names in menus and the scoreboard stay thin so nothing gets cut off.") {
            chips(
                values = TextStyle.entries.filter { it.of(color) == true }.map { it.name },
                onChange = { on ->
                    fun flag(style: TextStyle) = true.takeIf { style.name in on }
                    onChange(settings.edit(target) {
                        it.copy(bold = flag(TextStyle.BOLD), italic = flag(TextStyle.ITALIC), underline = flag(TextStyle.UNDERLINE), strike = flag(TextStyle.STRIKE))
                    })
                },
                className = "cz-chips",
                key = "style-$target",
            ) { TextStyle.entries.forEach { option(it.name, it.label) } }
        }
        row("Effect", EFFECT_HINTS[effect].orEmpty()) {
            select(
                value = effect,
                onChange = { e ->
                    onChange(settings.edit(target) {
                        val wave = e.value == CustomizerEffect.WAVE && customizer.gradient
                        (if (wave) it.withGradient(lastGradients[target]) else it).copy(effect = e.value)
                    })
                },
                className = "cz-select",
                key = "effect-$target",
            ) {
                CustomizerEffect.ALL.filter { it != CustomizerEffect.WAVE || !hypixel || effect == it }.forEach { option(it, EFFECT_LABELS.getValue(it)) }
            }
        }
        val motion = color.motion ?: CustomizerMotion.NONE
        row("Motion", MOTION_HINTS[motion].orEmpty()) {
            select(
                value = motion,
                onChange = { e -> onChange(settings.edit(target) { it.copy(motion = e.value.takeUnless { m -> m == CustomizerMotion.NONE }) }) },
                className = "cz-select",
                key = "motion-$target",
            ) { CustomizerMotion.ALL.forEach { option(it, MOTION_LABELS.getValue(it)) } }
        }
    }
    if (part != CustomizerPart.STAT) {
        div(className = "cz-block") {
            val places = if (part == CustomizerPart.TAG) settings.teamTagPlaces else settings.placesOf(part)
            row("Shows In", SHOWS_HINTS.getValue(part)) {
                chips(
                    values = PLACES.map { it.first }.filter { it in places },
                    onChange = { picked ->
                        val next = picked.toSet()
                        onChange(if (part == CustomizerPart.TAG) settings.withTeamTagPlaces(next) else settings.withPlaces(part, next))
                    },
                    className = "cz-chips",
                    key = "places-$part",
                ) { PLACES.forEach { (place, label) -> option(place, label) } }
            }
            row("One Line", "Tag, level, rank and name share colors, effect and style, and effects run over all of them.") {
                switch(checked = flows, onChange = {
                    if (it.checked) {
                        val source = settings.colorOf(part)
                        onChange(settings.edit(LINE) { c ->
                            c.copy(
                                color = source.color, to = source.to, mid = source.mid, effect = source.effect, motion = source.motion, chain = true,
                                open = null, close = null, plus = null, hypixel = null, hypixelBrackets = null, hypixelPlus = null,
                                bold = source.bold, italic = source.italic, underline = source.underline, strike = source.strike,
                            )
                        })
                    } else {
                        onChange(settings.edit(LINE) { c -> c.copy(chain = null) })
                    }
                })
            }
        }
    }
    fold(SYMBOLS, listOfNotNull(color.before, color.after).joinToString(" ").ifEmpty { "None" }, opened, onToggle) {
        symbolRows(customizer, part, color) { onChange(settings.withColor(part, it)) }
    }
    if (part in CustomizerPart.BRACKETS && target != LINE) {
        val unset = color.open == null && color.close == null
        val tag = part == CustomizerPart.TAG
        val default = unset && (tag || color.bracketsKeepHypixel(part))
        fold("Brackets", if (default) "Default" else "Own colors", opened, onToggle) {
            row("[ and ]", "The brackets around it.") {
                div(className = "cz-inline") {
                    colorInput(value = argb(bracketOf(part, color, close = false)), onChange = { c -> onEdit(settings.withColor(part, color.copy(open = hex(c))), "open-$part") }, className = "cz-swatch-small", key = "open-$part")
                    colorInput(value = argb(bracketOf(part, color, close = true)), onChange = { c -> onEdit(settings.withColor(part, color.copy(close = hex(c))), "close-$part") }, className = "cz-swatch-small", key = "close-$part")
                    button(
                        className = classNames("cz-toggle", "cz-on" to default),
                        title = when {
                            tag -> "Gray brackets again, or the tag's colors while it flows with the parts next to it"
                            default && !hypixel -> "The brackets keep the colors Hypixel gives them. Off they take the part's colors and effect."
                            else -> "The brackets keep the colors Hypixel gives them"
                        },
                        onClick = {
                            val next = when {
                                tag -> color.copy(open = null, close = null)
                                default && !hypixel -> color.copy(hypixelBrackets = null)
                                else -> color.copy(open = null, close = null, hypixelBrackets = true)
                            }
                            onChange(settings.withColor(part, next))
                        },
                        key = "default-brackets-$part",
                    ) { +"Default" }
                }
            }
        }
    }
    if (part == CustomizerPart.RANK && target != LINE) {
        val default = color.plus == null && color.plusKeepsHypixel(part)
        fold("Plus", if (default) "Default" else "Own color", opened, onToggle) {
            row("+", "The + of VIP+, MVP+ and MVP++.") {
                div(className = "cz-inline") {
                    colorInput(value = argb(color.plus ?: HYPIXEL_PLUS.takeIf { color.plusKeepsHypixel(part) } ?: color.to ?: color.color), onChange = { c -> onEdit(settings.withColor(part, color.copy(plus = hex(c))), "plus") }, className = "cz-swatch-small", key = "plus")
                    button(
                        className = classNames("cz-toggle", "cz-on" to default),
                        title = if (default && !hypixel) "The plus keeps the color Hypixel gives it. Off it takes the rank's colors and effect."
                        else "The plus keeps the color Hypixel gives it",
                        onClick = {
                            val next = if (default && !hypixel) color.copy(hypixelPlus = null) else color.copy(plus = null, hypixelPlus = true)
                            onChange(settings.withColor(part, next))
                        },
                        key = "default-plus",
                    ) { +"Default" }
                }
            }
        }
    }
    div(className = "cz-footer") {
        button(title = "Every part gets these colors, effect and style; brackets, plus and single letters stay", onClick = {
            onChange(ALL_PARTS.fold(settings) { next, p ->
                next.withColor(p, next.colorOf(p).copy(
                    color = color.color, to = color.to, mid = color.mid, effect = effect, motion = color.motion,
                    hypixel = color.hypixel.takeIf { p in CustomizerPart.HYPIXEL }, bold = color.bold, italic = color.italic, underline = color.underline, strike = color.strike,
                ))
            })
        }) { +"Use for All Parts" }
    }
}

/**
 * Back to the default colors. Level, rank and name turn the Hypixel colors on and off: Hypixel picks them, effect, motion,
 * style and brackets still apply. Stat and tag take the colors of the rank again, shown only when they differ. Not shown
 * while the parts flow as one line.
 */
private fun NodeBuilder.defaultButton(
    customizer: OwnCustomizerResponse,
    settings: CustomizerSettings,
    part: String,
    color: PartColor,
    hypixel: Boolean,
    onChange: (CustomizerSettings) -> Unit,
) {
    if (part in CustomizerPart.HYPIXEL) {
        button(
            className = classNames("cz-toggle", "cz-on" to hypixel),
            title = "Keeps the colors Hypixel gives it. Effect, motion, style and brackets still apply.",
            onClick = { onChange(settings.withColor(part, color.copy(hypixel = true.takeUnless { hypixel }))) },
            key = "default-$part",
        ) { +"Default" }
        return
    }
    val rank = customizer.rankInfo ?: return
    val to = rank.to.takeIf { customizer.gradient }
    if (color.color == rank.color && color.to == to && color.mid == null) return
    button(
        className = "cz-toggle",
        title = "Back to the colors of your rank",
        onClick = { onChange(settings.withColor(part, color.copy(color = rank.color, to = to, mid = null))) },
        key = "default-$part",
    ) { +"Default" }
}

private val PART_HINTS = mapOf(
    CustomizerPart.STAT to "The line above your head, and the logo behind your name.",
    CustomizerPart.TAG to "Your team tag in front of your name.",
    CustomizerPart.LEVEL to "Your SkyBlock level in front of your name.",
    CustomizerPart.RANK to "Your Hypixel rank, like [MVP+].",
    CustomizerPart.NAME to "Click a letter here or on the player to give it its own look.",
)

private val SHOWS_HINTS = mapOf(
    CustomizerPart.TAG to "Your tag in front of your name.",
    CustomizerPart.LEVEL to "Your SkyBlock level in your colors.",
    CustomizerPart.RANK to "Your Hypixel rank, like [MVP+], in your colors where Hypixel shows it.",
    CustomizerPart.NAME to "Your name in your colors, with its symbols and style.",
)

private val COLOR_HINTS = mapOf(
    CustomizerPart.STAT to "The stat above your head.",
    CustomizerPart.NAME to "Your name where it is colored.",
    CustomizerPart.LEVEL to "Your SkyBlock level in front of your name.",
    CustomizerPart.TAG to "Your tag; others see the rank colors while your customizer is hidden.",
    CustomizerPart.RANK to "Your Hypixel rank, like [MVP+].",
)

private const val NO_SYMBOL = "none"
/** The group with the symbols of a part. A click on a symbol in the preview opens it. */
internal const val SYMBOLS = "Symbols"

/** A symbol in front of and behind the part. Every part keeps its own. */
private fun NodeBuilder.symbolRows(customizer: OwnCustomizerResponse, part: String, color: PartColor, onChange: (PartColor) -> Unit) {
    if (customizer.symbols.isEmpty()) {
        div(className = "cz-hint cz-note") { +"Not on the SBO server yet" }
        return
    }
    row("In Front", "Wherever the part is colored, in its colors and style.") {
        symbolSelect(customizer, color.before, "before-$part") { onChange(color.copy(before = it)) }
    }
    row("Behind", "Wherever the part is colored, in its colors and style.") {
        symbolSelect(customizer, color.after, "after-$part") { onChange(color.copy(after = it)) }
    }
}

private fun NodeBuilder.symbolSelect(customizer: OwnCustomizerResponse, value: String?, key: String, onChange: (String?) -> Unit) {
    select(
        value = value ?: NO_SYMBOL,
        onChange = { onChange(it.value.takeUnless { v -> v == NO_SYMBOL }) },
        className = "cz-select cz-symbol",
        key = "symbol-$key",
    ) {
        option(NO_SYMBOL, "None")
        customizer.symbols.forEach { option(it, it) }
    }
}

/** Tag, level, rank and name share one look while all of them are chained. */
private fun flowsAsLine(settings: CustomizerSettings): Boolean = CustomizerPart.CHAINS.all { settings.colorOf(it).chain == true }

private fun partsOf(target: String): List<String> = if (target == LINE) CustomizerPart.CHAINS.toList() else listOf(target)

/** Applies [update] to every part of [target]; each part keeps what the update does not change. */
private fun CustomizerSettings.edit(target: String, update: (PartColor) -> PartColor): CustomizerSettings =
    partsOf(target).fold(this) { next, part -> next.withColor(part, update(next.colorOf(part))) }
