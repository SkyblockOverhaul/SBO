package net.sbo.mod.utils.overlay

import net.minecraft.client.gui.Font
import net.minecraft.locale.Language
import net.minecraft.network.chat.FormattedText
import net.minecraft.util.FormattedCharSequence
import net.sbo.mod.utils.render.FontMetrics

/** A label whose visual order and width are computed only when first needed or after a change. */
internal class CachedOverlayText(text: String) {
    var text = text
        set(value) {
            if (field == value) return
            field = value
            cachedLanguage = null
        }

    private var cachedLanguage: Language? = null
    private var cachedOrder = FormattedCharSequence.EMPTY
    private var measuredFont: Font? = null
    private var measuredFontGeneration = -1
    private var measuredWidth = 0

    val orderedText: FormattedCharSequence
        get() {
            val language = Language.getInstance()
            if (language !== cachedLanguage) {
                cachedOrder = language.getVisualOrder(FormattedText.of(text))
                cachedLanguage = language
                measuredFont = null
            }
            return cachedOrder
        }

    fun width(font: Font): Int {
        val ordered = orderedText
        val generation = FontMetrics.generation
        if (font !== measuredFont || generation != measuredFontGeneration) {
            measuredWidth = font.width(ordered)
            measuredFont = font
            measuredFontGeneration = generation
        }
        return measuredWidth
    }
}
