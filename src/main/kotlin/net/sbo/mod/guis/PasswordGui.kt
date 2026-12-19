package net.sbo.mod.guis

import net.minecraft.client.gui.screens.Screen
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.input
import net.sbo.weaveui.core.dsl.useEscapeBack
import net.sbo.weaveui.fabric.WeaveUI
import net.sbo.mod.SBO.mc
import net.sbo.mod.guis.look.SboLook
import net.sbo.mod.guis.look.useSboScale
import net.sbo.mod.guis.look.useSboTheme

/** A password typed here never goes through chat, so it doesn't end up in Minecraft's command_history.txt. */
object PasswordGui {
    private val STYLES = listOf("sbo:ui/confirm/confirm.css", SboLook.STYLE)

    /** Must run on the client thread. Saving an empty field passes "". */
    fun open(title: String, text: String, onSave: (String) -> Unit) {
        val props = Props(title, text, onSave, mc.gui.screen())
        WeaveUI.open(component("Password") { Window(props) }, STYLES, title, vanillaBackground = false)
    }

    private data class Props(val title: String, val text: String, val onSave: (String) -> Unit, val previous: Screen?)

    private val Window = component<Props>("PasswordWindow") { props ->
        useSboScale()
        useSboTheme("confirm")
        useBackgroundBlur(false)
        var password by useState("")

        fun close(save: Boolean) {
            mc.gui.setScreen(ConfirmGui.screenAfter(props.previous))
            if (save) props.onSave(password)
        }
        useEscapeBack { close(false) }

        div(className = "cf-window") {
            div(className = "cf-title") { +props.title }
            if (props.text.isNotEmpty()) div(className = "cf-text") { +props.text }
            input(
                className = "cf-input", type = "password", value = password, autoFocus = true,
                onInput = { password = it.value },
                // Escape would only leave the field, one press should close the window
                onKeyDown = {
                    when (it.key) {
                        "Enter" -> close(true)
                        "Escape" -> {
                            // Or the screen closes the settings it just went back to as well
                            it.preventDefault()
                            it.stopPropagation()
                            close(false)
                        }
                    }
                },
            )
            div(className = "cf-buttons") {
                button(onClick = { close(false) }) { +"Cancel" }
                button(className = "cf-confirm", onClick = { close(true) }) { +"Save" }
            }
        }
    }
}
