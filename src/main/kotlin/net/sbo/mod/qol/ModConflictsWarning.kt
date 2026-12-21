package net.sbo.mod.qol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.Style
import net.sbo.mod.SBO
import net.sbo.mod.config.KeybindEntry
import net.sbo.mod.diana.RareMob
import net.sbo.mod.settings.categories.Burrows
import net.sbo.mod.settings.categories.ChatSettings
import net.sbo.mod.settings.categories.Keybinds
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.settings.categories.Warps
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.DataManager
import java.io.IOException
import kotlin.io.path.readText

object ModConflictsWarning {
    internal enum class Conflict(val command: String, description: String, mod: String = "Skysoft") {
        GUESS("/sh Guess Next Burrow", "burrow guessing enabled, which may cause conflicts", "SkyHanni"),
        SHARING("/sh Rare Diana Mob Waypoint", "Rare Diana mob sharing enabled, which may result in duplicate messages", "SkyHanni"),
        BURROWS("/skysoft Burrow Helper", "burrow helpers enabled, which may show duplicate waypoints"),
        WARPS("/skysoft Quick Warps", "Diana warp helpers enabled, which may suggest different warps"),
        RARE_MOBS("/skysoft Rare Mob Sharing", "rare mob sharing enabled, which may duplicate coordinates or waypoints"),
        LOOTSHARE("/skysoft Lootshare Helper", "lootshare helpers enabled, which may show or announce the same lootshare twice"),
        PARTY_COMMANDS("/skysoft Party Commands", "Diana party commands enabled, which may send duplicate replies"),
        SPHINX("/skysoft Sphinx Helper", "Sphinx helpers enabled, which may both change the answer choices in chat"),
        PROFIT("/skysoft Mythological Ritual", "Diana loot tracking enabled, which may show two profit trackers");

        val message = "§6[SBO] §cBoth SBO and $mod have $description. You can disable $mod's feature with "
    }

    internal data class DianaFeatures(
        val burrows: Boolean,
        val burrowWarps: Boolean,
        val mobWarps: Boolean,
        val shared: Set<RareMob>,
        val received: Set<RareMob>,
        val lootshareDisplay: Boolean,
        val lootshareMessage: Boolean,
        val partyCommands: Boolean,
        val sphinx: Boolean,
        val profit: Boolean
    )

    private fun dianaFeatures(): DianaFeatures {
        val warp = Warps.showTitleWhenWarpAvailable || Keybinds.generalWarpKey != KeybindEntry.UNBOUND
        return DianaFeatures(
            burrows = Burrows.arrowGuess || Burrows.spadeGuess || Burrows.closeBurrowDetection,
            burrowWarps = warp || Keybinds.guessWarpKey != KeybindEntry.UNBOUND,
            mobWarps = warp || Keybinds.rareMobWarpKey != KeybindEntry.UNBOUND,
            shared = if (RareMobs.shareRareMob && !RareMobs.shareRareMobInPublicChat) RareMobs.ShareMobs else emptySet(),
            received = if (RareMobs.receiveRareMob) RareMobs.ReceiveMobs else emptySet(),
            lootshareDisplay = RareMobs.lootshareDisplay,
            lootshareMessage = RareMobs.lootshareMessage,
            partyCommands = ChatSettings.dianaPartyCommands,
            sphinx = RareMobs.sphinxSolver,
            profit = Trackers.lootTracker != Trackers.TrackerMode.OFF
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

        readSkysoft(
            loader.isModLoaded("skysoft"),
            read = { loader.configDir.resolve("skysoft/skysoft.json").readText() },
            warn = { SBO.logger.warn(it) }
        ).forEach(::show)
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

    private inline fun readConfig(
        mod: String,
        loaded: Boolean,
        read: () -> String,
        warn: (String) -> Unit,
        conflicts: (JsonObject) -> Set<Conflict>
    ): Set<Conflict> {
        if (!loaded) return emptySet()
        return try {
            conflicts(Json.parseToJsonElement(read()).jsonObject)
        } catch (_: IOException) {
            warn("Could not read the $mod configuration.")
            emptySet()
        } catch (_: IllegalArgumentException) {
            warn("Invalid $mod configuration.")
            emptySet()
        }
    }

    internal fun readSkyHanni(loaded: Boolean, read: () -> String, warn: (String) -> Unit): Set<Conflict> =
        readConfig("SkyHanni", loaded, read, warn) { root ->
            val diana = root["event"]?.jsonObject?.get("diana")?.jsonObject ?: return@readConfig emptySet()
            buildSet {
                if (diana.enabled("SkyHanni", warn, "guess") || diana.enabled("SkyHanni", warn, "guessFromArrow")) add(Conflict.GUESS)
                if (diana.enabled("SkyHanni", warn, "rareMobsSharing", "enabled")) add(Conflict.SHARING)
            }
        }

    internal fun readSkysoft(
        loaded: Boolean,
        read: () -> String,
        warn: (String) -> Unit,
        features: () -> DianaFeatures = ::dianaFeatures
    ): Set<Conflict> = readConfig("Skysoft", loaded, read, warn) { root ->
        val sbo = features()
        val diana = (root["events"] as? JsonObject)?.get("diana") as? JsonObject
        fun settings(key: String): JsonObject? {
            if (diana?.enabled("Skysoft", warn, key, "enabled") != true) return null
            val settings = diana.getValue(key).jsonObject["settings"] ?: return JsonObject(emptyMap())
            return settings as? JsonObject
        }

        buildSet {
            val burrows = sbo.burrows && settings("burrowHelper") != null
            if (burrows) add(Conflict.BURROWS)

            val sharing = settings("rareMobSharing")
            val received = sharing?.matchesMobs("receivedRareMobs", sbo.received) == true
            val shared = sharing != null && sharing.enabled("Skysoft", warn, "shareMobs", default = true) &&
                sharing.matchesMobs("sharedRareMobs", sbo.shared)
            if (received || shared) add(Conflict.RARE_MOBS)

            val warpTarget = burrows && sbo.burrowWarps || received && sbo.mobWarps
            if (warpTarget && settings("quickWarps")?.hasSelection("warps") == true) add(Conflict.WARPS)

            settings("lootshare")?.let { lootshare ->
                val announce = sbo.lootshareMessage && lootshare.enabled("Skysoft", warn, "shareSecuredMessage", default = true)
                if (sbo.lootshareDisplay || announce) add(Conflict.LOOTSHARE)
            }
            if (sbo.partyCommands && settings("partyCommands")?.hasSelection("commands") == true) add(Conflict.PARTY_COMMANDS)
            if (sbo.sphinx && settings("sphinxHelper") != null) add(Conflict.SPHINX)
            if (sbo.profit && root.enabled("Skysoft", warn, "loot", "profitTrackers", "mythologicalRitual", "enabled")) add(Conflict.PROFIT)
        }
    }

    private fun JsonObject.hasSelection(key: String): Boolean =
        key !in this || (get(key) as? JsonArray)?.any { it is JsonPrimitive && it.isString && it.content.isNotBlank() } == true

    private fun JsonObject.matchesMobs(key: String, mobs: Set<RareMob>): Boolean {
        if (key !in this) return RareMob.INQ in mobs || RareMob.KING in mobs
        val selected = get(key) as? JsonArray ?: return false
        return mobs.any { mob -> JsonPrimitive(mob.display.uppercase().replace(' ', '_')) in selected }
    }

    private fun JsonObject.enabled(mod: String, warn: (String) -> Unit, vararg keys: String, default: Boolean = false): Boolean {
        return try {
            var value: JsonElement = this
            for (key in keys) value = value.jsonObject[key] ?: return default
            val flag = value.jsonPrimitive
            require(!flag.isString)
            flag.boolean
        } catch (_: IllegalArgumentException) {
            warn("Invalid $mod setting: ${keys.joinToString(".")}.")
            false
        }
    }
}
