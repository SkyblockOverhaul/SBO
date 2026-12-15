package net.sbo.mod.settings.previews

import net.sbo.mod.diana.RareMob
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.utils.Player
import net.sbo.weaveui.core.dom.ComponentType
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.div

private const val TICK_NS = 50_000_000L

/** Ticks without a title between two titles, so a title with no fade starts visibly again. */
private const val PAUSE_TICKS = 20

/** The title right now: its mob and its opacity from 0 to 1. */
private data class Frame(val mob: RareMob, val alpha: Float)

/**
 * Plays the rare mob title with the Fade In, Stay and Fade Out of Spawn Title, the next mob each time. A pause
 * of [PAUSE_TICKS] follows each title. The opacity is counted like Minecraft counts it for titles. Null while
 * Spawn Title is off.
 */
private fun currentFrame(): Frame? {
    if (!RareMobs.rareMobSpawnTitle) return null
    val fadeIn = RareMobs.rareMobTitleFadeInTime
    val stay = RareMobs.rareMobTitleStayTime
    val fadeOut = RareMobs.rareMobTitleFadeOutTime
    val length = fadeIn + stay + fadeOut + PAUSE_TICKS
    val ticks = System.nanoTime() / TICK_NS
    val mob = RareMob.entries[((ticks / length) % RareMob.entries.size).toInt()]
    val tick = (ticks % length).toInt()
    val alpha = when {
        tick < fadeIn -> tick / fadeIn.toFloat()
        tick < fadeIn + stay -> 1f
        tick < fadeIn + stay + fadeOut -> 1f - (tick - fadeIn - stay) / fadeOut.toFloat()
        else -> 0f
    }
    return Frame(mob, (alpha * 20).toInt() / 20f)
}

/** The rare mob spawn title as it fades in, stays and fades out. Its subtitle is the player who found the mob. */
internal val SpawnTitlePreview: ComponentType<Unit> = component("SpawnTitlePreview") {
    val frame = useLive(::currentFrame)
    stage("sp-title") {
        if (frame == null) {
            div(className = "sp-note") { +"Off: no title, the spawn sound still plays." }
            return@stage
        }
        div(className = "sp-title-box", style = "opacity: ${frame.alpha}") {
            gameLine(frame.mob.spawnTitle, "sp-title-main")
            gameLine("§f${Player.accountName()}", "sp-title-sub")
        }
    }
}
