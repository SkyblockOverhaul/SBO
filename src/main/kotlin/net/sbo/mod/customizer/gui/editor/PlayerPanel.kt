package net.sbo.mod.customizer.gui.editor

import java.util.Locale
import kotlin.math.roundToInt
import net.sbo.mod.customizer.data.CustomizerLook
import net.sbo.mod.customizer.data.CustomizerSettings
import net.sbo.mod.customizer.data.OwnCustomizerResponse
import net.sbo.mod.customizer.gui.row
import net.sbo.mod.customizer.gui.title
import net.sbo.mod.utils.data.DataManager
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.slider
import net.sbo.weaveui.core.dsl.switch

/** Your player. The size snaps to the backend's steps; 1 is the normal size and is not saved. */
internal fun NodeBuilder.playerPanel(
    customizer: OwnCustomizerResponse,
    settings: CustomizerSettings,
    onEdit: (CustomizerSettings, String?) -> Unit,
) {
    val sizes = customizer.sizes
    val look = settings.look ?: CustomizerLook()
    title("Player", "Only your model changes, never your hitbox.")
    if (sizes != null) {
        row("Size", "How big others with SBO see you.") {
            div(className = "cz-inline") {
                slider(
                    value = look.scale,
                    onChange = { v ->
                        val size = ((v / sizes.step).roundToInt() * sizes.step * 100f).roundToInt() / 100f
                        onEdit(settings.copy(look = look.copy(size = size.coerceIn(sizes.min, sizes.max).takeUnless { it == 1f })), "size")
                    },
                    min = sizes.min,
                    max = sizes.max,
                    step = sizes.step,
                    showValue = true,
                    format = { "%.2fx".format(Locale.ROOT, it) },
                    className = "cz-slider",
                )
                button(disabled = look.size == null, title = "Normal size", onClick = { onEdit(settings.copy(look = look.copy(size = null)), null) }) { +"Reset" }
            }
        }
    } else {
        div(className = "cz-hint cz-note") { +"The SBO server does not support player sizes yet." }
    }
    div(className = "cz-block") { OwnView() }
}

/** Only on this PC, so it changes right away without saving. */
private val OwnView = component("CustomizerOwnView") {
    var inF5 by useState(DataManager.sboData.customizerOwnInF5)
    row("Show me in F5", "See your own name tag and customizer in third person. Only on this PC, changes right away.") {
        switch(checked = inF5, onChange = {
            inF5 = it.checked
            DataManager.sboData.customizerOwnInF5 = it.checked
            DataManager.sboData.save()
        })
    }
}
