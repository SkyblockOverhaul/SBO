package net.sbo.mod.qol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.Style
import net.sbo.mod.settings.categories.Burrows
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.settings.categories.Spade
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.chat.Chat.createDontShowAgainAction
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

object ModConflictsWarning {
    private val SKYHANNI_CONFIG = FabricLoader.getInstance().configDir.resolve("skyhanni/config.json")

    fun checks() {
        checkSkyhanni()
    }

    private fun checkSkyhanni() {
        val config = readJsonConfig(SKYHANNI_CONFIG) ?: return

        val spadeGuess = config.getNested("event", "diana", "guess")?.jsonPrimitive?.booleanOrNull ?: false
        val arrowGuess = config.getNested("event", "diana", "guessFromArrow")?.jsonPrimitive?.booleanOrNull ?: false
        val rareMobs = config.getNested("event", "diana", "rareMobsSharing", "enabled")?.jsonPrimitive?.booleanOrNull ?: false

        if ((spadeGuess || arrowGuess) && (Burrows.arrowGuess || Spade.spadeGuess)) { // Only warn if they use our guess & skyhanni's
            val message: Component = createWarning(
                "§6[SBO] §cBoth SBO and SkyHanni have burrow guessing enabled, which may cause conflicts. You can disable SkyHanni's feature with ",
                redirectToSetting("§b/sh Guess Next Burrow§c.", "/sh Guess Next Burrow")
            )

            Chat.chat(message)
        }

        if (rareMobs && RareMobs.shareRareMob) { // Only warn if they use our rare mobs share & skyhanni's
            val message: Component = createWarning(
                "§6[SBO] §cBoth SBO and SkyHanni have Rare Diana mob sharing enabled, which may result in duplicate messages. You can disable SkyHanni's feature with ",
                redirectToSetting("§b/sh Rare Diana Mob Waypoint§c.", "/sh Rare Diana Mob Waypoint")
            )

            Chat.chat(message)
        }
    }

    /**
     * Made for most of the message to disable having this message again
     */
    private fun createWarning(message: String, setting: Component): Component {
        val (clickEvent, hoverEvent) = createDontShowAgainAction(message)
        return Component.literal(message).setStyle(
            Style.EMPTY
                .withClickEvent(clickEvent)
                .withHoverEvent(hoverEvent)
        ).append(setting)
    }

    /**
     * Made to redirect the user to the problematic setting
     */
    private fun redirectToSetting(message: String, command: String, hover: String = "§eClick to disable the setting"): Component {
        return Component.literal(message).setStyle(
            Style.EMPTY
                .withClickEvent(ClickEvent.RunCommand(command))
                .withHoverEvent(HoverEvent.ShowText(Component.literal(hover)))
        )
    }

    private fun readJsonConfig(path: Path): JsonObject? {
        if (!path.isRegularFile()) return null

        val config = Json.parseToJsonElement(path.readText()).jsonObject
        return config
    }

    private fun JsonObject.getNested(vararg keys: String): JsonElement? {
        return keys.fold(this as JsonElement?) { current, key ->
            (current as? JsonObject)?.get(key)
        }
    }
}
