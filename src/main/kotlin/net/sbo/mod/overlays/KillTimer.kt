package net.sbo.mod.overlays

import net.sbo.mod.diana.RareMob
import net.sbo.mod.diana.RareMobKillTime
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.overlay.Overlay
import net.sbo.mod.utils.overlay.OverlayTextLine
import net.sbo.mod.utils.overlay.onlyInHub
import net.sbo.mod.utils.time.TimeUtil
import java.util.concurrent.TimeUnit

/**
 * Kill Timer Overlay: how long each rare mob you spawned has been alive.
 * After the last one died, its kill time stays for [LINGER_NS].
 * The times come from [RareMobKillTime], the same ones the kill time message uses.
 */
@SboModule
object KillTimer {
    private val LINGER_NS = TimeUnit.SECONDS.toNanos(5L)

    val overlay: Overlay = Overlay(
        "killTimerOverlay", 10.0f, 10.0f,
        exampleView = listOf(OverlayTextLine("§e${RareMob.INQ.label}: §b12.3s"))
    )

    private var shown: List<String> = emptyList()

    fun init() {
        overlay.init()
        overlay.setCondition { RareMobs.killTimerOverlay }
        overlay.onlyInHub()
        Register.onTick {
            if (RareMobs.killTimerOverlay) update()
        }
    }

    private fun update() {
        val now = System.nanoTime()
        val running = RareMobKillTime.runningTimers(now)
        val lines = if (running.isNotEmpty()) {
            running.map { (mob, aliveNs) -> "§e${label(mob)}: §b${TimeUtil.formatTime(aliveNs / 1_000_000L, decimalSeconds = true)}" }
        } else {
            RareMobKillTime.lastKill
                ?.takeIf { now - it.atNs <= LINGER_NS }
                ?.let { listOf("§e${label(it.mob)} killed in §a${it.elapsed}") }
                .orEmpty()
        }
        if (lines == shown) return
        shown = lines
        overlay.setLines(lines.map { OverlayTextLine(it) })
    }

    private fun label(mob: String): String = RareMob.entries.firstOrNull { it.display == mob }?.label ?: mob
}
