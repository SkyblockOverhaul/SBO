package net.sbo.mod.customizer.gui.supporters

import com.mojang.authlib.GameProfile
import java.util.UUID
import net.minecraft.network.chat.Component
import net.sbo.mod.customizer.SboCustomizer
import net.sbo.mod.customizer.data.CustomizerColors
import net.sbo.mod.customizer.data.CustomizerEffect
import net.sbo.mod.customizer.data.CustomizerLook
import net.sbo.mod.customizer.data.CustomizerMotion
import net.sbo.mod.customizer.data.CustomizerPlaces
import net.sbo.mod.customizer.data.PartColor
import net.sbo.mod.customizer.data.PlayerCustomizer
import net.sbo.mod.customizer.data.TeamTagPlace
import net.sbo.mod.customizer.gui.game
import net.sbo.mod.customizer.gui.stage.FRAME_MS
import net.sbo.mod.customizer.gui.stage.modelStyle
import net.sbo.mod.customizer.gui.stage.placeSwitch
import net.sbo.mod.customizer.gui.textSize
import net.sbo.mod.customizer.render.CustomizerEffects.animationTimeMillis
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.entity
import net.sbo.weaveui.fabric.entity.FakePlayer

/** [changes] only makes the stage draw again after a setting changed. [player] is a picked name from the blacklist. */
internal data class SupportersStageProps(
    val textSizes: TextSizes,
    val changes: Int,
    val player: String?,
    val windowHeight: Float,
    val place: String,
    val onPlace: (String) -> Unit,
)

private const val SAMPLE_NAME = "SkyblockOverhaul"
/** Below 1x like every allowed size. A larger model pushes the name tags out of the stage. */
internal const val SAMPLE_SIZE = 0.75f

/** Moving colors, letters, symbols, bold and a size, so every setting on Supporters changes something. */
internal val SAMPLE_CUSTOMIZER = PlayerCustomizer(
    uuid = "00000000-0000-4000-8000-00000000005b",
    name = SAMPLE_NAME,
    rank = "supporter",
    color = "#55FFFF",
    label = "Mythos Kills",
    value = "12,345",
    places = CustomizerPlaces(
        logo = TeamTagPlace.ALL.toList(), name = TeamTagPlace.ALL.toList(), level = TeamTagPlace.LEVEL.toList(),
        rank = TeamTagPlace.ALL.toList(), stat = listOf(TeamTagPlace.HEAD),
    ),
    colors = CustomizerColors(
        stat = PartColor("#FFAA00"),
        name = PartColor("#55FFFF", to = "#FF55FF", effect = CustomizerEffect.WAVE, motion = CustomizerMotion.WAVY, bold = true, before = "★", after = "★"),
        level = PartColor("#FFFF55"),
        rank = PartColor("#FF5555", effect = CustomizerEffect.PULSE),
    ),
    look = CustomizerLook(size = SAMPLE_SIZE),
)

internal val SupportersStage = component<SupportersStageProps>("CustomizerSupportersStage") { (textSizes, changes, player, windowHeight, place, onPlace) ->
    val model = useMemo { FakePlayer.of(GameProfile(UUID.fromString(SAMPLE_CUSTOMIZER.uuid), SAMPLE_NAME)) }
    val frame = useState(-1L)
    val list = SboCustomizer.byName
    val preview = useMemo(player, changes, list) { SupporterPreview(player) }
    useInterval(FRAME_MS) {
        if (preview.moving || list !== SboCustomizer.byName) frame.value = animationTimeMillis() / FRAME_MS
    }

    div(className = "cz-stage") {
        div(className = "cz-scene") {
            div(className = "cz-figure") {
                preview.stat()?.let { stat ->
                    div(className = "cz-nametag", style = textSize(textSizes.tag)) { game(stat) }
                }
                div(className = "cz-nametag", style = textSize(preview.nameScale(textSizes.name))) { game(preview.head()) }
                if (model != null) entity(model, className = "cz-model", style = modelStyle(windowHeight, preview.size), followMouse = true)
            }
            div(className = "cz-ground")
        }
        placeSwitch(place, onPlace, preview.status)
        div(className = "cz-strip cz-strip-$place cz-strip-lines") {
            when (place) {
                TeamTagPlace.TAB -> previewLine("Tab list", preview.tab(), "cz-line-tab")
                TeamTagPlace.CHAT -> {
                    previewLine("Chat sender", preview.sender())
                    previewLine("Party chat", preview.party())
                    previewLine("Guild chat", preview.guild())
                    previewLine("Mention by another player", preview.mention())
                    previewLine("Lobby announcement", preview.lobby())
                    previewLine("Menus and scoreboard", preview.menu(), "cz-line-tab")
                }
                else -> previewLine("Above heads", preview.head(), "cz-line-head")
            }
        }
    }
}

private fun NodeBuilder.previewLine(label: String, line: Component, style: String = "cz-line-chat") {
    div(className = "cz-line $style", title = label) { game(line) }
}
