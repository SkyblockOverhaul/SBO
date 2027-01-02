package net.sbo.mod.customizer.gui

import java.util.Locale
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.network.chat.TextColor
import net.sbo.mod.customizer.SboCustomizer
import net.sbo.mod.customizer.data.CustomizerEffect
import net.sbo.mod.customizer.data.CustomizerMotion
import net.sbo.mod.customizer.data.CustomizerPart
import net.sbo.mod.customizer.data.PartColor
import net.sbo.mod.customizer.data.TeamTagPlace
import net.sbo.mod.customizer.gui.editor.PartPick
import net.sbo.mod.customizer.gui.stage.CharPart
import net.sbo.mod.customizer.gui.stage.StyledChar
import net.sbo.mod.customizer.gui.stage.charsOf
import net.sbo.mod.customizer.render.CustomizerEffects
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.classNames
import net.sbo.weaveui.core.dsl.details
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.img
import net.sbo.weaveui.core.dsl.span
import net.sbo.weaveui.core.event.MouseEvent
import net.sbo.weaveui.fabric.text

/** § codes as real styles, the gui draws literal text as it is. */
internal fun legacyText(text: String): Component {
    val out = Component.empty()
    var style = Style.EMPTY
    val run = StringBuilder()
    fun flush() {
        if (run.isNotEmpty()) out.append(Component.literal(run.toString()).withStyle(style))
        run.setLength(0)
    }
    var i = 0
    while (i < text.length) {
        val format = if (text[i] == '§' && i + 1 < text.length) ChatFormatting.getByCode(text[i + 1]) else null
        if (format != null) {
            flush()
            style = if (format == ChatFormatting.RESET) Style.EMPTY else style.applyLegacyFormat(format)
            i += 2
            continue
        }
        run.append(text[i])
        i++
    }
    flush()
    return out
}

internal val ALL_PARTS = listOf(CustomizerPart.STAT, CustomizerPart.TAG, CustomizerPart.LEVEL, CustomizerPart.RANK, CustomizerPart.NAME)

internal val PART_LABELS = mapOf(
    CustomizerPart.STAT to "Logo & Stat",
    CustomizerPart.TAG to "Tag",
    CustomizerPart.LEVEL to "Level",
    CustomizerPart.RANK to "Rank",
    CustomizerPart.NAME to "Name",
)

internal val PLACES = listOf(TeamTagPlace.HEAD to "Head", TeamTagPlace.TAB to "Tab", TeamTagPlace.CHAT to "Chat")

/** The colors of the § codes, to pick one with a click. */
private val PALETTE = ChatFormatting.entries.mapNotNull { format -> TextColor.fromLegacyFormat(format)?.let { hex(it.value) } }

internal val MOTION_LABELS = mapOf(
    CustomizerMotion.NONE to "None",
    CustomizerMotion.WAVY to "Wavy",
    CustomizerMotion.BOUNCE to "Bounce",
    CustomizerMotion.SHAKE to "Shake",
    CustomizerMotion.GLITCH to "Glitch",
)

internal val MOTION_HINTS = mapOf(
    CustomizerMotion.NONE to "The letters stay in place.",
    CustomizerMotion.WAVY to "The letters ride a wave. Above heads, and in chat for those who turned chat animations on.",
    CustomizerMotion.BOUNCE to "One letter after the other hops.",
    CustomizerMotion.SHAKE to "The letters jitter.",
    CustomizerMotion.GLITCH to "Single letters flicker scrambled, like §k.",
)

internal val EFFECT_LABELS = mapOf(
    CustomizerEffect.STATIC to "None",
    CustomizerEffect.WAVE to "Wave",
    CustomizerEffect.PULSE to "Pulse",
    CustomizerEffect.CHROMA to "Chroma",
    CustomizerEffect.SHINE to "Shine",
    CustomizerEffect.FLASH to "Flash",
    CustomizerEffect.SPARKLE to "Sparkle",
)

internal val EFFECT_HINTS = mapOf(
    CustomizerEffect.STATIC to "The colors stand still.",
    CustomizerEffect.WAVE to "The gradient flows along the text.",
    CustomizerEffect.PULSE to "Fades between both colors, or towards white with one color.",
    CustomizerEffect.CHROMA to "A rainbow runs along the text, your colors are not used.",
    CustomizerEffect.SHINE to "A white gleam sweeps over the text now and then.",
    CustomizerEffect.FLASH to "Jumps between both colors, or to a light version of one color.",
    CustomizerEffect.SPARKLE to "Single letters twinkle white.",
)

private const val TAG_BRACKETS = "#AAAAAA"
private const val RAINBOW = "linear-gradient(90deg, #FF5555, #FFFF55, #55FF55, #55FFFF, #5555FF, #FF55FF)"

/**
 * Brackets as Hypixel colors them: dark gray around the level, the rank color around the rank. The rank is the one of
 * the preview, see SAMPLE_RANK.
 */
private val HYPIXEL_BRACKETS = mapOf(CustomizerPart.LEVEL to "#555555", CustomizerPart.RANK to "#55FFFF")

/**
 * A bracket as it looks in game: its own color, else gray for the team tag, Hypixel's color while the part keeps the
 * Hypixel colors and the part's color otherwise.
 */
internal fun bracketOf(part: String, color: PartColor, close: Boolean): String = (if (close) color.close else color.open)
    ?: when {
        part == CustomizerPart.TAG && color.chain != true -> TAG_BRACKETS
        color.bracketsKeepHypixel(part) -> HYPIXEL_BRACKETS.getValue(part)
        close -> color.to ?: color.color
        else -> color.color
    }

internal fun hex(color: Int): String = "#%06X".format(Locale.ROOT, color and 0xFFFFFF)

/** [hex] as ARGB for the picker, customizer colors have no alpha. */
internal fun argb(hex: String): Int = CustomizerEffects.parseHex(hex) or 0xFF000000.toInt()

internal fun background(color: PartColor, part: String): String = when {
    color.effectOf(part) == CustomizerEffect.CHROMA -> RAINBOW
    color.to != null -> "linear-gradient(90deg, ${color.stops.joinToString()})"
    else -> color.color
}

internal fun textSize(size: Float): String? = if (size == 1f) null else "font-size: ${"%.2f".format(Locale.ROOT, size)}em"

/**
 * A line from the game; the SBO logo is a char of its own font, which the window's text can't draw, so it shows as the image.
 * Every char is a piece of its own with a fixed key: moving colors would cut the line into other pieces every frame,
 * and the window's font places pieces a little differently, so chars would twitch. The motion fonts that set chars
 * lower in game are left out by the window's text too, so those chars are drawn the same pixels lower here.
 * A transform only moves where it is drawn, the line and its box stay. It needs a box of its own, so every char is an
 * inline block, also while it doesn't move, and the layout is the same in every frame. Spaces never move and stay plain
 * text, an inline block holding only a space would collapse. With [clicks] the chars of a part can be picked.
 */
internal fun NodeBuilder.game(line: Component, clicks: GameClicks? = null) {
    val chars = charsOf(line)
    val parts = clicks?.partsOf?.invoke(chars).orEmpty()
    div(className = "cz-game") {
        chars.forEachIndexed { i, (char, style) ->
            val key = "c$i"
            when (char.toString()) {
                SboCustomizer.LOGO -> img(LOGO, className = "cz-inline-logo", key = key)
                " " -> text(Component.literal(" ").withStyle(style), key = key)
                else -> {
                    val drop = CustomizerEffects.dropOf(style)
                    val part = parts[i]
                    span(
                        className = if (clicks == null || part == null) "cz-ch" else clicks.classOf(part),
                        style = if (drop > 0) "transform: translateY(${drop}px)" else null,
                        key = key,
                        onMouseDown = if (part == null) null else clicks?.press(part),
                        onMouseEnter = if (part == null) null else clicks?.enter(part),
                        onMouseLeave = if (part == null) null else clicks?.leave,
                    ) {
                        text(Component.literal(char.toString()).withStyle(style))
                    }
                }
            }
        }
    }
}

/** Makes the chars of a [game] line clickable. [partsOf] finds the part of every char, [hovered] is the part under the mouse. */
internal class GameClicks(
    val partsOf: (List<StyledChar>) -> Map<Int, CharPart>,
    private val pick: PartPick,
    private val hovered: String?,
    private val onHover: (String?) -> Unit,
) {
    val leave: (MouseEvent) -> Unit = { onHover(null) }

    fun press(part: CharPart): (MouseEvent) -> Unit = { pick.press(part, it) }

    fun enter(part: CharPart): (MouseEvent) -> Unit = {
        onHover(part.part)
        pick.enter(part)
    }

    fun classOf(part: CharPart): String = classNames(
        "cz-ch cz-hit",
        "cz-hit-hover" to (part.part == hovered),
        "cz-hit-on" to (part.part == pick.section && pick.letters.isEmpty()),
        "cz-hit-letter" to (part.letter != null && part.part == pick.section && part.letter in pick.letters),
    )
}

/** The name of the open section and one line about it. [content] goes between the two. */
internal fun NodeBuilder.title(text: String, hint: String, content: NodeBuilder.() -> Unit = {}) {
    div(className = "cz-section") { +text }
    content()
    div(className = "cz-hint cz-note") { +hint }
}

/** A group that folds away. [summary] shows next to its name, [opened] holds the names of the open ones. */
internal fun NodeBuilder.fold(title: String, summary: String, opened: Set<String>, onToggle: (String) -> Unit, children: NodeBuilder.() -> Unit) {
    details(
        summary = {
            span(className = "cz-fold-title") { +title }
            span(className = "cz-hint cz-fold-summary") { +summary }
        },
        open = title in opened,
        onToggle = { onToggle(title) },
        className = "cz-fold",
        key = "fold-$title",
        children = children,
    )
}

internal fun NodeBuilder.palette(onPick: (String) -> Unit) {
    div(className = "cz-palette") {
        PALETTE.forEach { color -> div(className = "cz-palette-color", style = "background-color: $color", title = color, key = color, onClick = { onPick(color) }) }
    }
}

/**
 * One setting: its name left, the control right. The name fills the free space of the row, so the hint shows on hover
 * over the name and the empty background, not over the control.
 */
internal fun NodeBuilder.row(label: String, hint: String, control: NodeBuilder.() -> Unit) {
    div(className = "cz-row") {
        span(className = "cz-label", title = hint) { +label }
        div(className = "cz-control") { control() }
    }
}
