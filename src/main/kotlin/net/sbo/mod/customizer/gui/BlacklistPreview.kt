package net.sbo.mod.customizer.gui

import net.minecraft.network.chat.Component
import net.sbo.mod.customizer.CustomizerBlacklist
import net.sbo.mod.customizer.CustomizerChat
import net.sbo.mod.customizer.CustomizerEffects.animationTimeMillis
import net.sbo.mod.customizer.SboCustomizer
import net.sbo.mod.customizer.TeamTagPlace
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.configs.sbo.CustomizerScope
import net.sbo.mod.utils.data.configs.sbo.SboData
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.span
import net.sbo.weaveui.core.dsl.switch

internal data class BlacklistPreviewProps(val player: String, val scope: CustomizerScope, val draft: Boolean)

internal val BlacklistPreview = component<BlacklistPreviewProps>("BlacklistPreview") { (player, scope, draft) ->
    val data = DataManager.sboData
    var useSample by useState(false)
    val sample = draft || useSample
    val frame = useState(-1L)
    val holder = SboCustomizer.byName[player.lowercase()]
    val member = SboCustomizer.team.values.firstOrNull { it.name.equals(player, ignoreCase = true) }
    val name = holder?.name ?: member?.name ?: player
    val uuid = member?.let { SboCustomizer.uuidOf(it.uuid) } ?: holder?.let { SboCustomizer.uuidOf(it.uuid) }
    val moving = scope != CustomizerScope.EVERYWHERE && (data.customizerAnimationsOfOthers ||
        data.customizerMotionOfOthers || uuid == SboCustomizer.ownUuid())
    val list = SboCustomizer.byName
    useInterval(FRAME_MS) {
        if (moving || list !== SboCustomizer.byName) frame.value = animationTimeMillis() / FRAME_MS
    }
    val example = if (sample) SampleStyle(name, scope) else null
    val other = if (name.equals("Steve", ignoreCase = true)) "Alex" else "Steve"
    val ranked = "$SAMPLE_RANK§b$name"
    fun chat(text: String): Component {
        val base = legacyText(text)
        return example?.chat(base) ?: CustomizerChat.previewChat(base)
    }

    div(className = "cz-bl-preview") {
        div(className = "cz-inline") {
            span(className = "cz-title") { +"Preview · $name" }
            div(className = "cz-spacer")
            if (!draft) {
                span(className = "cz-hint") { +"Sample style" }
                switch(checked = useSample, onChange = { useSample = it.checked })
            }
        }
        div(className = "cz-hint") {
            +when {
                sample -> "Sample supporter with your current display settings."
                uuid == null -> "No active look found. Try Sample style to see how this rule works."
                else -> "Current look with an example rank and level."
            }
        }
        div(className = "cz-bl-rule") { +scope.description }
        previewRow("Chat · sender and self-mention", chat("$ranked§f: Hi, I'm $name"))
        previewRow("Party · sender", chat("§9Party §8> $ranked§f: Ready!"))
        previewRow("Guild · sender", chat("§2Guild > $ranked §a[Officer]§f: Hey!"))
        previewRow("Mention by another player", chat("§7$other§f: Nice work, $name!"))
        previewRow("Lobby announcement", chat("$ranked §eslid into the lobby!"))
        val menu = legacyText("§eParty leader: $ranked")
        previewRow("Menus and scoreboard", example?.menu(menu) ?: CustomizerChat.previewMenu(menu, name))
        val base = legacyText("§8[§d350§8] $ranked")
        previewRow("Tab list", example?.tab(base) ?: SboCustomizer.decorateNamedTab(base, name))
        val head = if (example != null) example.head(base) else uuid?.let { SboCustomizer.colorNameTag(it, base) } ?: base
        val stat = if (example != null) example.stat() else uuid?.let { SboCustomizer.nameTagLine(it) }
        div(className = "cz-bl-example") {
            span(className = "cz-hint") { +"Above their head" }
            if (stat != null) div(style = textSize(SboCustomizer.lineSize())) { game(stat) }
            val scale = if (example != null) example.nameScale else uuid?.let(SboCustomizer::nameSizeOf) ?: 1f
            div(style = textSize(scale)) { game(head) }
        }
    }
}

private fun NodeBuilder.previewRow(label: String, line: Component) {
    div(className = "cz-bl-example") {
        span(className = "cz-hint") { +label }
        game(line)
    }
}

/** A sample is another supporter, so neither the viewer's own nor team exceptions apply. */
internal class SampleVisibility(data: SboData, name: String, scope: CustomizerScope, hidden: Boolean) {
    val rules = CustomizerBlacklist(mapOf(name to scope))
    val chat = !hidden && data.customizerInChat
    val names = chat && data.customizerNamesInChat == SboCustomizer.NAMES_ALL
    val outside = !hidden && !rules.hidesOutsideChat(name)
    val tab = outside && data.customizerInTab
    val menu = outside && names && data.customizerReplaceEverywhere
}

/** Try a rule before adding anyone, without changing the live player list. */
private class SampleStyle(private val name: String, scope: CustomizerScope) {
    private val data = DataManager.sboData
    private val show = SampleVisibility(data, name, scope, SboCustomizer.hiddenHere())
    private val colors = data.customizerAnimationsOfOthers
    private val player = SAMPLE_CUSTOMIZER.copy(name = name).let { if (data.customizerMotionOfOthers) it else SboCustomizer.withoutMotion(it) }
    private val headPlayer = if (data.customizerPlainHeads) SboCustomizer.withPlainHead(player) else player
    val nameScale = if (show.outside) SboCustomizer.nameSize() else 1f

    fun chat(base: Component): Component {
        if (!show.chat) return base
        val motion = data.customizerAnimationsInChat == SboCustomizer.NAMES_ALL
        var line = base
        CustomizerChat.forEachChatName(base.string, show.rules, { show.names && it == name }) { word, start, mention ->
            if (word == name) {
                line = if (mention) SboCustomizer.previewMention(player, line, name, start, colors && motion, motion)
                else SboCustomizer.previewLine(player, line, TeamTagPlace.CHAT, null, colors && motion, motion)
            }
        }
        return line
    }

    fun menu(base: Component): Component =
        if (show.menu) SboCustomizer.previewMention(player, base, name, 0, colors, everywhere = true)
        else base

    fun tab(base: Component): Component =
        if (show.tab) SboCustomizer.previewLine(player, base, TeamTagPlace.TAB, null, colors && data.customizerAnimationsInTab)
        else base

    fun head(base: Component): Component =
        if (show.outside) SboCustomizer.previewLine(headPlayer, base, TeamTagPlace.HEAD, null, colors, moveChars = true)
        else base

    fun stat(): Component? =
        if (show.outside && SboCustomizer.hasHeadLine(headPlayer)) SboCustomizer.line(headPlayer, colors, moveChars = true)
        else null
}
