package net.sbo.mod.customizer.gui.supporters

import java.util.Locale
import kotlin.math.roundToInt
import net.sbo.mod.customizer.SboCustomizer
import net.sbo.mod.customizer.gui.fold
import net.sbo.mod.customizer.gui.row
import net.sbo.mod.customizer.gui.title
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.configs.sbo.SboData
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.select
import net.sbo.weaveui.core.dsl.slider
import net.sbo.weaveui.core.dsl.switch

internal data class TextSizes(val tag: Float, val name: Float)

internal data class SupportersProps(
    val textSizes: TextSizes,
    val onTextSizes: (TextSizes) -> Unit,
    val onChanged: () -> Unit,
    val previewed: String?,
    val onPreview: (String?) -> Unit,
)

internal val Supporters = component<SupportersProps>("CustomizerSupporters") { (textSizes, onTextSizes, onChanged, previewed, onPreview) ->
    val data = DataManager.sboData
    var inTab by useState(data.customizerInTab)
    var inChat by useState(data.customizerInChat)
    var namesInChat by useState(data.customizerNamesInChat)
    var namesRank by useState(data.customizerNamesRank)
    var namesTag by useState(data.customizerNamesTag)
    var everywhere by useState(data.customizerReplaceEverywhere)
    var colors by useState(data.customizerAnimationsOfOthers)
    var motion by useState(data.customizerMotionOfOthers)
    var tabAnimations by useState(data.customizerAnimationsInTab)
    var chatAnimations by useState(data.customizerAnimationsInChat)
    var looks by useState(data.customizerLooksOfOthers)
    var sizes by useState(data.customizerSizesOfOthers)
    var headColors by useState(!data.customizerPlainHeads)
    var offInRuns by useState(data.customizerHideInRuns)
    var opened by useState(setOf("Name Blacklist"))

    fun saved(relook: Boolean = false) {
        data.save()
        if (relook) SboCustomizer.relook()
        onChanged()
    }

    title("Other Supporters", "How they look on your screen. Changes apply right away, on this PC only.")
    val allOff = !inTab && !inChat && namesInChat == SboCustomizer.NAMES_OFF && !everywhere && !colors && !motion && !tabAnimations &&
        chatAnimations == SboCustomizer.NAMES_OFF && !looks && !sizes && !headColors && offInRuns
    div(className = "cz-inline cz-note") {
        button(className = if (allOff) "cz-primary" else "cz-danger", onClick = {
            val defaults = SboData()
            inTab = allOff; inChat = allOff; everywhere = allOff && defaults.customizerReplaceEverywhere
            namesInChat = if (allOff) defaults.customizerNamesInChat else SboCustomizer.NAMES_OFF
            chatAnimations = if (allOff) defaults.customizerAnimationsInChat else SboCustomizer.NAMES_OFF
            colors = allOff; motion = allOff; tabAnimations = allOff; looks = allOff; sizes = allOff; headColors = allOff; offInRuns = !allOff
            data.customizerInTab = inTab; data.customizerInChat = inChat; data.customizerReplaceEverywhere = everywhere
            data.customizerNamesInChat = namesInChat; data.customizerAnimationsInChat = chatAnimations
            data.customizerAnimationsOfOthers = colors; data.customizerMotionOfOthers = motion; data.customizerAnimationsInTab = tabAnimations
            data.customizerLooksOfOthers = looks; data.customizerSizesOfOthers = sizes
            data.customizerPlainHeads = !headColors; data.customizerHideInRuns = offInRuns
            saved(relook = true)
        }) { +if (allOff) "Turn Everything On" else "Turn Everything Off" }
    }
    fun NodeBuilder.group(title: String, summary: String, children: NodeBuilder.() -> Unit) =
        fold(title, summary, opened, { opened = if (it in opened) opened - it else opened + it }, children)

    group("Name Blacklist", data.customizerBlacklist.size.takeIf { it > 0 }?.toString() ?: "Empty") {
        BlacklistPanel(BlacklistProps(data.customizerBlacklist, previewed, onPreview) {
            data.customizerBlacklist = it
            saved(relook = true)
        })
    }
    group("Above Heads", if (headColors) "On" else "Plain") {
        row("Colors and Effects", "Off removes the logo and all colors, effects and symbols above their head. Their stat line stays in plain white.") {
            switch(checked = headColors, onChange = { headColors = it.checked; data.customizerPlainHeads = !it.checked; saved(relook = true) })
        }
        row("Logo Line", "Text size of the logo and stat line. For every supporter, yours too.") {
            textSizeSlider(textSizes.tag) { onTextSizes(textSizes.copy(tag = it)); data.customizerLineSize = it; saved() }
        }
        row("Name Line", "Text size of the name with rank and level. For every supporter, yours too.") {
            textSizeSlider(textSizes.name) { onTextSizes(textSizes.copy(name = it)); data.customizerNameSize = it; saved() }
        }
    }
    group("Tab List", onOff(inTab)) {
        row("Show in Tab List", "Off shows them like everyone else there.") {
            switch(checked = inTab, onChange = { inTab = it.checked; data.customizerInTab = it.checked; saved() })
        }
        row("Animate", "Moving colors in the tab list. Off also stops your own there.") {
            switch(checked = tabAnimations, onChange = { tabAnimations = it.checked; data.customizerAnimationsInTab = it.checked; saved(relook = true) })
        }
    }
    group("Chat", onOff(inChat)) {
        row("Show in Chat", "Their look when they write in chat.") {
            switch(checked = inChat, onChange = { inChat = it.checked; data.customizerInChat = it.checked; saved() })
        }
        row("Animate", "Whose customizers move in chat. Everyone still follows Moving colors and Moving letters.") {
            select(value = chatAnimations, onChange = { chatAnimations = it.value; data.customizerAnimationsInChat = it.value; saved() }, className = "cz-select") {
                option(SboCustomizer.NAMES_OFF, "Nobody")
                option(SboCustomizer.NAMES_OWN, "Only mine")
                option(SboCustomizer.NAMES_ALL, "Everyone")
            }
        }
        row("Names in Messages", "Also color names someone writes in a message, not only the sender.") {
            select(value = namesInChat, onChange = { namesInChat = it.value; data.customizerNamesInChat = it.value; saved() }, className = "cz-select") {
                option(SboCustomizer.NAMES_OFF, "Off")
                option(SboCustomizer.NAMES_OWN, "Only mine")
                option(SboCustomizer.NAMES_ALL, "Everyone")
            }
        }
        if (namesInChat != SboCustomizer.NAMES_OFF) {
            row("Ranks in Messages", "Style ranks like [MVP+] before these names in chat, lobby joins and party invites. Uses each player's chat rank style.") {
                switch(checked = namesRank, onChange = { namesRank = it.checked; data.customizerNamesRank = it.checked; saved(relook = true) })
            }
            row("Tags on Them", "Show their tag in front of those names.") {
                switch(checked = namesTag, onChange = { namesTag = it.checked; data.customizerNamesTag = it.checked; saved() })
            }
            row("Outside of Chat", "Also color those names in menus, the scoreboard, titles and signs.") {
                switch(checked = everywhere, onChange = { everywhere = it.checked; data.customizerReplaceEverywhere = it.checked; saved() })
            }
        }
    }
    group("Everywhere", "") {
        row("Moving Colors", "Wave, pulse, chroma and the other color effects.") {
            switch(checked = colors, onChange = { colors = it.checked; data.customizerAnimationsOfOthers = it.checked; saved(relook = true) })
        }
        row("Moving Letters", "Wavy, bounce, shake and glitch letters.") {
            switch(checked = motion, onChange = { motion = it.checked; data.customizerMotionOfOthers = it.checked; saved(relook = true) })
        }
        row("Symbols and Styles", "Symbols next to their names and bold, italic, underlined or struck text.") {
            switch(checked = looks, onChange = { looks = it.checked; data.customizerLooksOfOthers = it.checked; saved(relook = true) })
        }
        row("Player Sizes", "The model size they picked.") {
            switch(checked = sizes, onChange = { sizes = it.checked; data.customizerSizesOfOthers = it.checked; saved() })
        }
        row("Turn Off in Instances", "Hides them completely in Dungeons and Kuudra runs.") {
            switch(checked = offInRuns, onChange = { offInRuns = it.checked; data.customizerHideInRuns = it.checked; saved(relook = true) })
        }
    }
}

private fun onOff(on: Boolean) = if (on) "On" else "Off"

/** Snaps to the steps, so the saved value stays a clean number. */
private fun NodeBuilder.textSizeSlider(value: Float, onChange: (Float) -> Unit) {
    div(className = "cz-inline") {
        slider(
            value = value,
            onChange = { v ->
                val size = ((v / SboCustomizer.TEXT_SIZE_STEP).roundToInt() * SboCustomizer.TEXT_SIZE_STEP * 100f).roundToInt() / 100f
                onChange(size.coerceIn(SboCustomizer.MIN_TEXT_SIZE, SboCustomizer.MAX_TEXT_SIZE))
            },
            min = SboCustomizer.MIN_TEXT_SIZE,
            max = SboCustomizer.MAX_TEXT_SIZE,
            step = SboCustomizer.TEXT_SIZE_STEP,
            showValue = true,
            format = { "%.2fx".format(Locale.ROOT, it) },
            className = "cz-slider",
        )
        button(disabled = value == 1f, title = "Normal size", onClick = { onChange(1f) }) { +"Reset" }
    }
}
