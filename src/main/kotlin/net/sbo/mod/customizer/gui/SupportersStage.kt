package net.sbo.mod.customizer.gui

import com.mojang.authlib.GameProfile
import net.minecraft.network.chat.Component
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.entity
import net.sbo.weaveui.fabric.entity.FakePlayer
import net.sbo.mod.customizer.SboCustomizer
import net.sbo.mod.customizer.CustomizerColors
import net.sbo.mod.customizer.CustomizerEffects.animationTimeMillis
import net.sbo.mod.customizer.CustomizerEffect
import net.sbo.mod.customizer.CustomizerLook
import net.sbo.mod.customizer.CustomizerMotion
import net.sbo.mod.customizer.CustomizerPlaces
import net.sbo.mod.customizer.PartColor
import net.sbo.mod.customizer.PlayerCustomizer
import net.sbo.mod.customizer.TeamTagPlace
import net.sbo.mod.utils.data.DataManager
import java.util.UUID
import kotlin.math.roundToInt

/** [changes] only makes the stage draw again after a setting changed. */
internal data class SupportersStageProps(val textSizes: TextSizes, val changes: Int, val hoveredPlayer: String?)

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

internal val SupportersStage = component<SupportersStageProps>("CustomizerSupportersStage") { (textSizes, changes, hoveredPlayer) ->
    val model = useMemo { FakePlayer.of(GameProfile(UUID.fromString(SAMPLE_CUSTOMIZER.uuid), SAMPLE_NAME)) }
    val frame = useState(-1L)
    val list = SboCustomizer.byName
    val preview = useMemo(hoveredPlayer, changes, list) { SupporterPreview(hoveredPlayer) }
    useInterval(FRAME_MS) {
        if (preview.moving || list !== SboCustomizer.byName) frame.value = animationTimeMillis() / FRAME_MS
    }

    val modelHeight = if (hoveredPlayer == null) MODEL_HEIGHT else 108f
    div(className = "cz-stage cz-supporters-stage") {
        div(className = if (hoveredPlayer == null) "cz-scene" else "cz-scene cz-bl-scene") {
            div(className = "cz-figure") {
                preview.stat()?.let { stat ->
                    div(className = "cz-nametag", style = textSize(textSizes.tag)) { game(stat) }
                }
                div(className = "cz-nametag", style = textSize(preview.nameScale(textSizes.name))) { game(preview.head()) }
                if (model != null) {
                    entity(
                        model,
                        className = "cz-model",
                        style = "height: ${(modelHeight * preview.size / MODEL_MAX_SIZE).roundToInt().coerceAtLeast(4)}px",
                        followMouse = true,
                    )
                }
            }
            div(className = "cz-ground")
        }
        if (hoveredPlayer == null) {
            val data = DataManager.sboData
            div(className = "cz-lines") {
                div(className = "cz-line cz-line-tab") { game(preview.tab()) }
                div(className = "cz-line cz-line-chat") { game(preview.sender()) }
                if (data.customizerNamesInChat != SboCustomizer.NAMES_OFF) {
                    div(className = "cz-line cz-line-chat") { game(preview.lobby()) }
                    if (data.customizerReplaceEverywhere) div(className = "cz-line") { game(preview.menu()) }
                }
            }
            div(className = "cz-hint cz-status") { +preview.status }
        } else {
            div(className = "cz-lines cz-supporter-lines") {
                previewLine("Tab list", preview.tab(), "cz-line-tab")
                previewLine("Chat sender", preview.sender())
                previewLine("Party chat", preview.party())
                previewLine("Guild chat", preview.guild())
                previewLine("Mention by another player", preview.mention())
                previewLine("Lobby announcement", preview.lobby())
                previewLine("Menus and scoreboard", preview.menu(), "cz-line-tab")
            }
            div(className = "cz-hint cz-status", title = preview.status) { +preview.status }
        }
    }
}

private fun NodeBuilder.previewLine(label: String, line: Component, style: String = "cz-line-chat") {
    div(className = "cz-line $style", title = label) { game(line) }
}
