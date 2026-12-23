package net.sbo.mod.utils.events

import com.mojang.brigadier.arguments.StringArgumentType
import net.fabricmc.fabric.api.client.command.v2.ClientCommands
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.minecraft.network.chat.Component
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.util.Util
import net.sbo.mod.SBO.mc
import net.sbo.mod.utils.chat.ChatHandler
import java.util.concurrent.CompletableFuture
import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * Utility object for registering events
 */
object Register {
    /**
     * Registers a command with the specified name and aliases.
     *
     * @param name The name of the command.
     * @param aliases Optional aliases for the command.
     * @param argName Shown as `[<argName>]` in the hint above chat while typing the command, "mf> <rarity" shows two.
     * @param completions Tab completions for the word being typed, gets the words typed before it.
     * @param action The action to execute. It receives the command arguments.
     */
    fun command(
        name: String,
        vararg aliases: String,
        argName: String = "args",
        completions: ((List<String>) -> List<String>)? = null,
        asyncCompletions: Boolean = false,
        action: (Array<String>) -> Unit
    ) {
        ClientCommandRegistrationCallback.EVENT.register { dispatcher, _ ->

            fun createLiteral(commandName: String) =
                ClientCommands.literal(commandName)
                    .executes {
                        action(emptyArray())
                        1
                    }
                    .then(
                        ClientCommands.argument(argName, StringArgumentType.greedyString())
                            .suggests { _, builder ->
                                if (completions == null) return@suggests builder.buildFuture()
                                // The argument is all words, only the last one is completed
                                val typed = builder.remaining
                                val wordStart = typed.lastIndexOf(' ') + 1
                                val previous = typed.substring(0, wordStart).split(' ').filter { it.isNotEmpty() }
                                val offset = builder.createOffset(builder.start + wordStart)
                                if (asyncCompletions) {
                                    CompletableFuture.supplyAsync({ completions(previous) }, Util.nonCriticalIoPool())
                                        .thenComposeAsync({ SharedSuggestionProvider.suggest(it, offset) }, mc)
                                } else {
                                    SharedSuggestionProvider.suggest(completions(previous), offset)
                                }
                            }
                            .executes {
                                val argsString =
                                    StringArgumentType.getString(it, argName)

                                val args = argsString.split(' ')
                                    .filter { s -> s.isNotEmpty() }
                                    .toTypedArray()

                                action(args)
                                1
                            }
                    )

            dispatcher.register(createLiteral(name))

            aliases.forEach { alias ->
                dispatcher.register(createLiteral(alias))
            }
        }
    }

    /** Registers a permanent listener at the end of every client tick. */
    inline fun onTick(crossinline action: () -> Unit) {
        // Inline the action into each Fabric listener to avoid a shared callback call site.
        ClientTickEvents.END_CLIENT_TICK.register { action() }
    }

    /**
     * Registers a tick event that executes an action every specified number of ticks.
     *
     * @param tick The number of ticks after which the action should be executed.
     * @param action The action to execute. It receives a lambda to unregister itself.
     */
    fun onTick(
        tick: Int,
        action: (unregister: () -> Unit) -> Unit
    ) {
        val task: TickScheduler.ScheduledTask = TickScheduler.ScheduledTask(tick) {
            var remove = false

            action {
                remove = true
            }

            remove
        }

        TickScheduler.schedule(task)
    }

    /**
     * Registers an event that listens for chat messages that match a regex.
     *
     * @param regex The regular expression to filter messages with.
     * @param action The action to execute. It receives the message and the `MatchResult`.
     * @param noFormatting Whether to strip formatting before checking if the [regex] matches. If false, the Regex must match the message exactly, including colors. If true, the Regex must not expect any color codes.
     */
    fun onChatMessage(
        regex: Regex,
        noFormatting: Boolean = false,
        action: (message: Component, matchResult: MatchResult) -> Unit
    ) {
        ChatHandler.registerListener(regex, noFormatting, action)
    }

    /**
     * Registers an event that listens for chat messages that match a regex.
     *
     * If the action returns false, the message will be canceled.
     *
     * This is the original API and remains unchanged for existing callers.
     */
    fun onChatMessageCancelable(
        regex: Pattern,
        noFormatting: Boolean = false,
        action: (message: Component, matchResult: Matcher) -> Boolean
    ) {
        ChatHandler.registerHandler(regex, noFormatting, action)
    }

    /**
     * Registers an event that listens for chat messages that match a regex.
     *
     * If the action returns false, the message will be canceled.
     *
     * The action also receives an unregister callback. Calling unregister()
     * removes this handler after the current message has finished processing.
     *
     * This is useful for one-shot chat hooks that should stop listening after
     * successfully canceling a message.
     */
    fun onChatMessageCancelable(
        regex: Pattern,
        noFormatting: Boolean = false,
        action: (
            message: Component,
            matchResult: Matcher,
            unregister: () -> Unit
        ) -> Boolean
    ) {
        ChatHandler.registerHandler(regex, noFormatting, action)
    }
}
