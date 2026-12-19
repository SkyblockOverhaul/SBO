package net.sbo.mod.settings.previews

import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.animal.feline.Cat
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.RareMob
import net.sbo.mod.diana.highlight.rareMobModel
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.weaveui.core.dom.ComponentType
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.entity
import net.sbo.weaveui.fabric.entity.FakePlayer

private const val OPAQUE = 0xFF000000.toInt()
private const val NO_WORLD = "Join a world to see the preview."

/** The tab names of the rare mobs, the full names do not fit. */
private val SHORT_NAMES = mapOf(RareMob.INQ to "Inq", RareMob.MANTICORE to "Manti", RareMob.KING to "King", RareMob.SPHINX to "Sphinx")

/** [rgb] as the glow of an entity element, null while the highlight is off. */
private fun glowOf(on: Boolean, rgb: Int): Int? = if (on) OPAQUE or (rgb and 0xFFFFFF) else null

private fun NodeBuilder.highlightBox(className: String, color: Int) {
    val width = 2.5f / mc.window.guiScale.toFloat()
    div(className = className, style = "border: ${width}px solid ${cssColor(color)}")
}

private fun NodeBuilder.note(text: String) {
    div(className = "sp-note") { +text }
}

/** Highlight Rare Mobs: the mob picked in the tabs with its Hypixel skin and its glow color. */
internal val RareMobGlowPreview: ComponentType<Unit> = component("RareMobGlowPreview") {
    val models = useMemo { RareMob.entries.associateWith(::rareMobModel) }
    var picked by useState(RareMob.INQ)
    val model = models[picked]
    val simple = useLive { RareMobs.simpleMobHighlight }
    val glow = useLive { glowOf(RareMobs.HighlightRareMobs, picked.glowColor) }
    div(className = "sp-tabs") {
        RareMob.entries.forEach { mob ->
            button(className = if (mob == picked) "sp-tab on" else "sp-tab", onClick = { picked = mob }) { +SHORT_NAMES.getValue(mob) }
        }
    }
    stage("sp-glow") {
        if (model == null) return@stage note(NO_WORLD)
        div(className = "sp-scene") {
            entity(model, className = "sp-glow-model", followMouse = true, glow = if (simple) null else glow)
            if (simple && glow != null) highlightBox("sp-glow-box", glow)
        }
    }
}

/** An id no real entity has. The renderer reads the id, a cat that is never added to the world has none. */
private const val LYNX_ID = -1_000_000_000

/** A cat like the Siamese Lynx for previews, null without a world. */
private fun lynxModel(): Cat? = mc.level?.let { level -> EntityTypes.CAT.create(level, EntitySpawnReason.LOAD)?.apply { id = LYNX_ID } }

/** Highlight Siamese Lynx: a cat with the glow color of the Lynx you can hit. */
internal val LynxGlowPreview: ComponentType<Unit> = component("LynxGlowPreview") {
    val model = useMemo { lynxModel() }
    val simple = useLive { RareMobs.simpleMobHighlight }
    val glow = useLive { glowOf(RareMobs.highlightLynx, RareMobs.lynxGlowColor) }
    stage("sp-glow") {
        if (model == null) return@stage note(NO_WORLD)
        div(className = "sp-scene") {
            entity(model, className = "sp-lynx-model", followMouse = true, glow = if (simple) null else glow)
            if (simple && glow != null) highlightBox("sp-lynx-box", glow)
        }
    }
}

/** The opacity of players close to a rare mob, null while Fade Players Near Rare Mobs is off. */
private fun fadedOpacity(): Float? = if (RareMobs.fadePlayersNearRareMobs) RareMobs.fadedPlayerOpacity / 100f else null

/**
 * Fade Players Near Rare Mobs: an Inquisitor with a player inside the Range on the left and one outside it on the
 * right. Only the player inside gets the faded opacity, at 0 it is gone.
 */
internal val FadePlayersPreview: ComponentType<Unit> = component("FadePlayersPreview") {
    val models = useMemo { Triple(FakePlayer.ofLocalPlayer(), rareMobModel(RareMob.INQ), FakePlayer.ofLocalPlayer()) }
    val opacity = useLive(::fadedOpacity)
    val range = useLive { RareMobs.fadePlayersRange }
    val (near, mob, far) = models
    stage("sp-fade") {
        if (near == null || mob == null || far == null) return@stage note(NO_WORLD)
        div(className = "sp-scene") {
            entity(near, className = "sp-fade-near", lookX = 40f, style = opacity?.let { "opacity: $it" })
            entity(mob, className = "sp-fade-mob", followMouse = true)
            entity(far, className = "sp-fade-far", lookX = -60f)
            div(className = "sp-fade-label near") { +"${range}m range" }
            div(className = "sp-fade-label far") { +"farther" }
        }
    }
}
