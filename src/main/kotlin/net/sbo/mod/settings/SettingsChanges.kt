package net.sbo.mod.settings

import net.sbo.mod.SBO
import net.sbo.mod.SBO.mc
import net.sbo.mod.config.ConfigEntry
import net.sbo.mod.config.ModVersion
import net.sbo.mod.config.WhatsNew
import net.sbo.mod.config.isOn
import net.sbo.mod.config.newSettings
import net.sbo.mod.config.stripFormatting
import net.sbo.mod.config.switchTo
import net.sbo.mod.config.switchable
import net.sbo.mod.guis.HubGui
import net.sbo.mod.settings.categories.General
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.events.annotations.SboModule

// The settings new to a player after updating, for What's New in the settings and the "Disable All New Settings" switch.
// A beta lists what that beta added, a release everything its betas added; versions the player skipped are included too.
@SboModule
object SettingsChanges {
    private val current: ModVersion? by lazy { ModVersion.parse(SBO.version) }

    // Settings with a "since" after this one are listed, null when there is nothing to list (a new installation)
    private var after: ModVersion? = null

    /** After the config and SboData are loaded, before the features read their settings. */
    fun init() {
        val current = current ?: return
        val data = DataManager.sboData
        if (data.settingsVersion != SBO.version) {
            val last = ModVersion.parse(data.settingsVersion)
            if (last == null && !Settings.existed) {
                // A new install, every setting is new so none is
                data.settingsPreviousVersion = SBO.version
            } else {
                data.settingsPreviousVersion = data.settingsVersion
                // Only what arrived since the version the player ran, a setting turned back on isn't turned off again
                if (General.disableNewSettings) turnOffNew(last ?: current.lineStart, current)
            }
            data.settingsVersion = SBO.version
            data.save()
        }
        val previous = ModVersion.parse(data.settingsPreviousVersion)
        after = when (previous) {
            current -> null
            null -> current.lineStart
            else -> minOf(previous, current.lineStart)
        }
    }

    private fun turnOffNew(after: ModVersion, upTo: ModVersion) {
        val turnedOff = newSettings(Settings, after, upTo)
            .asSequence()
            .map { it.element as ConfigEntry<*> }
            .filter { switchable(it) && isOn(it) && it.value == it.default }
            .toList()
        if (turnedOff.isEmpty()) return
        turnedOff.forEach { switchTo(it, false) }
        Settings.save()
        SBO.logger.info("Turned off {} new settings: {}", turnedOff.size, turnedOff.joinToString { it.id })
    }

    private fun hits() = after?.let { after -> current?.let { newSettings(Settings, after, it) } }.orEmpty()

    /**
     * Changes without a new setting, shown in the What's New card of the hub above the new settings. Each is the
     * version it came in, a short name and a description shown under the name. Listed like the settings by their version.
     */
    private val NOTES = listOf(
        Triple("0.8.1-beta.6", "New Hub", "SBO knows the Hub after the Hypixel update: the fairy forest goes further east and the old colosseum is gone."),
        Triple("0.8.1-beta.6", "Arrow Guesses", "Guesses in the new part of the fairy forest are valid now. Before they were thrown away as outside the Hub."),
        Triple("0.8.1-beta.6", "Look For Max Chains", "Uses the burrow spots of the new Hub. Spots in the new forest are shown, the ones of the old colosseum are gone."),
        Triple("0.8.1-beta.6", "Warp By Travel Time", "Knows the ground and the trees of the new Hub, so flying times there are right."),
        Triple("0.8.1-beta.6", "Hub Island Only", "The Chunk Cache keeps the chunks of the new Hub island and drops the ones that are gone."),
        Triple("0.8.1-beta.7", "Diana Stats", "Mobs since Inquisitor, King, Manticore and Sphinx count again with Autopet. A pet item swap like the Four-Eyed Fish no longer brings back an old pet from the Hypixel API."),
        Triple("0.8.1-beta.7", "Bestiary", "Leveled mobs like [Lv315] Exalted Sphinx no longer show up as +0 rows."),
        Triple("0.8.1-beta.8", "Diana Stats", "No more fake b2b2b in chat. SBO only trusts your pet from Autopet, the tab list or /pets. Until it knows your pet every mob counts."),
        Triple("0.8.1-beta.9", "Diana Stats", "The pet from the tab list is read right. Another line like Burrows Dug was taken as your pet before. Saved pets are forgotten once."),
        Triple("0.8.1", "Rare Drops", "A custom drop message that starts with RARE DROP! no longer counts as a new drop. Before, it froze the game and spammed party chat."),
        Triple("0.8.1", "Spade Settings", "The Spade category is gone. Its settings are in Burrows now: Spade Guess and Find Max Chains under Guesses, the others under Spade."),
        Triple("0.8.1", "Setting Previews", "Waypoints, tracker looks, drop, lootshare and spawn messages, the spawn title and the mob glows show a live preview in the panel of their setting."),
        Triple("0.8.1", "Waypoints Kept Over Restarts", "Burrows, guesses and running chains are still there after restarting the game, until their 30 minutes are over."),
        Triple("0.8.1", "HUD Editor", "In /sboguis overlays snap to the screen center, the edges and each other. G shows a grid, S turns snapping off, B the blur and H lists the controls."),
        Triple("0.8.1", "Party Finder", "Invites after a join request are accepted again, they were not since 0.8.0. Without verified BPH it shows how much more playtime you need."),
        Triple("0.8.1", "Arrow Guesses", "Late burrow particles no longer throw away a right guess. A start burrow no longer gets the chain end color."),
        Triple("0.8.1", "Diana Tracker", "Supercrafting Enchanted Ancient Claws no longer doubles the claw profit."),
        Triple("0.8.1", "Diana Stats", "Only a Griffin below the needed rarity skips the rare mob counters. Other pets, like an Autopet swap in combat, count."),
        Triple("0.8.1", "Waypoints on 26.3", "The game no longer crashes with Improved Transparency on."),
        Triple("0.8.1", "Customizer", "A selected preset with the default look no longer leaves the window empty."),
        Triple("0.9.0", "Minecraft 26.4", "SBO runs on Minecraft 26.4 and 26.4.1 now, next to 26.2 and 26.3."),
        Triple("0.9.0", "Overlays", "Overlays make room for the chat while it is open. In /sboguis you select, drag and snap them exactly where you see them."),
        Triple("0.9.0", "OBS Password", "Set it with the WebSocket Password button in the OBS settings. /sboobspassword is gone, because Minecraft saves every command you type to a file."),
        Triple("0.9.0", "Diana Chains", "Burrows, guesses and running chains are kept per SkyBlock profile. /sborecoverchains brings back progress from before SBO knew your profile."),
        Triple("0.9.0", "Arrow Guesses", "SBO tries a failed guess again before it tells you to use your spade. Right click digging starts a guess too."),
        Triple("0.9.0", "Look For Max Chains", "Starts again after you reset your burrows at Diana or when no waypoints are left."),
        Triple("0.9.0", "Lootshare", "Lootshare Secured triggers on your first qualifying hit again and works without the Lootshare Display. Damage is only sent for mobs you shared with your current party."),
        Triple("0.9.0", "Party Commands", "They work in co-op chat too. !pb sends your best and average rare mob kill times, and !stats without a name sends your own stats."),
        Triple("0.9.0", "Party Finder", "Auto requeue only lists your party again when it left the queue because it was full and you are still on its island."),
        Triple("0.9.0", "Hide Messages", "Mobs TP hides the message when a Diana mob strayed too far and returned to its burrow."),
        Triple("0.9.0", "Mod Conflicts", "SBO tells you in chat when SkyHanni or Skysoft do the same Diana job twice. Click the message to open that setting."),
        Triple("0.9.0", "Party Messages", "Several messages in a row, like drop, kill time and damage, no longer end in Hypixel telling you to slow down."),
        Triple("0.9.0", "Rare Drops", "The drop message you see shows the right drop chance again."),
        Triple("0.9.0", "Crown of Avarice", "Its coins count in the loot tracker with the Crown tracker off. They are worth nothing with NPC only prices."),
        Triple("0.9.0", "Saved Data", "Damaged SBO files are repaired where possible and the original is kept. Profiles no longer overwrite each other."),
        Triple("0.9.0", "Settings Codes", "Codes for sharing settings are much shorter. Old codes still work, but older SBO versions can not read the new ones."),
        Triple("0.9.0", "Copy Logs", "/sbocopylogs uploads a game log to mclo.gs and copies the link. Handy when you need help on our Discord."),
    )

    /** The [NOTES] since the last update as name and description, newest first. Empty on a new install. */
    fun releaseNotes(): List<Pair<String, String>> {
        val after = after ?: return emptyList()
        val upTo = current ?: return emptyList()
        return NOTES.asSequence().mapNotNull { (version, name, description) ->
            ModVersion.parse(version)?.takeIf { it > after && it <= upTo }?.let { it to (name to description) }
        }.sortedByDescending { it.first }.map { it.second }.toList()
    }

    /** The settings new since the last update as name and description, newest first. Empty on a new install. */
    fun newSettings(): List<Pair<String, String>> = hits().mapNotNull { hit ->
        (hit.element as? ConfigEntry<*>)?.let { it.name.stripFormatting() to it.description.stripFormatting() }
    }

    /** null while there is nothing new. [force] opens the settings on it even after it was seen once. */
    fun whatsNew(force: Boolean = false): WhatsNew? {
        val hits = hits()
        if (hits.isEmpty()) return null
        val data = DataManager.sboData
        return WhatsNew(
            title = "What's New in ${SBO.version}",
            text = "The settings added since your last update. Each one says what it does and can be switched right here, " +
                "Enable all and Disable all switch every new feature at once. Click where a setting is (under its name) to see it in its category.",
            hits = hits,
            openFirst = force || data.whatsNewOpenedVersion != SBO.version,
            seen = data.whatsNewOpenedVersion == SBO.version,
            extra = General.entries.firstOrNull { it.id == "disableNewSettings" },
            onOpened = {
                if (data.whatsNewOpenedVersion != SBO.version) {
                    data.whatsNewOpenedVersion = SBO.version
                    data.save()
                }
            },
        )
    }

    /** Once per version, after joining SkyBlock: a chat message that opens What's New. */
    fun announce() {
        val data = DataManager.sboData
        if (data.whatsNewChatVersion == SBO.version) return
        data.whatsNewChatVersion = SBO.version
        data.save()
        val count = hits().size
        // Not needed once the settings were opened, they showed What's New already
        if (count == 0 || data.whatsNewOpenedVersion == SBO.version) return
        val settings = if (count == 1) "1 new setting" else "$count new settings"
        Chat.clickableChat(
            "§6[SBO] §e$settings in §a${SBO.version}§e, see what they do and switch them off if you like. §b[Click]",
            "§eOpen What's New in the SBO settings"
        ) { mc.schedule { HubGui.openSettings(whatsNew = true) } }
    }
}
