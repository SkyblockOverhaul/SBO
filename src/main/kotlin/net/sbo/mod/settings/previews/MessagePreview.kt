package net.sbo.mod.settings.previews

import net.sbo.mod.diana.RareMob
import net.sbo.mod.config.StringsEntry
import net.sbo.mod.config.configEntry
import net.sbo.mod.diana.LootshareDisplay
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.TextUtil
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.weaveui.core.dom.ComponentType
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.div
import kotlin.reflect.KProperty0

/** What a message setting sends, each kind fills in its own placeholders. */
internal enum class MessageKind {
    /** A custom drop message of Drops, see DropMessages.checkCustomDropMessage. */
    DROP,

    /** A rare mob spawn text of RareMobs, see DropMessages.getSpawnMessage. */
    SPAWN,

    /** The lootshare party message of RareMobs, see LootshareDisplay.announceLootshare. */
    LOOTSHARE,
}

/** [setting] is the text setting, [mob] the mob name for [MessageKind.LOOTSHARE]. */
internal data class MessageProps(val kind: MessageKind, val setting: KProperty0<Array<String>>, val mob: RareMob = RareMob.INQ)

private const val SAMPLE_MF = "412"
private const val SAMPLE_AMOUNT = "3"
private const val SAMPLE_SINCE = "87"
private const val SAMPLE_PRICE = "98.4M"
private const val SAMPLE_PERCENTAGE = "0.53%"
private const val SAMPLE_CHANCE = "1.4"

/**
 * A message setting as it shows in chat, with example numbers for the placeholders. The texts are built like where
 * the message is sent. Also shown in the big text editor while typing.
 */
internal val MessagePreview: ComponentType<MessageProps> = component<MessageProps>("MessagePreview") { props ->
    val text = useLive { TextUtil.joinLines(props.setting.get()) }
    val template = useMemo(props.setting) { (props.setting.configEntry() as? StringsEntry)?.template }
    div(className = "sp-chat") {
        when (props.kind) {
            MessageKind.DROP -> drop(text, template)
            MessageKind.SPAWN -> spawn(text)
            MessageKind.LOOTSHARE -> lootshare(text, props.mob.display)
        }
    }
}

private fun NodeBuilder.drop(text: String, template: String?) {
    val shown = text.ifEmpty { template.orEmpty() }
    if (text.isEmpty()) note("Empty: the normal drop message is used. With the template it looks like this:")
    if (shown.isEmpty()) return
    val chat = dropText(shown)
    label("Chat")
    gameLine(chat, "sp-chat-line")
    label("Party")
    gameLine(partyLine(chat.removeFormatting()), "sp-chat-line")
}

/** Like DropMessages.checkCustomDropMessage, with example numbers and without lootshare. */
private fun dropText(template: String): String = template
    .replace("{amount}", SAMPLE_AMOUNT)
    .replace("{percentage}", SAMPLE_PERCENTAGE)
    .replace("{mf}", SAMPLE_MF)
    .replace("{lstext}", "")
    .replace("{price}", SAMPLE_PRICE)
    .replace('&', '§')
    .replace("{since}", SAMPLE_SINCE)

private fun NodeBuilder.spawn(text: String) {
    if (text.isEmpty()) {
        note("Empty: nothing is sent when the mob spawns. Use {since} for the mobs it took and {chance} for its chance in percent.")
        return
    }
    label("Party")
    gameLine(partyLine(text.replace("{since}", SAMPLE_SINCE).replace("{chance}", SAMPLE_CHANCE)), "sp-chat-line")
}

private fun NodeBuilder.lootshare(text: String, mob: String) {
    val message = text.ifEmpty { LootshareDisplay.DEFAULT_TEXT }.replace("{mob}", mob).replace('&', '§')
    label("Party")
    gameLine(partyLine("${message.removeFormatting()} ${LootshareDisplay.MARKER}"), "sp-chat-line")
}

/** [message] as your own message in party chat. */
private fun partyLine(message: String): String = "§9Party §8> §b${Player.accountName()}§f: $message"

private fun NodeBuilder.label(text: String) {
    div(className = "sp-chat-label") { +text }
}

private fun NodeBuilder.note(text: String) {
    div(className = "sp-chat-note") { +text }
}
