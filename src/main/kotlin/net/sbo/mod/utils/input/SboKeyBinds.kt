package net.sbo.mod.utils.input

//#if MC < 26.3
import com.mojang.blaze3d.platform.InputConstants
//#endif
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.guide.GuideGui
import net.sbo.mod.diana.sphinx.SphinxSolver
import net.sbo.mod.guis.HubGui
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.chat.RetryTag
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.TickEvent
import net.sbo.mod.utils.waypoint.WaypointManager
//#if MC >= 26.3
//$$ import org.lwjgl.sdl.SDLKeyboard
//#endif
import java.util.concurrent.TimeUnit
import net.sbo.mod.settings.categories.Keybinds

/** The SBO keys that work outside of menus, each fires once per press. */
object SboKeyBinds {
    /**
     * @property key the name of the bound key, read from the settings every tick
     * @property cooldownMs the least time between two runs, also when pressed again
     */
    private class Action(val key: () -> String, cooldownMs: Long = 0L, val run: () -> Unit) {
        var held = false
        val cooldownNanos = TimeUnit.MILLISECONDS.toNanos(cooldownMs)
        var lastRunNanos: Long? = null
    }

    private val actions = listOf(
        Action({ Keybinds.rareMobWarpKey }) { WaypointManager.warpToRareMob() },
        Action({ Keybinds.guessWarpKey }) { WaypointManager.warpToGuess() },
        Action({ Keybinds.generalWarpKey }) { WaypointManager.warpBoth() },
        Action({ Keybinds.sendCoordsKey }, cooldownMs = 500L) {
            val playerPos = Player.getLastPosition()
            val text = "x: ${playerPos.x.toInt()}, y: ${playerPos.y.toInt() - 1}, z: ${playerPos.z.toInt()} " // patcher sendcoords format
            Chat.say(text, RetryTag.retries(text))
        },
        Action({ Keybinds.sphinxSolverKey }) { SphinxSolver.solve() },
        Action({ Keybinds.clearRareMobWorldWaypointsKey }) { WaypointManager.removeRareMobAndWorldWaypoints() },
        Action({ Keybinds.dianaGuideKey }) { if (mc.gui.screen() == null) GuideGui.open() },
    )

    @SboEvent
    fun onTick(event: TickEvent) {
        //#if MC >= 26.3
        //$$ // SDL exposes the state of every key through one native call.
        //$$ val keyboardState = if (mc.gui.screen() == null) SDLKeyboard.SDL_GetKeyboardState() else null
        //#endif
        for (action in actions) {
            val down = KeyInput.isDown(action.key()) { key ->
                //#if MC >= 26.3
                //$$ keyboardState != null && keyboardState.get(key).toInt() != 0
                //#else
                InputConstants.isKeyDown(mc.window, key)
                //#endif
            }
            if (down && !action.held) {
                val now = System.nanoTime()
                val lastRun = action.lastRunNanos
                if (lastRun == null || now - lastRun >= action.cooldownNanos) {
                    action.lastRunNanos = now
                    action.run()
                }
            }
            action.held = down
        }
    }

    /**
     * The button KeyBindsScreenMixin adds to Minecraft's Key Binds screen, the SBO keys used to be there.
     *
     * @param screen the Key Binds screen, back in the settings returns to it
     */
    @JvmStatic
    fun controlsButton(screen: Screen): Button =
        Button.builder(Component.translatable("sbo.controls.keybinds")) { HubGui.openSettings(Keybinds) { mc.gui.setScreen(screen) } }
            .tooltip(Tooltip.create(Component.translatable("sbo.controls.keybinds.tooltip")))
            .build()
}
