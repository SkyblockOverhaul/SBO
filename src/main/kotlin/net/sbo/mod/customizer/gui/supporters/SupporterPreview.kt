package net.sbo.mod.customizer.gui.supporters

import net.minecraft.network.chat.Component
import net.sbo.mod.customizer.SboCustomizer
import net.sbo.mod.customizer.data.TeamTagPlace
import net.sbo.mod.customizer.gui.legacyText
import net.sbo.mod.customizer.gui.stage.SAMPLE_RANK
import net.sbo.mod.customizer.render.CustomizerChat
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.configs.sbo.CustomizerScope
import net.sbo.mod.utils.data.configs.sbo.SboData

/** Use the live rendering paths for a known player. Otherwise demonstrate their rule on a sample supporter. */
internal class SupporterPreview(player: String?) {
    private val data = DataManager.sboData
    private val scope = player?.let { data.customizerBlacklist[it] }
    private val holder = player?.let { SboCustomizer.byName[it.lowercase()] }
    private val member = player?.let { SboCustomizer.team.values.firstOrNull { member -> member.name.equals(it, ignoreCase = true) } }
    private val uuid = (member?.uuid ?: holder?.uuid)?.let(SboCustomizer::uuidOf)
    val name = holder?.name ?: member?.name ?: player ?: SAMPLE_CUSTOMIZER.name
    private val example = if (uuid == null) SampleStyle(name, scope) else null
    private val ranked = "$SAMPLE_RANK§b$name"
    private val leveled = "§8[§d350§8] $ranked"
    private val base = legacyText(leveled)

    val status = when {
        scope == null -> "A sample supporter as you see other players."
        example != null -> "$name · ${scope.label} (sample style)"
        else -> "$name · ${scope.label}"
    }
    /** The same for every player, so the model stays in place while picking names. It only follows Player Sizes. */
    val size = if (data.customizerSizesOfOthers) SAMPLE_SIZE else 1f
    val moving = scope != CustomizerScope.EVERYWHERE && (data.customizerAnimationsOfOthers ||
        data.customizerMotionOfOthers || uuid == SboCustomizer.ownUuid())

    fun nameScale(normal: Float): Float = if (scope == null) normal else example?.nameScale ?: uuid?.let(SboCustomizer::nameSizeOf) ?: 1f

    fun stat(): Component? = if (example != null) example.stat() else uuid?.let(SboCustomizer::nameTagLine)

    fun head(): Component = example?.head(base) ?: uuid?.let { SboCustomizer.colorNameTag(it, base) } ?: base

    fun tab(): Component = example?.tab(base) ?: SboCustomizer.decorateNamedTab(base, name)

    fun menu(): Component {
        val line = legacyText(if (scope == null) "§eParty Leader: $ranked" else "§eLeader: $ranked")
        return example?.menu(line) ?: CustomizerChat.previewMenu(line, name)
    }

    private fun chat(text: String, mentionFrom: Int? = null): Component {
        val line = legacyText(text)
        return example?.chat(line, mentionFrom) ?: CustomizerChat.previewChat(line)
    }

    fun sender() = chat(if (scope == null) "$leveled§f: Hello!" else "$ranked§f: Hi!")
    fun party() = chat("§9Party §8> $ranked§f: Ready!")
    fun guild() = chat("§2Guild > $ranked §a[Officer]§f: Hi!")
    fun lobby() = chat("$ranked §eslid into the lobby!", mentionFrom = 0)
    fun mention(): Component {
        val sender = if (name.equals("Steve", ignoreCase = true)) "Alex" else "Steve"
        return chat("§7$sender§f: gg $name!", mentionFrom = "$sender: gg ".length)
    }
}

/** A sample is another supporter, so neither the viewer's own nor team exceptions apply. */
internal class SampleVisibility(data: SboData, scope: CustomizerScope?, hidden: Boolean) {
    private val names = !hidden && data.customizerInChat && data.customizerNamesInChat == SboCustomizer.NAMES_ALL
    val sender = !hidden && data.customizerInChat && scope != CustomizerScope.EVERYWHERE
    val mentions = names && scope?.hidesMentions != true
    val outside = !hidden && scope?.hidesOutsideChat != true
    val tab = outside && data.customizerInTab
    val menu = outside && names && data.customizerReplaceEverywhere
}

private class SampleStyle(private val name: String, scope: CustomizerScope?) {
    private val data = DataManager.sboData
    private val show = SampleVisibility(data, scope, scope != null && SboCustomizer.hiddenHere())
    private val colors = data.customizerAnimationsOfOthers
    private val motion = data.customizerAnimationsInChat == SboCustomizer.NAMES_ALL
    private val player = SAMPLE_CUSTOMIZER.copy(name = name).let { if (data.customizerMotionOfOthers) it else SboCustomizer.withoutMotion(it) }
    private val headPlayer = if (data.customizerPlainHeads) SboCustomizer.withPlainHead(player) else player
    val nameScale = if (show.outside) SboCustomizer.nameSize() else 1f

    fun chat(base: Component, mentionFrom: Int?): Component = when {
        mentionFrom != null && show.mentions -> SboCustomizer.previewMention(player, base, name, mentionFrom, colors && motion, motion)
        mentionFrom == null && show.sender -> SboCustomizer.previewLine(player, base, TeamTagPlace.CHAT, null, colors && motion, motion)
        else -> base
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
