package net.sbo.mod.utils.data.configs.sbo

import com.google.gson.annotations.SerializedName
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.configs.achievements.AchievementsView

@Suppress("ConstructorPropertyCouldBeVal") // Gson needs writable fields when it reloads the saved mod data.
data class SboData(
    var effects: List<Effect> = emptyList(),
    var resetVersion: String = "0.1.3",
    var changelogVersion: String = "1.0.0",
    // For What's New in the settings (SettingsChanges): the version run last, the one before it, and the version What's New was opened and announced for
    var settingsVersion: String = "",
    var settingsPreviousVersion: String = "",
    var whatsNewOpenedVersion: String = "",
    var whatsNewChatVersion: String = "",
    var downloadMsg: Boolean = false,
    var hideTrackerLines: MutableSet<String> = mutableSetOf(),
    var collapsedOverlays: MutableSet<String> = mutableSetOf(), // overlay names collapsed with their eye, only in the inventory
    var hudEditorGrid: Boolean = false, // /sboguis: grid lines, overlays dragged onto them
    var hudEditorSnap: Boolean = true, // /sboguis: dragged overlays snap to the screen center and edges and to other overlays
    var hudEditorBlur: Boolean = true, // /sboguis: blur the world behind like other menus, B turns it off
    var trackerOrder: MutableMap<String, MutableList<String>> = mutableMapOf(), // "loot"/"mobs"/"stats" -> line keys for the "Custom" sort, missing lines go last
    var suppressedMessages: MutableSet<String> = mutableSetOf(),
    var partyBlacklist: List<String> = emptyList(),
    var achievementFilter: String = "Locked",
    // null until the achievements window saves it, then achievementFilter is no longer used
    var achievementsView: AchievementsView? = null,
    /** Set after an achievements upload, cleared once the server took the account out of the global numbers. */
    var achievementsShared: Boolean = false,
    // Achievements clipped or skipped by hand in the achievements window, over the kinds and rarity of Achievement Clips
    var clipAchievements: MutableSet<Int> = mutableSetOf(),
    var skipAchievementClips: MutableSet<Int> = mutableSetOf(),
    var sboKey: String = "", // legacy, moved to ~/.sbo
    var cloudSync: MutableMap<String, CloudSyncState> = mutableMapOf(), // account uuid -> state
    var cloudSyncUiScale: Float? = null, // null = the global size, see UiScale
    var eventsUiScale: Float? = null, // null = the global size, see UiScale
    var eventsSort: String = "year",
    var eventsChartView: String = "value",
    var eventsHiddenLines: MutableList<String> = mutableListOf(),
    var pfOnboardingSeen: Boolean = false,
    var trackerLookAnswered: Boolean = false, // the new tracker look notice was answered with /sbolegacylook
    @SerializedName("customizerInTab", alternate = ["badgesInTab"]) var customizerInTab: Boolean = true,
    @SerializedName("customizerInChat", alternate = ["badgesInChat"]) var customizerInChat: Boolean = true,
    @SerializedName("customizerOwnInF5", alternate = ["badgeOwnInF5"]) var customizerOwnInF5: Boolean = true,
    /** Whose names inside chat messages look like the sender's: "off", "own" or "all", see [SboCustomizer.NAMES_OFF]. */
    @SerializedName("customizerNamesInChat", alternate = ["badgeNamesInChat"]) var customizerNamesInChat: String = "off",
    /** Apply the player's chat rank style to ranks before names in messages and server notices. */
    var customizerNamesRank: Boolean = false,
    /** Names inside chat messages get the team tag too, not only their color. */
    @SerializedName("customizerNamesTag", alternate = ["badgeNamesTag"]) var customizerNamesTag: Boolean = true,
    /** The names [customizerNamesInChat] picks are colored in all drawn text: menus, titles, scoreboard, signs. */
    @SerializedName("customizerReplaceEverywhere", alternate = ["badgeReplaceEverywhere"]) var customizerReplaceEverywhere: Boolean = false,
    @SerializedName("customizerAnimationsOfOthers", alternate = ["badgeAnimationsOfOthers"]) var customizerAnimationsOfOthers: Boolean = true,
    /** Whether the letters of other players' customizers move above heads, apart from their colors. */
    @SerializedName("customizerMotionOfOthers", alternate = ["badgeMotionOfOthers"]) var customizerMotionOfOthers: Boolean = true,
    /** Off, every customizer in the tab list stands still, your own too. */
    @SerializedName("customizerAnimationsInTab", alternate = ["badgeAnimationsInTab"]) var customizerAnimationsInTab: Boolean = true,
    /** Whose customizer colors and motion move in chat: "off", "own" or "all", see [SboCustomizer.NAMES_OFF]. */
    @SerializedName("customizerAnimationsInChat", alternate = ["badgeAnimationsInChat"]) var customizerAnimationsInChat: String = "own",
    /** Symbols and text styles (bold, italic...) of other players' names. */
    @SerializedName("customizerLooksOfOthers", alternate = ["badgeLooksOfOthers"]) var customizerLooksOfOthers: Boolean = true,
    @SerializedName("customizerSizesOfOthers", alternate = ["badgeSizesOfOthers"]) var customizerSizesOfOthers: Boolean = true,
    /** Hides other supporters in Dungeons and Kuudra. The team and your own customizer still show. */
    var customizerHideInRuns: Boolean = false,
    /** Local display preferences, keyed by the username as entered. */
    var customizerBlacklist: Map<String, CustomizerScope> = emptyMap(),
    /** Other supporters above heads: names keep the colors Hypixel gives them and the stat line shows plain. Tab list and chat stay. */
    var customizerPlainHeads: Boolean = false,
    /** Text size of the customizer line above heads, only on your screen. */
    @SerializedName("customizerLineSize", alternate = ["badgeLineSize"]) var customizerLineSize: Float = 1f,
    /** Text size of every player's name line above heads, only on your screen. */
    @SerializedName("customizerNameSize", alternate = ["badgeNameSize"]) var customizerNameSize: Float = 1f,
    /** Account uuid to whether it may use the customizer. */
    @SerializedName("customizerAccess", alternate = ["badgeAccess"]) var customizerAccess: MutableMap<String, Boolean> = mutableMapOf(),
    var configName: String = "Default", // the preset in use, the Presets menu saves every change into it too
    // Cloud Sync combines both sides on its own when they both changed. It is uploaded, so it is the same on every PC
    var cloudAutoMerge: Boolean = true,
    var chainTargets: List<ChainTarget> = emptyList(),
    var rareMobKillTimeBestsNs: Map<String, Long> = emptyMap(),
    var rareMobKillTimeTotals: Map<String, KillTimeTotals> = emptyMap(),
    /** The SkyBlock profile the Diana data is loaded for, "" before the first one. See ProfileData. */
    var lastProfileId: String = "",
    /** SkyBlock profiles whose player said the Diana data from before the profiles is not theirs, see ProfileData. */
    var notOldDataProfiles: MutableSet<String> = mutableSetOf(),
    /** The SkyBlock profile that has the Diana data from before the profiles while SBO asks about it, "" once the player answered. */
    var oldDataQuestionProfile: String = "",
    /** The names Hypixel shows for the SkyBlock profiles (like Papaya), by profile id. */
    var profileNames: MutableMap<String, String> = mutableMapOf(),
    /** How long flying takes this player compared to the default, learned by TravelTime. */
    var travelFlyScale: Double = 1.0,
    /** What each warp costs this player over flying from where it lands, in seconds, learned by TravelTime. */
    var travelWarpSeconds: MutableMap<String, Double> = mutableMapOf(),
) {
    fun save() = DataManager.save(DataManager::sboData)
}

enum class CustomizerScope(val label: String, val description: String) {
    OUTSIDE_CHAT("Hide outside chat", "Hide their custom name and rank in menus, the scoreboard, the tab list and above their head. Leave chat unchanged."),
    MENTIONS("Hide mentions", "Hide their custom name in what people say, including their own messages. Leave the sender and other places unchanged."),
    SENDER_ONLY("Sender only", "Only allow their custom name and rank when they send a chat message. Hide mentions and all styling outside chat."),
    EVERYWHERE("Hide everywhere", "Hide their custom name and rank everywhere, including when they send a message.");

    val hidesMentions get() = this != OUTSIDE_CHAT
    val hidesOutsideChat get() = this != MENTIONS
}

data class KillTimeTotals(val totalNs: Long = 0, val count: Long = 0) {
    val averageNs: Long? get() = if (count > 0) totalNs / count else null
}

data class CloudSyncState(
    var version: Int = 0, // 0 = never synced
    var slot: String? = null, // the cloud save the version is of, null = "sbo" from before "sbov2"
    var counter: Long = 0,
    var hash: String = "", // last synced state
    var autoSync: Boolean? = null, // null = not set on this PC yet
    var premium: Boolean? = null, // null = never asked
)
