package net.sbo.mod.utils.chat

import net.minecraft.ChatFormatting
import net.minecraft.client.gui.components.ChatComponent
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.Style
import net.sbo.mod.SBO.mc
import net.sbo.mod.partyfinder.PartyFinderManager
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.events.ClickActionManager
import net.sbo.mod.settings.categories.ChatSettings

object Chat {

    /**
     * Sends a text to party chat via the /pchat command, or
     * sends it locally if the user opted-in to the "Assume Muted"
     * option for accessibility, so that they can still see the message
     * and/or possibly copy and share the message in another platform such as Discord.
     *
     * @param text The text to send to party chat if possible or otherwise locally.
     * @param retry The text of each retry when Hypixel refuses the message as the same message twice, see [RetryTag].
     */
    fun pc(text: String, sendIf: () -> Boolean = { true }, retry: ((Int) -> String)? = null, onSent: () -> Unit = {}) {
        if (!sendIf()) return
        if (ChatSettings.assumeMuted) {
            // User is muted (or we assume it bc of the opt-in setting that's false by default)
            // trying to send message will show up a huge output about the remaining mute time,
            // server rules and all that yapping with no other output about the text we want
            // to send, so send locally instead via the chat method. We can have color since it's regular chat.
            chat("§6[SBO] §e$text")
        } else if (PartyFinderManager.isInParty) {
            val connection = mc.connection ?: return
            val partySession = PartyFinderManager.partyChatSession
            ChatMessageQueue.queue("/pchat $text", sendIf = {
                mc.connection === connection && PartyFinderManager.isInParty &&
                    PartyFinderManager.partyChatSession == partySession && sendIf()
            }, onSent = onSent, retry = retry?.let { { attempt -> "/pchat ${it(attempt)}" } })
        }
    }

    /** Replies to the current co-op without requiring a party or changing the active chat. */
    fun coopChat(text: String) {
        if (ChatSettings.assumeMuted) {
            chat(text)
            return
        }
        val connection = mc.connection ?: return
        ChatMessageQueue.queue("/coopchat $text", sendIf = { mc.connection === connection })
    }

    /**
     * Sends a message to public chat via Hypixel's /achat command.
     * @param retry The text of each retry when Hypixel refuses the message as the same message twice, see [RetryTag].
     */
    fun allChat(text: String, sendIf: () -> Boolean = { true }, retry: ((Int) -> String)? = null, onSent: () -> Unit = {}) {
        ChatMessageQueue.queue("/achat $text", sendIf, onSent, retry?.let { { attempt -> "/achat ${it(attempt)}" } })
    }

    /**
     * Sends a command to the server.
     * This correctly simulates a player typing a command.
     * @param command The command to send, without the leading slash.
     */
    fun command(command: String) {
        if (!command.startsWith("/")) {
            say("/$command")
        } else {
            say(command)
        }
    }

    /**
     * True while SBO shows one of its own local messages.
     * Minecraft passes these through the same chat event as the messages from the server.
     * Handlers for Hypixel messages check it so a custom SBO message never counts as a Hypixel message.
     */
    var isOwnMessage: Boolean = false
        private set

    private fun sendClientMessage(message: Component) {
        mc.execute {
            val player = mc.player ?: return@execute
            isOwnMessage = true
            try {
                player.sendSystemMessage(message)
            } finally {
                isOwnMessage = false
            }
        }
    }

    internal fun createDontShowAgainAction(messageText: String): Pair<ClickEvent, HoverEvent> {
        val actionId = ClickActionManager.registerAction {
            DataManager.sboData.suppressedMessages.add(messageText)
            DataManager.save(DataManager::sboData)
            clickableChat(
                "§6[SBO] §aMessage suppressed. §eClick to undo.",
                "Click to show this message again",
            ) {
                DataManager.sboData.suppressedMessages.remove(messageText)
                DataManager.save(DataManager::sboData)
                sendClientMessage(Component.literal("§6[SBO] §aMessage suppression undone."))
            }
        }
        val hoverText = Component.literal("Click the message to not show it again").withStyle(ChatFormatting.YELLOW)
        return ClickEvent.RunCommand("/__sbo_run_clickable_action $actionId") to HoverEvent.ShowText(hoverText)
    }

    /**
     * Shows a local chat message only visible to the player.
     * @param message The message to display in the chat.
     * @param dontShowAgain If true, adds a click action to suppress this message permanently.
     */
    fun chat(message: String, dontShowAgain: Boolean = false) {
        if (DataManager.sboData.suppressedMessages.contains(message)) return

        val styledText: Component = if (dontShowAgain) {
            val (clickEvent, hoverEvent) = createDontShowAgainAction(message)
            Component.literal(message).setStyle(
                Style.EMPTY
                    .withClickEvent(clickEvent)
                    .withHoverEvent(hoverEvent)
            )
        } else {
            Component.nullToEmpty(message)
        }

        sendClientMessage(styledText)
    }

    /**
     * Shows a local chat message only visible to the player.
     * @param message The message to display in the chat.
     * @param dontShowAgain If true, adds a click action to suppress this message permanently.
     */
    fun chat(message: Component, dontShowAgain: Boolean = false) {
        val messageText = message.string
        if (DataManager.sboData.suppressedMessages.contains(messageText)) return

        val styledText: Component = if (dontShowAgain) {
            val (clickEvent, hoverEvent) = createDontShowAgainAction(messageText)
            message.copy().setStyle(
                message.style
                    .withClickEvent(clickEvent)
                    .withHoverEvent(hoverEvent)
            )
        } else {
            message
        }

        sendClientMessage(styledText)
    }

    /**
     * Sends a message to the server chat.
     * @param message The message to send.
     * @param retry The text of each retry when Hypixel refuses the message as the same message twice, see [RetryTag].
     */
    fun say(message: String, retry: ((Int) -> String)? = null) {
        ChatMessageQueue.queue(message, retry = retry)
    }

    /**
     * Sends a clickable message to the player.
     *
     * @param message The text to display in the message.
     * @param hover The text to show when the player hovers over the message.
     * @param onClick The code to execute when the player clicks the message.
     */
    fun clickableChat(
        message: String,
        hover: String,
        onClick: () -> Unit,
    ) {
        val actionId = ClickActionManager.registerAction(onClick)
        val hoverText = Component.literal(hover).withStyle(ChatFormatting.YELLOW)

        val clickEvent = ClickEvent.RunCommand("/__sbo_run_clickable_action $actionId")
        val hoverEvent = HoverEvent.ShowText(hoverText)

        val styledText = Component.literal(message).setStyle(
            Style.EMPTY
                .withClickEvent(clickEvent)
                .withHoverEvent(hoverEvent)
        )

        sendClientMessage(styledText)
    }

    /**
     * Sends a simple clickable chat message with a command action.
     * This version doesn't require a callback.
     * @param message The text to display in the message.
     * @param hover The text to show when the player hovers over the message.
     * @param command The command to execute when the player clicks the message.
     */
    fun clickableChat(
        message: String,
        hover: String,
        command: String
    ) {
        val hoverText = Component.literal(hover).withStyle(ChatFormatting.YELLOW)

        val clickEvent = ClickEvent.RunCommand(command)
        val hoverEvent = HoverEvent.ShowText(hoverText)

        val styledText = Component.literal(message).setStyle(
            Style.EMPTY
                .withClickEvent(clickEvent)
                .withHoverEvent(hoverEvent)
        )

        sendClientMessage(styledText)
    }

    /**
     * Sends a chat message with multiple text components.
     * This is useful for combining multiple Text objects into one message.
     * @param textComponents The list of Text components to combine and send.
     * @param dontShowAgain If true, adds a click action to suppress this message permanently.
     */
    fun chat(vararg textComponents: Component, dontShowAgain: Boolean = false) {
        if (textComponents.isEmpty()) return

        val combinedText = Component.literal("")
        textComponents.forEach { component ->
            combinedText.append(component)
        }

        val messageText = combinedText.string
        if (DataManager.sboData.suppressedMessages.contains(messageText)) return

        val styledText: Component = if (dontShowAgain) {
            val (clickEvent, hoverEvent) = createDontShowAgainAction(messageText)
            combinedText.setStyle(
                Style.EMPTY
                    .withClickEvent(clickEvent)
                    .withHoverEvent(hoverEvent)
            )
        } else {
            combinedText
        }

        sendClientMessage(styledText)
    }

    /**
     * Creates a styled text component with optional hover and click events.
     * @param message The main text of the component.
     * @param hover Optional hover text to show when the player hovers over the component.
     * @param command Optional command to run when the player clicks the component.
     * @return A Text object with the specified style and events.
     */
    fun textComponent(
        message: String,
        hover: String? = null,
        command: String? = null
    ): Component {
        val styledText = Component.literal(message).setStyle(
            Style.EMPTY
        )

        if (hover != null) {
            val hoverText = Component.literal(hover).withStyle(ChatFormatting.YELLOW)
            styledText.style = styledText.style.withHoverEvent(HoverEvent.ShowText(hoverText))
        }

        if (command != null) {
            val clickEvent = ClickEvent.RunCommand(command)
            styledText.style = styledText.style.withClickEvent(clickEvent)
        }

        return styledText
    }

    /**
     * Gets a message that fills one line of chat by repeating the separator.
     * @param separator The message to repeat. Defaults to -.
     * @param color     The color to append before the repeated text. Defaults to §b.
     * @return The message that fills the chat line, with the given color.
     */
    fun getChatBreak(separator: String = "-", color: String = "§b"): String {
        if (separator.isEmpty()) {
            return ""
        }
        val textRenderer = mc.font
        val chatWidth = ChatComponent.getWidth(mc.options.chatWidth().get())
        @Suppress("EfficientTextOverloads") // One width measurement per message. The String overload measures directly.
        val separatorWidth = textRenderer.width(separator)

        if (separatorWidth <= 0) {
            return ""
        }

        val repeatCount = chatWidth / separatorWidth
        return color + separator.repeat(repeatCount)
    }

    fun showTitle(title: String?, subtitle: String?, fadeIn: Int, time: Int, fadeOut: Int, overwrite: Boolean = true) {
        val currentDurationTicks = mc.gui.hud.titleTime
        // A title whose time ran out is not drawn anymore, even if Minecraft did not clear it (a times packet can set its time to 0)
        val currentTitle = if (currentDurationTicks > 0) mc.gui.hud.title?.string else null
        val currentSubtitle = if (currentDurationTicks > 0) mc.gui.hud.subtitle?.string else null

        if (overwrite || time >= currentDurationTicks) {
            mc.gui.hud.setTimes(fadeIn, time, fadeOut)
        }

        if (title != null && (overwrite || currentTitle.isNullOrEmpty())) {
            mc.gui.hud.setTitle(Component.nullToEmpty(title))
        }

        if (subtitle != null && (overwrite || currentSubtitle.isNullOrEmpty())) {
            mc.gui.hud.setSubtitle(Component.nullToEmpty(subtitle))
        }
    }
}
