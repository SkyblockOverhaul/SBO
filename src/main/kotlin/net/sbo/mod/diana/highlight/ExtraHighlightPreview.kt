package net.sbo.mod.diana.highlight

import com.google.common.collect.ImmutableMultimap
import com.mojang.authlib.GameProfile
import com.mojang.authlib.properties.Property
import com.mojang.authlib.properties.PropertyMap
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.RareMob
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.entity
import net.sbo.weaveui.fabric.entity.FakePlayer
import java.util.Base64
import java.util.UUID

private const val REFRESH_MS = 50L

/**
 * A model of [mob] with its Hypixel skin for previews, null without a world. Each mob has its own id, so the skin
 * cache keeps them apart. Also used by the rare mob previews of the settings.
 */
internal fun rareMobModel(mob: RareMob): FakePlayer? {
    val textures = Base64.getEncoder().encodeToString("""{"textures":{"SKIN":{"url":"${mob.skinUrl}"}}}""".toByteArray())
    val properties = PropertyMap(ImmutableMultimap.of("textures", Property("textures", textures)))
    return FakePlayer.of(GameProfile(UUID(0L, mob.ordinal.toLong()), mob.label, properties))
}

private data class Look(val rgb: Int, val style: ExtraHighlightStyle, val fill: Int, val outline: Int, val tracers: Boolean, val tracerWidth: Int)

private fun currentLook(): Look = Look(
    RareMobs.ExtraHighlightColor and 0xFFFFFF, RareMobs.extraHighlightStyle, RareMobs.extraHighlightFill, RareMobs.extraHighlightLineWidth,
    RareMobs.extraHighlightTracers != ExtraHighlightTracers.OFF, RareMobs.extraHighlightTracerWidth,
)

/** Looks for changes itself, the settings screen isn't drawn again while a slider moves. */
internal val ExtraHighlightPreview = component("ExtraHighlightPreview") {
    val model = useMemo { rareMobModel(RareMob.INQ) }
    var look by useState(currentLook())
    useInterval(REFRESH_MS) { currentLook().let { if (it != look) look = it } }

    div(className = "extra-highlight-stage") {
        div(className = "extra-highlight-ground")
        if (model == null) {
            div(className = "extra-highlight-note") { +"Join a world to see the preview." }
            return@div
        }
        val color = "rgb(${look.rgb shr 16 and 0xFF}, ${look.rgb shr 8 and 0xFF}, ${look.rgb and 0xFF})"
        div(className = "extra-highlight-scene") {
            entity(model, className = "extra-highlight-model", followMouse = true)
            div(className = "extra-highlight-box") {
                if (look.style.filled) div(className = "extra-highlight-fill", style = "background-color: $color; opacity: ${look.fill / 100f}")
                if (look.style.outlined) edges(look.style, color, pixels(look.outline))
            }
            if (look.tracers) {
                val width = pixels(look.tracerWidth)
                div(className = "extra-highlight-tracer", style = "height: ${width}px; margin-top: ${-width / 2}px; background-color: $color")
            }
            div(className = "extra-highlight-crosshair") { +"+" }
        }
    }
}

private fun pixels(width: Int): Float = width / mc.window.guiScale.toFloat()

private fun NodeBuilder.edges(style: ExtraHighlightStyle, color: String, width: Float) {
    if (style.edgePart >= 0.5f) {
        div(className = "extra-highlight-outline", style = "border: ${width}px solid $color")
        return
    }
    val part = "${style.edgePart * 100}%"
    for (vertical in listOf("top", "bottom")) for (horizontal in listOf("left", "right")) {
        div(className = "extra-highlight-corner", style = "$vertical: 0; $horizontal: 0; width: $part; height: ${width}px; background-color: $color")
        div(className = "extra-highlight-corner", style = "$vertical: 0; $horizontal: 0; width: ${width}px; height: $part; background-color: $color")
    }
}
