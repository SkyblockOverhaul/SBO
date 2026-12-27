package net.sbo.mod.utils.overlay

import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.settings.categories.Trackers.TrackerLook
import net.sbo.tapestry.api.style.ElementStyle
import net.sbo.tapestry.api.style.StylePart
import net.sbo.tapestry.api.style.StyleProp

/**
 * The style options the HUD editor offers for SBO overlays and their CSS.
 * The new look has a Frame, Title and Text tab, the CoA tracker also a Bar tab. Text line overlays only get a Frame,
 * their colors are part of the text. Both looks of a tracker share the saved frame.
 * An unset value keeps the Tracker Look settings, so the defaults shown in the editor follow them.
 */
internal object OverlayStyles {
    private const val FRAME = "frame"
    private const val TITLE = "title"
    private const val TEXT = "text"
    private const val BAR = "bar"

    private const val OUTLINE = "#ffffff59"
    private const val CLEAR = "#0e0e1000"
    private const val GOLD = "#ffb52eff"
    private const val LEGACY_PADDING = 4

    private val legacyParts = listOf(StylePart(FRAME, "Frame", linkedMapOf(
        StyleProp.PADDING to LEGACY_PADDING.toString(), StyleProp.RADIUS to "4", StyleProp.BACKGROUND to CLEAR,
        StyleProp.BORDER_WIDTH to "0", StyleProp.BORDER_COLOR to OUTLINE
    ).withImage()))
    private val legacyKeys = legacyParts[0].props.mapTo(HashSet()) { it.key }

    private fun MutableMap<StyleProp, String>.withImage() = apply {
        this[StyleProp.IMAGE] = ""
        this[StyleProp.IMAGE_MODE] = "stretch"
        this[StyleProp.IMAGE_X] = StyleProp.CENTER.toString()
        this[StyleProp.IMAGE_Y] = StyleProp.CENTER.toString()
        this[StyleProp.SLICE] = StyleProp.DEFAULT_SLICE.toString()
        this[StyleProp.EDGE] = ""
        this[StyleProp.SLICE_FILL] = "true"
        this[StyleProp.SMOOTH] = "false"
    }

    /** The accents of tracker.css and coa.css. */
    private fun accent(tracker: TrackerLook) = when (tracker) {
        TrackerLook.LOOT, TrackerLook.COA -> GOLD
        TrackerLook.MOBS -> "#ff6b6bff"
        TrackerLook.STATS -> "#c77dffff"
        TrackerLook.CHAINS -> "#5ec8ffff"
        TrackerLook.LOOTSHARE -> "#55ffffff"
        TrackerLook.ARCHFIEND -> "#ff7a3dff"
    }

    /** Only the editor menu asks for this, so the parts are built from the current settings each time. */
    fun parts(element: HudElement): List<StylePart> {
        val tracker = (element as? WeaveUIOverlay)?.tracker ?: return legacyParts
        val compact = Trackers.CompactTracker.entries.any { it.name == tracker.name && Trackers.isCompact(it) }
        val background = Trackers.hasBackground(tracker)
        val font = element.style?.font ?: Trackers.fontKey
        val accent = element.style?.accent ?: accent(tracker)
        val parts = mutableListOf(
            StylePart(FRAME, "Frame", linkedMapOf(
                StyleProp.MIN_WIDTH to if (compact) "0" else if (tracker == TrackerLook.COA) "140" else "130",
                StyleProp.PADDING to if (compact) "3" else "5", StyleProp.GAP to "1", StyleProp.RADIUS to "4",
                StyleProp.BACKGROUND to if (background) StyleProp.color(Trackers.boxColor) else CLEAR,
                StyleProp.BORDER_WIDTH to "0", StyleProp.BORDER_COLOR to OUTLINE
            ).withImage()),
            StylePart(TITLE, "Title", linkedMapOf(StyleProp.COLOR to accent(tracker), StyleProp.SIZE to "8"), mapOf(StyleProp.COLOR to "Color")),
            StylePart(TEXT, "Text", linkedMapOf(
                StyleProp.FONT to font, StyleProp.SIZE to if (font == Trackers.MINECRAFT_FONT) "8" else "7", StyleProp.COLOR to "#9a9ca3ff",
                StyleProp.VALUE_COLOR to "#e8e9ecff", StyleProp.DETAIL_COLOR to "#6b6d74ff",
                StyleProp.SHADOW to (!background || Trackers.hasOutline(tracker)).toString()
            ), mapOf(StyleProp.COLOR to "Names"))
        )
        if (tracker == TrackerLook.COA) parts += StylePart(BAR, "Bar", linkedMapOf(
            StyleProp.HEIGHT to "3", StyleProp.RADIUS to "0", StyleProp.BACKGROUND to "#ffffff14",
            StyleProp.FILL_MODE to "solid", StyleProp.FILL to accent, StyleProp.FILL_END to ""
        ), mapOf(StyleProp.BACKGROUND to "Empty"))
        return parts
    }

    /** The CSS of [style], null when nothing is set. Built once per change, drawing only reads the result. */
    fun look(style: ElementStyle?): OverlayLook? {
        if (style.isNullOrEmpty()) return null
        val frame = style[FRAME].orEmpty()
        val title = style[TITLE].orEmpty()
        val text = style[TEXT].orEmpty()
        val bar = style[BAR].orEmpty()
        val accent = title[StyleProp.COLOR.key]?.takeIf(StyleProp::validColor)?.let(StyleProp::argb)?.let(StyleProp::color)
        val font = text[StyleProp.FONT.key]?.takeIf { StyleProp.FONT.css(it).isNotEmpty() }
        val legacy = frame.filterKeys { it in legacyKeys }
        val css = buildString {
            append(StyleProp.css(frame)).append(StyleProp.css(text))
            color("--accent", title, StyleProp.COLOR)
            length("--title-size", title, StyleProp.SIZE)
            color("--value", text, StyleProp.VALUE_COLOR)
            color("--detail", text, StyleProp.DETAIL_COLOR)
            length("--bar-height", bar, StyleProp.HEIGHT)
            length("--bar-radius", bar, StyleProp.RADIUS)
            color("--bar-empty", bar, StyleProp.BACKGROUND)
            fill(bar, accent ?: GOLD)
        }
        val padding = legacy[StyleProp.PADDING.key]?.toIntOrNull()?.coerceIn(StyleProp.PADDING.min, StyleProp.PADDING.max) ?: LEGACY_PADDING
        return OverlayLook(css, font, accent, StyleProp.css(legacy), padding)
    }

    private fun StringBuilder.color(name: String, values: Map<String, String>, prop: StyleProp) {
        val color = values[prop.key]?.let(StyleProp::rgba) ?: return
        append(name).append(": ").append(color).append("; ")
    }

    private fun StringBuilder.length(name: String, values: Map<String, String>, prop: StyleProp) {
        val px = values[prop.key]?.toIntOrNull()?.coerceIn(prop.min, prop.max) ?: return
        append(name).append(": ").append(px).append("px; ")
    }

    /** A gradient without an own end color fades into the darker fill color, like every bar of the editor. */
    private fun StringBuilder.fill(bar: Map<String, String>, accent: String) {
        val stored = bar[StyleProp.FILL.key]
        val gradient = bar[StyleProp.FILL_MODE.key] == "gradient"
        if (stored == null && !gradient) return
        val argb = StyleProp.argb(stored ?: accent) ?: return
        val start = StyleProp.rgba(StyleProp.color(argb))
        append("--bar-fill: ")
        if (gradient) {
            val end = bar[StyleProp.FILL_END.key]?.let(StyleProp::rgba) ?: StyleProp.rgba(StyleProp.color(shade(argb)))
            append("linear-gradient(90deg, ").append(start).append(", ").append(end).append(')')
        } else append(start)
        append("; ")
    }

    private fun shade(argb: Int): Int {
        fun channel(shift: Int) = ((argb ushr shift and 255) * 11 / 20) shl shift
        return argb and -0x1000000 or channel(16) or channel(8) or channel(0)
    }
}
