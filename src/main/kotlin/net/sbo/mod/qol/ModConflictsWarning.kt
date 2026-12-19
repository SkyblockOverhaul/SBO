package net.sbo.mod.qol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.Style
import net.sbo.mod.SBO
import net.sbo.mod.settings.categories.Burrows
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.DataManager
import java.io.IOException
import kotlin.io.path.readText

object ModConflictsWarning {
    internal enum class Conflict(val message: String, val command: String) {
        GUESS(
            "§6[SBO] §cBoth SBO and SkyHanni have burrow guessing enabled, which may cause conflicts. You can disable SkyHanni's feature with ",
            "/sh Guess Next Burrow"
        ),
        SHARING(
            "§6[SBO] §cBoth SBO and SkyHanni have Rare Diana mob sharing enabled, which may result in duplicate messages. You can disable SkyHanni's feature with ",
            "/sh Rare Diana Mob Waypoint"
        )
    }

    fun checks() {
        val loader = FabricLoader.getInstance()
        val enabled = readSkyHanni(
            loader.isModLoaded("skyhanni"),
            read = { loader.configDir.resolve("skyhanni/config.json").readText() },
            warn = { SBO.logger.warn(it) }
        )

        if (Conflict.GUESS in enabled && (Burrows.arrowGuess || Burrows.spadeGuess)) { // Only warn if they use our guess & skyhanni's
            show(Conflict.GUESS)
        }

        if (Conflict.SHARING in enabled && RareMobs.shareRareMob) { // Only warn if they use our rare mobs share & skyhanni's
            show(Conflict.SHARING)
        }
    }

    private fun show(conflict: Conflict) {
        val warning = createWarning(conflict, DataManager.sboData.suppressedMessages) ?: return
        Chat.chat(warning, dontShowAgain = true)
    }

    /**
     * Made for most of the message to disable having this message again
     */
    internal fun createWarning(conflict: Conflict, suppressed: Set<String>): Component? {
        val setting = redirectToSetting("§b${conflict.command}§c.", conflict.command)
        val warning = Component.literal(conflict.message).append(setting)
        return warning.takeUnless { conflict.message in suppressed || it.string in suppressed }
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

    internal fun readSkyHanni(loaded: Boolean, read: () -> String, warn: (String) -> Unit): Set<Conflict> {
        if (!loaded) return emptySet()
        val diana = try {
            Json.parseToJsonElement(read()).jsonObject["event"]?.jsonObject?.get("diana")?.jsonObject
        } catch (_: IOException) {
            warn("Could not read the SkyHanni configuration.")
            return emptySet()
        } catch (_: IllegalArgumentException) {
            warn("Invalid SkyHanni configuration.")
            return emptySet()
        } ?: return emptySet()

        return buildSet {
            if (diana.enabled(warn, "guess") || diana.enabled(warn, "guessFromArrow")) add(Conflict.GUESS)
            if (diana.enabled(warn, "rareMobsSharing", "enabled")) add(Conflict.SHARING)
        }
    }

    private fun JsonObject.enabled(warn: (String) -> Unit, vararg keys: String): Boolean {
        return try {
            var value: JsonElement = this
            for (key in keys) value = value.jsonObject[key] ?: return false
            val flag = value.jsonPrimitive
            require(!flag.isString)
            flag.boolean
        } catch (_: IllegalArgumentException) {
            warn("Invalid SkyHanni setting: ${keys.joinToString(".")}.")
            false
        }
    }
}
