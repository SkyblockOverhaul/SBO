package net.sbo.mod.guis.look

import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.img

/** The close button of every SBO window, panel and popup. It looks the same everywhere. Its style is sbo-close in themes.css. */
object CloseButton {
    /** The X icon. It takes the text color of the button. */
    const val ICON = "sbo:ui/themes/close.svg"
}

/** Adds the shared [CloseButton]. [className] only places it in its window. */
fun NodeBuilder.closeButton(className: String? = null, title: String = "Close", onClick: () -> Unit) {
    button(className = listOfNotNull("sbo-close", className).joinToString(" "), title = title, onClick = { onClick() }) {
        img(CloseButton.ICON, className = "sbo-close-icon")
    }
}
