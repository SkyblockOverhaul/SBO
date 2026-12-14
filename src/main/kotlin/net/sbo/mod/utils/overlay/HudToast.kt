package net.sbo.mod.utils.overlay

import net.sbo.mod.SBO.mc
import net.sbo.mod.guis.look.SboLook
import net.sbo.mod.guis.look.UiScale
import net.sbo.mod.guis.look.useSboTheme
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.render.RenderEvent
import net.sbo.mod.utils.time.TimeUtil
import net.sbo.weaveui.core.controls.Toaster
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.fabric.WeaveUIHud

/**
 * The toasts of the SBO windows, shown in game: bottom right above the HUD and open menus, in the player's SBO theme,
 * font and window size. SBO's own windows use `useToast`.
 */
object HudToast {
    /** Keeps drawing a moment longer so the toast can slide out. */
    private const val SLIDE_OUT_MS = 1000L

    private val STYLES = listOf("sbo:ui/toast/toast.css", SboLook.STYLE)

    internal val Look = component("HudToastLook") { useSboTheme("toast", showProblems = false) }

    // Made for the first toast, WeaveUI documents can't be made while the game is still starting
    private var hud: WeaveUIHud? = null
    private var drawUntil = 0L

    /** @param kind "info", "success", "warning" or "error", it sets the color of the bar on the left */
    fun show(message: String, kind: String, title: String, durationMs: Long) {
        val hud = hud ?: WeaveUIHud(STYLES).also { hud = it }
        val now = TimeUtil.currentTimeMillis()
        // A new key reads the theme again, it may have changed since the last toast
        hud.render { Look(now) }
        Toaster.of(hud.root.document).show(message, kind, title, durationMs)
        drawUntil = maxOf(drawUntil, now + durationMs + SLIDE_OUT_MS)
    }

    @SboEvent
    fun onRender(event: RenderEvent) {
        if (TimeUtil.currentTimeMillis() >= drawUntil) return
        val hud = hud ?: return
        val scale = UiScale.resolve(null)?.let { it / mc.window.guiScale } ?: 1f
        event.context.nextStratum()
        hud.draw(event.context, 0f, 0f, scale)
    }
}
