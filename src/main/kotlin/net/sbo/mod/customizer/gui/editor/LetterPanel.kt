package net.sbo.mod.customizer.gui.editor

import net.sbo.mod.customizer.data.CharLook
import net.sbo.mod.customizer.data.CustomizerPart
import net.sbo.mod.customizer.data.CustomizerSettings
import net.sbo.mod.customizer.data.OwnCustomizerResponse
import net.sbo.mod.customizer.data.PartColor
import net.sbo.mod.customizer.gui.argb
import net.sbo.mod.customizer.gui.game
import net.sbo.mod.customizer.gui.hex
import net.sbo.mod.customizer.gui.palette
import net.sbo.mod.customizer.gui.row
import net.sbo.mod.customizer.gui.stage.CharPart
import net.sbo.mod.customizer.gui.stage.SAMPLE_FRAME_MS
import net.sbo.mod.customizer.gui.stage.componentOf
import net.sbo.mod.customizer.gui.stage.sampleChars
import net.sbo.mod.customizer.gui.stage.useAnimationFrame
import net.sbo.mod.customizer.gui.title
import net.sbo.mod.customizer.render.CustomizerEffects
import net.sbo.mod.utils.Player
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.chips
import net.sbo.weaveui.core.dsl.classNames
import net.sbo.weaveui.core.dsl.colorInput
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.span

/** Longer names take two rows of the same length. */
private const val MAX_LETTERS_PER_ROW = 8
private const val MAX_LETTER_WIDTH = 30

internal data class LetterTilesProps(val customizer: OwnCustomizerResponse, val settings: CustomizerSettings, val pick: PartPick)

/** The letters of the name to pick from. A dot marks the ones with an own look. */
internal val LetterTiles = component<LetterTilesProps>("CustomizerLetterTiles") { (customizer, settings, pick) ->
    val color = settings.colorOf(CustomizerPart.NAME)
    useAnimationFrame(SAMPLE_FRAME_MS, CustomizerEffects.moves(color, CustomizerPart.NAME))
    val letters = sampleChars(customizer, settings)[CustomizerPart.NAME].orEmpty()
    val perRow = if (letters.size > MAX_LETTERS_PER_ROW) (letters.size + 1) / 2 else letters.size.coerceAtLeast(1)
    div(className = "cz-letters", style = "grid-template-columns: repeat($perRow, 1fr); max-width: ${perRow * MAX_LETTER_WIDTH}px") {
        letters.forEachIndexed { k, letter ->
            val own = color.chars?.getOrNull(k)?.let { it != CharLook.NONE } == true
            div(
                className = classNames("cz-letter", "cz-letter-on" to (k in pick.letters)),
                key = "letter$k",
                onMouseDown = { pick.press(CharPart(CustomizerPart.NAME, k), it) },
                onMouseEnter = { pick.enter(CharPart(CustomizerPart.NAME, k)) },
            ) {
                if (own) div(className = "cz-letter-own")
                game(componentOf(listOf(letter)))
            }
        }
    }
}

/** Color and style of the picked letters. Effect and motion stay with the whole name. */
internal fun NodeBuilder.letterPanel(customizer: OwnCustomizerResponse, settings: CustomizerSettings, pick: PartPick, onEdit: (CustomizerSettings, String?) -> Unit) {
    val name = Player.accountName()
    val color = settings.colorOf(CustomizerPart.NAME)
    val picked = pick.letters
    val first = picked.min()
    val one = picked.size == 1
    val looks = picked.map { color.chars?.getOrNull(it) ?: CharLook.NONE }
    val changed = looks.any { it != CharLook.NONE }
    fun edit(key: String? = null, update: (CharLook) -> CharLook) =
        onEdit(settings.withColor(CustomizerPart.NAME, color.withLetters(picked, update)), key)

    title(if (one) "Letter ${name.getOrNull(first) ?: ""}" else "${picked.size} Letters", "Drag, or hold Ctrl or Shift, to pick more letters.") {
        LetterTiles(LetterTilesProps(customizer, settings, pick))
    }
    div(className = "cz-who") {
        span(className = "cz-hint") {
            +when {
                changed && one -> "Has its own look"
                changed -> "Some have their own look"
                one -> "Looks like the whole name"
                else -> "Look like the whole name"
            }
        }
        button(className = "cz-toggle", onClick = { pick.clear() }) { +"Whole Name" }
    }
    div(className = "cz-block") {
        row("Color", "An own color stays as it is while the effect of the name runs over the other letters.") {
            val own = looks.any { it.color != null }
            button(className = classNames("cz-toggle", "cz-on" to !own), disabled = !own, onClick = { edit { it.copy(color = null) } }) { +"Same as Name" }
        }
        div(className = "cz-swatches") {
            colorInput(
                value = argb(looks.first().color ?: nameColorAt(color, first, name.length)),
                onChange = { c -> edit("letter-color:$picked") { it.copy(color = hex(c)) } },
                className = "cz-swatch",
                key = "letters",
            )
        }
        palette { c -> edit { it.copy(color = c) } }
    }
    div(className = "cz-block") {
        row("Style", "Only for the picked letters. They can also leave out a style the whole name has.") {
            val on = TextStyle.entries.filter { style -> looks.all { style.of(it) ?: (style.of(color) == true) } }
            chips(
                values = on.map { it.name },
                onChange = { next ->
                    TextStyle.entries.firstOrNull { it in on != it.name in next }?.let { style ->
                        val wanted = style.name in next
                        edit { look -> style.set(look, wanted.takeUnless { it == (style.of(color) == true) }) }
                    }
                },
                className = "cz-chips",
                key = "letter-style",
            ) { TextStyle.entries.forEach { option(it.name, it.label) } }
        }
    }
    div(className = "cz-block") {
        div(className = "cz-hint cz-note") { +"Effect and motion come from the whole name." }
        div(className = "cz-footer") {
            button(className = "cz-toggle", disabled = !changed, onClick = { edit { CharLook.NONE } }) { +if (one) "Reset Letter" else "Reset Letters" }
            resetAllLetters(settings, onEdit)
        }
    }
}

internal fun NodeBuilder.resetAllLetters(settings: CustomizerSettings, onEdit: (CustomizerSettings, String?) -> Unit) {
    val color = settings.colorOf(CustomizerPart.NAME)
    button(className = "cz-toggle", disabled = color.chars == null, onClick = {
        onEdit(settings.withColor(CustomizerPart.NAME, color.copy(chars = null)), null)
    }) { +"Reset All Letters" }
}

/** The color a letter has from the whole name while nothing moves. */
private fun nameColorAt(color: PartColor, letter: Int, length: Int): String =
    if (color.keepsHypixel(CustomizerPart.NAME)) HYPIXEL_NAME
    else hex(CustomizerEffects.colorAt(color, CustomizerPart.NAME, letter, length, animate = false))

/** The name of the preview rank as Hypixel colors it, see SAMPLE_RANK. */
private const val HYPIXEL_NAME = "#55FFFF"
