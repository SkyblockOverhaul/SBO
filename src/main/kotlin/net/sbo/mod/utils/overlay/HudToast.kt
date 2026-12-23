package net.sbo.mod.utils.overlay

import net.sbo.mod.SBO.mc
import net.sbo.mod.guis.look.SboLook
import net.sbo.mod.guis.look.UiScale
import net.sbo.mod.guis.look.useSboTheme
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.render.RenderEvent
import net.sbo.weaveui.core.controls.Toaster
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.fabric.WeaveUIHud

enum class ToastKind(val id: String) {
    INFO("info"), SUCCESS("success"), WARNING("warning"), ERROR("error")
}

internal data class ToastMessage(val message: String, val kind: ToastKind, val title: String, val durationMs: Long)

/** Which toasts wait, which are on screen and until when. All times come from the same steady clock. */
internal class ToastQueue {
    private class Shown(val toast: ToastMessage, val until: Long)

    private val waiting = ArrayDeque<ToastMessage>()
    private val shown = ArrayDeque<Shown>()

    /** A toast that already waits or is on screen is not added again. */
    fun add(toast: ToastMessage, now: Long) {
        if (toast !in waiting && shown.none { it.toast == toast && it.until > now }) waiting += toast
    }

    /** The waiting toasts there is room for, oldest first. They count as on screen from [now] on. */
    fun start(now: Long): List<ToastMessage> {
        if (waiting.isEmpty()) return emptyList()
        shown.removeAll { it.until <= now }
        return List(minOf(waiting.size, MAX_SHOWN - shown.size)) {
            waiting.removeFirst().also { toast -> shown += Shown(toast, now + toast.durationMs) }
        }
    }

    /** Toasts that were not on screen for their whole time wait again, before the others. */
    fun hold(now: Long) {
        if (shown.isEmpty()) return
        waiting.addAll(0, shown.filter { it.until > now }.map { it.toast })
        shown.clear()
    }

    companion object {
        /** WeaveUI drops the oldest toast when a sixth one comes. */
        const val MAX_SHOWN = 5
    }
}

/**
 * The toasts of the SBO windows, shown in game: bottom right above the HUD and open menus, in the player's SBO theme,
 * font and window size. SBO's own windows use `useToast`. While Minecraft loads a texture pack
 * or the HUD is hidden with F1 the toasts wait, also outside a world, so a player who is AFK on the title screen sees
 * them after the next join.
 */
object HudToast {
    /** Like Minecraft's toasts. */
    private const val SHORT_MS = 5000L
    /** For what went wrong or needs the player. */
    private const val LONG_MS = 8000L
    /** Keeps drawing a moment longer so the toast can slide out. */
    private const val SLIDE_OUT_MS = 1000L

    private val STYLES = listOf("sbo:ui/toast/toast.css", SboLook.STYLE)

    internal val Look = component("HudToastLook") { useSboTheme("toast", showProblems = false) }

    private val queue = ToastQueue()
    // Only while toasts are shown, WeaveUI documents can't be made while the game is still starting
    private var hud: WeaveUIHud? = null
    private var drawUntil = Long.MIN_VALUE

    /**
     * Can be called from any thread.
     *
     * @param kind "info", "success", "warning" or "error", it sets the color of the bar on the left
     */
    fun show(
        message: String,
        kind: ToastKind,
        title: String = "SBO",
        durationMs: Long = if (kind == ToastKind.WARNING || kind == ToastKind.ERROR) LONG_MS else SHORT_MS
    ) {
        mc.execute { queue.add(ToastMessage(message, kind, title, durationMs), now()) }
    }

    @SboEvent
    fun onRender(event: RenderEvent) {
        val now = now()
        if (mc.gui.overlay() != null || mc.level == null || mc.gui.hud.isHidden()) return hold(now)
        start(now)
        val hud = hud ?: return
        if (now >= drawUntil) return close()
        val scale = UiScale.resolve(null)?.let { it / mc.window.guiScale } ?: 1f
        event.context.nextStratum()
        hud.draw(event.context, 0f, 0f, scale)
    }

    private fun start(now: Long) {
        val toasts = queue.start(now)
        if (toasts.isEmpty()) return
        val hud = hud ?: WeaveUIHud(STYLES).also { hud = it }
        // A new key reads the theme again, it may have changed while older toasts are still shown
        hud.render { Look(now) }
        toasts.forEach { toast ->
            Toaster.of(hud.root.document).show(toast.message, toast.kind.id, toast.title, toast.durationMs)
            drawUntil = maxOf(drawUntil, now + toast.durationMs + SLIDE_OUT_MS)
        }
    }

    private fun hold(now: Long) {
        queue.hold(now)
        close()
    }

    /** The next toast gets a new document, so it has the styles of the texture packs and no old toast in it. */
    private fun close() {
        hud?.unmount()
        hud = null
        drawUntil = Long.MIN_VALUE
    }

    /** Never jumps, unlike the corrected time of TimeUtil. */
    private fun now(): Long = System.nanoTime() / 1_000_000
}
