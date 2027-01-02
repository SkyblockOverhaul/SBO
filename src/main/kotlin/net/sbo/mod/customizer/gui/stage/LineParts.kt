package net.sbo.mod.customizer.gui.stage

import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.sbo.mod.customizer.data.CustomizerPart
import net.sbo.mod.utils.chat.ChatUtils.forEachStyledPart

/** What a char of a preview line belongs to. [letter] is its place in the name, null for every other part and for a [symbol]. */
internal data class CharPart(val part: String, val letter: Int? = null, val symbol: Boolean = false)

/** One char of a line with its style. */
internal data class StyledChar(val char: Char, val style: Style)

private val LEVEL = Regex("""\[\d+]""")
private val RANK = Regex("""\[[A-Z]+\+*]""")
/** A space stands between a part and its symbols. */
private const val SYMBOL_GAP = 2

internal fun charsOf(line: Component): List<StyledChar> = buildList {
    line.forEachStyledPart { style, text -> text.forEach { add(StyledChar(it, style)) } }
}

/**
 * The parts in a preview line of the player [name] by the place of their chars. [symbolsOf] gives the symbols in front
 * of and behind a part. Without it symbols belong to no part.
 */
internal fun partsOf(
    chars: List<StyledChar>, name: String, tag: String?, symbolsOf: (String) -> Pair<String?, String?> = { null to null },
): Map<Int, CharPart> {
    val text = String(CharArray(chars.size) { chars[it].char })
    val out = HashMap<Int, CharPart>()
    fun mark(range: IntRange?, part: String): Int {
        if (range == null) return -1
        range.forEach { out[it] = CharPart(part) }
        val (before, after) = symbolsOf(part)
        for ((at, symbol) in listOf(range.first - SYMBOL_GAP to before, range.last + SYMBOL_GAP to after)) {
            if (symbol != null && text.getOrNull(at)?.toString() == symbol) out[at] = CharPart(part, symbol = true)
        }
        return range.last
    }
    val level = mark(LEVEL.find(text)?.range, CustomizerPart.LEVEL)
    val rank = mark(RANK.find(text)?.range, CustomizerPart.RANK)
    val tagStart = tag?.let { text.indexOf("[$it]") } ?: -1
    val tagEnd = mark(if (tagStart < 0) null else tagStart..tagStart + tag.orEmpty().length + 1, CustomizerPart.TAG)
    val nameStart = text.indexOf(name, maxOf(level, rank, tagEnd) + 1)
    if (nameStart < 0) return out
    mark(nameStart..<nameStart + name.length, CustomizerPart.NAME)
    name.indices.forEach { out[nameStart + it] = CharPart(CustomizerPart.NAME, it) }
    return out
}

internal fun componentOf(chars: List<StyledChar>): Component = Component.empty().also { line ->
    chars.forEach { line.append(Component.literal(it.char.toString()).withStyle(it.style)) }
}
