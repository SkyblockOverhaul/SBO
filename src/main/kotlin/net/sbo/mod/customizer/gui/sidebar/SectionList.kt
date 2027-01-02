package net.sbo.mod.customizer.gui.sidebar

import java.util.Locale
import net.sbo.mod.customizer.data.CustomizerPart
import net.sbo.mod.customizer.data.CustomizerSettings
import net.sbo.mod.customizer.data.OwnCustomizerResponse
import net.sbo.mod.customizer.gui.ALL_PARTS
import net.sbo.mod.customizer.gui.LOGO
import net.sbo.mod.customizer.gui.PART_LABELS
import net.sbo.mod.customizer.gui.PLAYER
import net.sbo.mod.customizer.gui.SUPPORTERS
import net.sbo.mod.customizer.gui.game
import net.sbo.mod.customizer.gui.hasTag
import net.sbo.mod.customizer.gui.stage.SAMPLE_FRAME_MS
import net.sbo.mod.customizer.gui.stage.componentOf
import net.sbo.mod.customizer.gui.stage.sampleChars
import net.sbo.mod.customizer.gui.stage.useAnimationFrame
import net.sbo.mod.customizer.render.CustomizerEffects
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.classNames
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.img
import net.sbo.weaveui.core.dsl.span

/** [customizer] and [settings] are null without access. Then only Other Supporters can be opened. */
internal data class SectionListProps(
    val customizer: OwnCustomizerResponse?,
    val settings: CustomizerSettings?,
    val section: String,
    val onSection: (String) -> Unit,
)

/** Letters that fit next to the label in the normal size. */
private const val SAMPLE_LETTERS = 11

private fun sampleSize(letters: Int): String? =
    if (letters <= SAMPLE_LETTERS) null else "font-size: ${"%.2f".format(Locale.ROOT, SAMPLE_LETTERS / letters.toFloat())}em"

/** The sections on the left. Every part shows how it looks right now. */
internal val SectionList = component<SectionListProps>("CustomizerSections") { (customizer, settings, section, onSection) ->
    useAnimationFrame(SAMPLE_FRAME_MS, settings != null && ALL_PARTS.any { CustomizerEffects.moves(settings.colorOf(it), it) })
    val samples = if (customizer != null && settings != null) sampleChars(customizer, settings) else emptyMap()

    fun NodeBuilder.entry(id: String, label: String, enabled: Boolean = settings != null, sample: NodeBuilder.() -> Unit = {}) {
        button(className = classNames("cz-nav-entry", "cz-nav-on" to (section == id)), disabled = !enabled, key = "nav-$id", onClick = { onSection(id) }) {
            span(className = "cz-nav-label") { +label }
            div(className = "cz-nav-sample") { sample() }
        }
    }

    div(className = "cz-caption") { +"Your Look" }
    listOf(CustomizerPart.NAME, CustomizerPart.LEVEL, CustomizerPart.RANK, CustomizerPart.TAG).forEach { part ->
        if (part == CustomizerPart.TAG && (customizer == null || !hasTag(customizer))) return@forEach
        entry(part, PART_LABELS.getValue(part)) { samples[part]?.let { div(style = sampleSize(it.size)) { game(componentOf(it)) } } }
    }
    entry(CustomizerPart.STAT, PART_LABELS.getValue(CustomizerPart.STAT)) { img(LOGO, className = "cz-logo") }
    entry(PLAYER, "Player") { settings?.let { span(className = "cz-hint") { +"%.2fx".format(Locale.ROOT, it.look?.scale ?: 1f) } } }
    div(className = "cz-nav-others") {
        div(className = "cz-caption") { +"On Your Screen" }
        entry(SUPPORTERS, "Other Supporters", enabled = true)
    }
}
