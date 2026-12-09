package net.sbo.mod.guis

import com.mojang.blaze3d.platform.InputConstants
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.minecraft.client.gui.screens.Screen
import net.sbo.guilib.fabric.GuiLibScreen
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.utils.events.annotations.SboModule
import java.util.WeakHashMap

/**
 * Escape on an SBO screen that was opened from another SBO screen goes back to that one. The close button still
 * closes everything. A screen opened from the game, chat or a screen of another mod closes on Escape as before.
 *
 * Going back sets the old screen again. A GuiLib screen renders itself new when it opens again, with the same props.
 */
@SboModule
object ScreenBack {
    /** The SBO screen each screen goes back to. */
    private val parents: MutableMap<Screen, Screen> = WeakHashMap()

    fun init() {
        // Fabric drops the listeners of a screen when it initializes again: on a resize and when going back to it
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen in parents) listenForEscape(screen)
        }
    }

    /**
     * Runs [open], which sets a screen and returns it. Escape on it goes back to the screen that was open before,
     * when that one is an SBO screen.
     *
     * A screen with the same title as one further back replaces that one. So the hub opened from the back button of
     * the settings goes back to what was before the hub, not to the settings.
     */
    fun <S : Screen> open(open: () -> S): S {
        val before = mc.gui.screen()
        val screen = open()
        val parent = (before as? GuiLibScreen)?.let { parentFor(screen, it) }
        if (parent == null || parent === screen) {
            parents.remove(screen)
        } else if (parents.put(screen, parent) == null) {
            listenForEscape(screen)
        }
        return screen
    }

    /** [before] or, when [screen] is already in the way back, the screen before that one. */
    private fun parentFor(screen: Screen, before: Screen): Screen? {
        var step: Screen? = before
        while (step != null) {
            if (step.title.string == screen.title.string) return parents[step]
            step = parents[step]
        }
        return before
    }

    /** Escape that only closes a modal or leaves an input keeps the screen open, so only a closed screen goes back. */
    private fun listenForEscape(screen: Screen) {
        ScreenKeyboardEvents.allowKeyPress(screen).register { _, key ->
            if (key.key == InputConstants.KEY_ESCAPE) {
                mc.schedule {
                    val parent = parents[screen]
                    if (mc.gui.screen() == null && parent != null) mc.gui.setScreen(parent)
                }
            }
            true
        }
    }
}
