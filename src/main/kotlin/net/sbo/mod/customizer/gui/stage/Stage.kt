package net.sbo.mod.customizer.gui.stage

import java.util.Locale
import kotlin.math.roundToInt
import net.minecraft.network.chat.Component
import net.sbo.mod.customizer.SboCustomizer
import net.sbo.mod.customizer.data.CustomizerColors
import net.sbo.mod.customizer.data.CustomizerPart
import net.sbo.mod.customizer.data.CustomizerPlaces
import net.sbo.mod.customizer.data.CustomizerSettings
import net.sbo.mod.customizer.data.OwnCustomizerResponse
import net.sbo.mod.customizer.data.PlayerCustomizer
import net.sbo.mod.customizer.data.TeamTagPlace
import net.sbo.mod.customizer.gui.ALL_PARTS
import net.sbo.mod.customizer.gui.GameClicks
import net.sbo.mod.customizer.gui.PART_LABELS
import net.sbo.mod.customizer.gui.PLACES
import net.sbo.mod.customizer.gui.editor.PartPick
import net.sbo.mod.customizer.gui.game
import net.sbo.mod.customizer.gui.hasTag
import net.sbo.mod.customizer.gui.legacyText
import net.sbo.mod.customizer.gui.supporters.TextSizes
import net.sbo.mod.customizer.gui.textSize
import net.sbo.mod.customizer.render.CustomizerEffects
import net.sbo.mod.diana.DianaColors
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.data.DataManager
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.ComponentScope
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.entity
import net.sbo.weaveui.core.dsl.segmented
import net.sbo.weaveui.core.dsl.span
import net.sbo.weaveui.fabric.entity.FakePlayer

/** The preview's rank, the own Hypixel rank is not known. */
internal const val SAMPLE_RANK = "§b[MVP§c+§b] "
internal const val FRAME_MS = 20L
/** The small samples in the section list and the letter tiles move less often than the preview. */
internal const val SAMPLE_FRAME_MS = 50L
/** Everything above and below the model at the largest size: header, name tag, place switch and the lines under it. */
private const val STAGE_REST = 183f
private const val MIN_MODEL_HEIGHT = 80f

/** [windowHeight] sets the height of the model. [place] is the one shown in large under the player. */
internal data class StageProps(
    val customizer: OwnCustomizerResponse?,
    val settings: CustomizerSettings?,
    val textSizes: TextSizes,
    val windowHeight: Float,
    val place: String,
    val onPlace: (String) -> Unit,
    val pick: PartPick,
)

/** Draws the component again every [ms] while [moving]. The colors read the time themselves. */
internal fun ComponentScope.useAnimationFrame(ms: Long, moving: Boolean) {
    val frame = useState(-1L)
    useInterval(ms) { if (moving) frame.value = CustomizerEffects.animationTimeMillis() / ms }
}

/** The height for a player [size]. Smaller sizes shrink from the largest one, so the size shows as it is. */
internal fun modelStyle(windowHeight: Float, size: Float): String {
    val height = ((windowHeight - STAGE_REST).coerceAtLeast(MIN_MODEL_HEIGHT) * size).roundToInt().coerceAtLeast(4)
    return "height: ${height}px; width: ${height * 2 / 3}px"
}

/** Head, Tab and Chat with the status line next to it. */
internal fun NodeBuilder.placeSwitch(place: String, onPlace: (String) -> Unit, status: String) {
    div(className = "cz-places") {
        segmented(value = place, onChange = onPlace, className = "cz-place-switch") { PLACES.forEach { (id, label) -> option(id, label) } }
        span(className = "cz-hint cz-status", title = status) { +status }
    }
}

/**
 * Its own component, so moving colors only draw the stage again. The text sizes come from Supporters, the name size
 * only for players with a customizer, as in game.
 */
internal val Stage = component<StageProps>("CustomizerStage") { (customizer, settings, textSizes, windowHeight, place, onPlace, pick) ->
    val model = useMemo { FakePlayer.ofLocalPlayer() }
    var hovered by useState<String?>(null)
    useAnimationFrame(FRAME_MS, settings != null && ALL_PARTS.any { CustomizerEffects.moves(settings.colorOf(it), it) })

    val preview = if (customizer != null && settings != null) previewOf(customizer, settings) else null
    val name = Player.accountName()
    val tag = customizer?.takeIf(::hasTag)?.rankInfo?.tag
    val size = settings?.look?.scale ?: 1f
    fun base(after: String) = baseLine(customizer, after)
    fun shown(place: String, after: String = ""): Component =
        preview?.let { SboCustomizer.previewLine(it.customizer, base(after), place, it.tagAt(place), it.animates(place)) } ?: base(after)

    fun symbolsOf(part: String) = settings?.colorOf(part).let { it?.before to it?.after }
    fun NodeBuilder.clickable(line: Component) = game(line, GameClicks({ partsOf(it, name, tag, ::symbolsOf) }, pick, hovered) { hovered = it })

    div(className = "cz-stage") {
        div(className = "cz-scene") {
            div(className = "cz-figure") {
                if (preview != null && SboCustomizer.hasHeadLine(preview.customizer)) {
                    div(className = "cz-nametag", style = textSize(textSizes.tag)) {
                        game(SboCustomizer.line(preview.customizer, animate = true), GameClicks({ statParts(it, symbolsOf(CustomizerPart.STAT)) }, pick, hovered) { hovered = it })
                    }
                }
                div(className = "cz-nametag", style = textSize(if (preview != null) textSizes.name else 1f)) { clickable(shown(TeamTagPlace.HEAD)) }
                if (model != null) entity(model, className = "cz-model", style = modelStyle(windowHeight, size), followMouse = true)
            }
            div(className = "cz-ground")
        }
        placeSwitch(place, onPlace, when {
            customizer == null -> ""
            customizer.hiddenByServer -> "Hidden by the SBO server, nobody sees it right now."
            settings?.enabled == false -> "Nothing shows anywhere, nobody sees your customizer."
            settings != null && isOffAt(settings, pick.section, place) -> "${PART_LABELS[pick.section]} is off here. Turn it on under Shows In."
            size != 1f -> "Size %.2fx".format(Locale.ROOT, size)
            else -> "This is how others with SBO see you."
        })
        div(className = "cz-strip cz-strip-$place") {
            when (place) {
                TeamTagPlace.TAB -> {
                    div(className = "cz-line cz-line-tab") { game(legacyText("§8[§a412§8] §aAspect_Dragon")) }
                    div(className = "cz-line cz-line-tab") { clickable(shown(TeamTagPlace.TAB)) }
                    div(className = "cz-line cz-line-tab") { game(legacyText("§8[§f128§8] §7burrowbuddy")) }
                }
                TeamTagPlace.CHAT -> {
                    div(className = "cz-line cz-line-chat") { game(legacyText("§eYou dug out a Griffin Burrow! §7(3/4)")) }
                    div(className = "cz-line cz-line-chat") { clickable(shown(TeamTagPlace.CHAT, "§f: Hello!")) }
                    div(className = "cz-line cz-line-chat") { game(mention(preview, name)) }
                }
                else -> div(className = "cz-line cz-line-head") { clickable(shown(TeamTagPlace.HEAD)) }
            }
        }
    }
}

private fun statParts(chars: List<StyledChar>, symbols: Pair<String?, String?>): Map<Int, CharPart> =
    chars.indices.associateWith { CharPart(CustomizerPart.STAT, symbol = chars[it].char.toString() in symbols.toList()) }

/** Whether the open part does not show at [place]. The stat is never in this list, it only shows above the head. */
private fun isOffAt(settings: CustomizerSettings, part: String, place: String): Boolean = when (part) {
    CustomizerPart.TAG -> place !in settings.teamTagPlaces
    in CustomizerPart.CHAINS -> place !in settings.placesOf(part)
    else -> false
}

/** Another player writes the own name, in its look while the viewer colors names in messages. */
private fun mention(preview: Preview?, name: String): Component {
    val sender = "§7Steve§f: gg "
    val line = legacyText("$sender$name!")
    if (preview == null || DataManager.sboData.customizerNamesInChat == SboCustomizer.NAMES_OFF) return line
    return SboCustomizer.previewMention(preview.customizer, line, name, "Steve: gg ".length, preview.animates(TeamTagPlace.CHAT))
}

/** The own line as Hypixel sends it, with [after] behind the name. */
private fun baseLine(customizer: OwnCustomizerResponse?, after: String): Component {
    val level = customizer?.level?.let { "§8[${DianaColors.matchLvlToColor(it)}§8] " }.orEmpty()
    return legacyText("$level$SAMPLE_RANK§b${Player.accountName()}$after")
}

/** The chars of tag, level, rank and name in their look, also where a part shows nowhere. */
internal fun sampleChars(response: OwnCustomizerResponse, settings: CustomizerSettings): Map<String, List<StyledChar>> {
    val everywhere = TeamTagPlace.ALL.toList()
    val customizer = customizerOf(response, settings).copy(places = CustomizerPlaces(everywhere, everywhere, everywhere, everywhere))
    val line = SboCustomizer.previewLine(customizer, baseLine(response, ""), TeamTagPlace.HEAD, response.rank?.takeIf { hasTag(response) }, animate = true)
    val chars = charsOf(line)
    return partsOf(chars, Player.accountName(), response.rankInfo?.tag).entries.sortedBy { it.key }.groupBy({ it.value.part }, { chars[it.key] })
}

/** The draft as a customizer from the list, so the stage is built like in game. */
private class Preview(val customizer: PlayerCustomizer, private val response: OwnCustomizerResponse, private val settings: CustomizerSettings) {
    fun tagAt(place: String): String? = response.rank?.takeIf { hasTag(response) && place in settings.teamTagPlaces }

    /** Your own customizer always moves above heads and in the tab list; in chat while chat animations are on. */
    fun animates(place: String): Boolean = place != TeamTagPlace.CHAT || DataManager.sboData.customizerAnimationsInChat != SboCustomizer.NAMES_OFF
}

/** Null while others with SBO wouldn't get the customizer: it shows nowhere or the server hides it. */
private fun previewOf(response: OwnCustomizerResponse, settings: CustomizerSettings): Preview? =
    if (!settings.enabled || response.hiddenByServer) null else Preview(customizerOf(response, settings), response, settings)

private fun customizerOf(response: OwnCustomizerResponse, settings: CustomizerSettings): PlayerCustomizer {
    val stat = response.stats.firstOrNull { it.id == settings.stat }?.takeIf { it.id != "none" }
    val value = response.values[settings.stat] ?: response.preview?.value?.takeIf { settings.stat == response.settings?.stat }
    fun places(part: String) = TeamTagPlace.ALL.filter { it in settings.placesOf(part) }
    return PlayerCustomizer(
        uuid = Player.accountUuid(),
        name = Player.accountName(),
        rank = response.rank ?: "supporter",
        color = settings.color,
        label = stat?.label,
        value = if (stat != null) value ?: "..." else null,
        places = CustomizerPlaces(
            places(CustomizerPart.LOGO), places(CustomizerPart.NAME), places(CustomizerPart.LEVEL), places(CustomizerPart.RANK), stat = places(CustomizerPart.STAT),
        ),
        colors = CustomizerColors(
            settings.colorOf(CustomizerPart.STAT), settings.colorOf(CustomizerPart.NAME), settings.colorOf(CustomizerPart.LEVEL),
            settings.colorOf(CustomizerPart.TAG), settings.colorOf(CustomizerPart.RANK),
        ),
        look = settings.look,
    )
}
