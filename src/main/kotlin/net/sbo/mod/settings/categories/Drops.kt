package net.sbo.mod.settings.categories

import net.sbo.mod.config.Category
import net.sbo.mod.config.Option
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.obs.ObsReplayBuffer
import net.sbo.mod.diana.DropMessages
import net.sbo.mod.settings.previews.MessageKind
import net.sbo.mod.settings.previews.MessagePreview
import net.sbo.mod.settings.previews.MessageProps
import net.sbo.mod.SBO.mc
import net.sbo.mod.guis.AchievementsGui

object Drops : Category("Drops") {
    override val section = "Diana"
    override val description = "What happens when you drop something: chat and screen announcements, the drop messages, Medal clips and the OBS replay buffer."
    override val sharedByDefault = false

    enum class MedalDrop(override val label: String) : Option {
        CHIMERA("Chimera"),
        SHIMMERING_WOOL("Shimmering Wool"),
        BRAIN_FOOD("Brain Food"),
        LOOTING_7("Looting 7"),
        MINOS_RELIC("Minos Relic"),
        MANTI_CORE("Manti-core"),
        FATEFUL_STINGER("Fateful Stinger"),
        DAEDALUS_STICK("Daedalus Stick"),
        BRAIDED_GRIFFIN_FEATHER("Braided Griffin Feather"),
        MYTHOLOGICAL_DYE("Mythological Dye"),
        MYTH_THE_FISH("Myth the Fish"),
        CROWN_OF_GREED("Crown of Greed"),
        HILT_OF_REVELATIONS("Hilt of Revelations"),
        WASHED_UP_SOUVENIR("Washed-up Souvenir"),
        DWARF_TURTLE_SHELMET("Dwarf Turtle Shelmet"),
        CROCHET_TIGER_PLUSHIE("Crochet Tiger Plushie"),
        ANTIQUE_REMEDIES("Antique Remedies"),
        CRETAN_URN("Cretan Urn"),
    }

    /**
     * What an achievement shows when it unlocks, for Achievement Clips. Listed by id: the names often don't tell (Inquisitor
     * Double Trouble is a b2b Inquisitor). Anything not listed, like a new achievement, is [EVERYTHING_ELSE] and not clipped by default.
     */
    enum class AchievementKind(override val label: String, override val description: String) : Option {
        BACK_TO_BACK("Back-to-Back", "Every b2b and b2b2b of drops and mobs, like Back-to-Back Chimera or Inquisitor Double Trouble."),
        FIRSTS("Firsts", "Your first of each rare drop and rare mob, like your first Chimera or your first King Minos."),
        RARE_DROPS("Rare drops", "The rarest single drops, like a Mythological Dye, a Stinger or a drop at very high Magic Find, and a few secret ones."),
        BIG_HAULS("Big hauls", "The drop that completes a count of one event, like Chimera VIII or Got 'Em All."),
        EVERYTHING_ELSE("Everything else", "Milestones, bestiary, leaderboards, coins and the rest. Most unlock from your stats, so a clip usually shows nothing.");

        companion object {
            private val IDS: Map<Int, AchievementKind> = buildMap {
                // b2b and b2b2b of drops and mobs, Inquisitor Double Trouble (6) and Back-to-Back Goat (75)
                listOf(1, 2, 3, 5, 6, 7, 66, 67, 75, 81, 82, 87, 94, 95, 97, 98, 99, 100, 107, 108, 109, 110, 117, 140).forEach { put(it, BACK_TO_BACK) }
                // First drops, and the first Manticore (112), Sphinx (115) and King Minos (116)
                listOf(12, 13, 14, 16, 83, 111, 112, 113, 114, 115, 116).forEach { put(it, FIRSTS) }
                // Lootshared Stick and Relic, Phoenix, Myth the Fish, King's soul, Dye, Stinger, a drop at 210 and 240 Magic Find
                listOf(15, 17, 41, 42, 77, 86, 118, 119, 130, 141).forEach { put(it, RARE_DROPS) }
                // The drop that makes a count of one event: Chimera V-VIII, lootshare Chimera, swords, wool, brain food, crowns, cores, every drop
                listOf(8, 9, 10, 11, 73, 74, 78, 79, 85, 125, 126, 127, 128, 129, 131).forEach { put(it, BIG_HAULS) }
            }

            /** Counters, bestiary, leaderboards and coins unlock from stats, there is mostly nothing to see at that moment. */
            fun of(id: Int): AchievementKind = IDS[id] ?: EVERYTHING_ELSE
        }
    }

    /** The drops with a chat, title or party announce. The constant name is the item id. */
    enum class AnnounceDrop(override val label: String) : Option {
        CHIMERA("Chimera"),
        SHIMMERING_WOOL("Shimmering Wool"),
        BRAIN_FOOD("Brain Food"),
        LOOTING_7("Looting 7"),
        MINOS_RELIC("Minos Relic"),
        MANTI_CORE("Manti-core"),
        FATEFUL_STINGER("Fateful Stinger"),
        DAEDALUS_STICK("Daedalus Stick"),
        BRAIDED_GRIFFIN_FEATHER("Braided Griffin Feather"),
        MYTHOLOGICAL_DYE("Mythological Dye"),
        MYTH_THE_FISH("Myth the Fish"),
        CROWN_OF_GREED("Crown of Greed"),
        HILT_OF_REVELATIONS("Hilt of Revelations"),
    }

    init {
        sub {
            this.title = "Announcer"
        }
    }

    var dropAnnouncer by boolean(true) {
        this.name = literal("Drop Announcer")
        this.description = literal("Announces your rare drops in chat, on screen and in party chat. Pick where and which drops below.")
    }

    var lootAnnouncerChat by boolean(true) {
        this.name = literal("Chat")
        depends(::dropAnnouncer)
        this.description = literal("Announces relic/shelmet/plushie/remedies in chat.")
    }

    var hiltDropMessage by boolean(true) {
        this.name = literal("Hilt Drop Message")
        this.description = literal("Sends rare drop message for Hilt of Revelations, since Hypixel does not send one.")
    }

    var lootAnnouncerScreen by boolean(true) {
        this.name = literal("Screen")
        depends(::dropAnnouncer)
        this.description = literal("Announces chimera/stick/relic on screen.")
    }

    var announceCrownOfGreed by boolean(true) {
        this.name = literal("Crown of Greed Title")
        this.description = literal("Whether you want \"§6Crown Of Greed§r\" to appear on your screen when dropping one")
    }

    var lootAnnouncerParty by boolean(true) {
        this.name = literal("Party")
        depends(::dropAnnouncer)
        this.description = literal("Announces chimera/wool/stinger/food in party chat.")
    }

    var announcedDrops by options(AnnounceDrop.entries) {
        this.name = literal("Drops")
        depends(::dropAnnouncer)
        this.since = "0.8.1-beta.4"
        this.description = literal("The drops that get a chat, screen and party announce. Deselected drops are still tracked.")
    }

    var sendSinceMessage by boolean(true) {
        this.name = literal("Mobs Since Message")
        this.description = literal("Sends the chat Message with stat: [SBO] Took 120 Mobs to get a Minos Inquisitor!")
    }

    init {
        sub {
            this.title = "Custom Drop Messages"
            this.description = "Leave empty to use the default, the template icon inserts a template to start from and the reset icon clears the field. Use {mf} for Magic Find, {amount} for the drop amount this event, {since} for the mobs it took, {price} for the price, {percentage} for the drop/mob ratio and {lstext} for (LS) on lootshare drops. Colors can be used with & and a color code (stripped when announcing to party)."
        }
    }

    var customChimeraMessage: Array<String> by strings("") {
        this.template = "&6[SBO] &6&lRARE DROP! &dChimera! &b+{mf} ✯ Magic Find &b#{amount}"
        this.name = literal("Chimera")
        this.preview = { MessagePreview(MessageProps(MessageKind.DROP, ::customChimeraMessage)) }
        this.description = literal("{since}: inquisitor it took to drop the chim.")
    }

    var customManticoreMessage: Array<String> by strings("") {
        this.template = "&6[SBO] &6&lRARE DROP! &6Manti-Core! &b+{mf} ✯ Magic Find &b#{amount}"
        this.name = literal("Manti-core")
        this.preview = { MessagePreview(MessageProps(MessageKind.DROP, ::customManticoreMessage)) }
        this.description = literal("{since}: manti it took to drop the core.")
    }

    var customFatefulStingerMessage: Array<String> by strings("") {
        this.template = "&6[SBO] &6&lRARE DROP! &dFateful Stinger! &b+{mf} ✯ Magic Find &b#{amount}"
        this.name = literal("Fateful Stinger")
        this.preview = { MessagePreview(MessageProps(MessageKind.DROP, ::customFatefulStingerMessage)) }
        this.description = literal("{since}: manti it took to drop the stinger.")
    }

    var customBrainFoodMessage: Array<String> by strings("") {
        this.template = "&6[SBO] &6&lRARE DROP! &5Brain Food! &b+{mf} ✯ Magic Find &b#{amount}"
        this.name = literal("Brain Food")
        this.preview = { MessagePreview(MessageProps(MessageKind.DROP, ::customBrainFoodMessage)) }
        this.description = literal("{since}: sphinx it took to drop the food.")
    }

    var customLootingMessage: Array<String> by strings("") {
        this.template = "&6[SBO] &6&lRARE DROP! &dLooting 7! &b+{mf} ✯ Magic Find &b#{amount}"
        this.name = literal("Looting 7")
        this.preview = { MessagePreview(MessageProps(MessageKind.DROP, ::customLootingMessage)) }
        this.since = "0.8.0"
        this.description = literal("{since}: sphinx it took to drop the Looting 7 book.")
    }

    var customShimmeringWoolMessage: Array<String> by strings("") {
        this.template = "&6[SBO] &6&lRARE DROP! &6Shimmering Wool! &b+{mf} ✯ Magic Find &b#{amount}"
        this.name = literal("Shimmering Wool")
        this.preview = { MessagePreview(MessageProps(MessageKind.DROP, ::customShimmeringWoolMessage)) }
        this.description = literal("{since}: kings it took to drop the wool.")
    }

    var customDaedalusStickMessage: Array<String> by strings("") {
        this.template = "&6[SBO] &6&lRARE DROP! &6Daedalus Stick! &b+{mf} ✯ Magic Find &b#{amount}"
        this.name = literal("Daedalus Stick")
        this.since = "0.9.1-beta.1"
        this.preview = { MessagePreview(MessageProps(MessageKind.DROP, ::customDaedalusStickMessage)) }
        this.description = literal("{since} shows the number of Minotaurs since your last Daedalus Stick.")
    }

    var customMinosRelicMessage: Array<String> by strings("") {
        this.template = "&6[SBO] &6&lRARE DROP! &5Minos Relic! &b+{mf} ✯ Magic Find &b#{amount}"
        this.name = literal("Minos Relic")
        this.since = "0.9.1-beta.1"
        this.preview = { MessagePreview(MessageProps(MessageKind.DROP, ::customMinosRelicMessage)) }
        this.description = literal("{since} shows the number of Minos Champions since your last Minos Relic.")
    }

    init {
        button {
            title = "Send All Test Messages"
            text = "Send Test"
            description = "Shows each nonblank custom drop message in your chat."
            onClick {
                for (drop in DropMessages.CustomDrop.entries) {
                    val result = DropMessages.checkCustomDropMessage(drop.name, 400, false)
                    if (result.first) Chat.chat(result.second)
                }
            }
        }
    }

    init {
        sub {
            this.title = "Medal Clips"
            this.description = "Saves Medal clips on Diana drops. Requires Medal to be running locally."
        }
    }

    var medalEnabled by boolean(false) {
        this.name = literal("Medal Clips")
        this.description = literal("Saves Medal clips on selected Diana drops")
    }

    // Was one Clip ... switch per drop
    var medalClips by options(MedalDrop.entries) {
        this.name = literal("Drops")
        this.since = "0.7.2-beta.2"
        depends(::medalEnabled)
        this.description = literal("The drops that save a Medal clip.")
    }

    var medalClipDurationSeconds by int(30) {
        this.range = 1..120
        this.slider = true
        this.name = literal("Length")
        depends(::medalEnabled)
        this.description = literal("How long Medal clips should be")
    }

    var medalCaptureDelayMs by int(10000) {
        this.range = 0..60000
        this.slider = true
        this.name = literal("Capture Delay")
        depends(::medalEnabled)
        this.description = literal("Delay before Medal captures clips. Drops and achievements within it, or less than 2 seconds apart (up to 10 seconds), make one clip, named after the first drop.")
    }

    var medalAchievementClips by boolean(false) {
        this.name = literal("Medal Achievement Clips")
        this.since = "0.8.1"
        depends(::medalEnabled)
        this.description = literal("Also saves a Medal clip for the achievements picked under Achievement Clips. Only while the Diana tracker runs, not for achievements of older drops.")
    }

    init {
        sub {
            this.title = "OBS Replay Buffer"
            this.description = "Saves the OBS replay buffer on Diana drops and achievements. Needs OBS 28 or newer. In OBS: turn on Tools > WebSocket Server Settings > Enable WebSocket server, copy the password from Show Connect Info there into WebSocket Password below, and turn on Settings > Output > Replay Buffer > Enable Replay Buffer. Then test it with /sbotestobsclip."
        }
    }

    var obsEnabled by boolean(false) {
        this.name = literal("OBS Replay Buffer")
        this.since = "0.8.1"
        this.description = literal("Saves the OBS replay buffer on the selected drops and achievements. OBS keeps the clip length (Settings > Output > Replay Buffer). Test it with /sbotestobsclip.")
    }

    var obsClips by options(MedalDrop.entries) {
        this.name = literal("Drops")
        this.since = "0.8.1"
        depends(::obsEnabled)
        this.description = literal("The drops that save the replay buffer.")
    }

    var obsAchievementClips by boolean(true) {
        this.name = literal("OBS Achievement Clips")
        this.since = "0.8.1"
        depends(::obsEnabled)
        this.description = literal("Also saves the replay buffer for the achievements picked under Achievement Clips. Only while the Diana tracker runs, not for achievements of older drops.")
    }

    var obsSaveDelaySeconds by int(5) {
        this.range = 0..60
        this.slider = true
        this.name = literal("Save Delay")
        this.since = "0.8.1"
        depends(::obsEnabled)
        this.description = literal("Seconds to wait after the drop before saving, so the clip also shows what came after it. Drops and achievements within this time, or less than 2 seconds apart (up to 10 seconds), make one clip, named after the first drop.")
    }

    var obsFollowTracker by boolean(false) {
        this.name = literal("Run With Diana Tracker")
        this.since = "0.8.1"
        depends(::obsEnabled)
        this.description = literal("Starts the replay buffer when the Diana tracker starts running and stops it after a while without Diana. It only stops a replay buffer SBO started, not one you started yourself or one at another OBS address.")
    }

    var obsStopAfterMinutes by int(5) {
        this.range = 1..60
        this.slider = true
        this.name = literal("Stop After")
        this.since = "0.8.1"
        depends(::obsEnabled, ::obsFollowTracker)
        this.description = literal("Minutes without a dug burrow, mob or drop before the replay buffer stops. Stopping throws away what it recorded, so not after every short break.")
    }

    var obsChatControls by boolean(false) {
        this.name = literal("Clip Controls in Chat")
        this.since = "0.8.1"
        depends(::obsEnabled)
        this.description = literal("After each clip SBO names the file after the drop or achievement, like \"Daedalus Stick Drop #3 2026-12-16 20-12-31.mp4\", and posts [Open], [Folder] and [Delete] in chat. Only for OBS on this PC. A clip you save yourself at the same moment leaves both files as they are.")
        this.warning = "SBO renames the clips OBS saves and opens files and folders on your PC when you click [Open] or [Folder] in chat. [Delete] deletes the clip for good after you confirm, it does not go to the recycle bin."
        this.risk = "Only use it if you are fine with SBO touching your clip files."
    }

    var obsAddress by string("ws://localhost:4455") {
        this.name = literal("WebSocket Address")
        this.since = "0.8.1"
        depends(::obsEnabled)
        this.description = literal("Where the OBS WebSocket server listens, ws://localhost:4455 by default.")
    }

    init {
        button {
            title = "WebSocket Password"
            text = "Set"
            description = "The password from Tools > WebSocket Server Settings > Show Connect Info in OBS. Saved on this PC only, out of the settings and the chat."
            condition = { obsEnabled }
            onClick { mc.schedule { ObsReplayBuffer.askPassword() } }
        }
    }

    init {
        sub {
            this.title = "Achievement Clips"
            this.description = "Which achievements Medal and OBS clip: the kinds below, and the ones you clip or skip by hand with the camera in /sboachievements."
        }
    }

    var achievementClipKinds by options(AchievementKind.BACK_TO_BACK, AchievementKind.FIRSTS, AchievementKind.RARE_DROPS) {
        this.name = literal("Kinds")
        this.since = "0.8.1"
        dependsAny(::medalAchievementClips, ::obsAchievementClips)
        this.description = literal(
            """
            What to clip when an achievement unlocks. The camera in /sboachievements changes single ones.

            - Back-to-Back: every b2b and b2b2b, also of mobs
            - Firsts: your first of each rare drop and rare mob
            - Rare drops: the rarest single drops, some secret
            - Big hauls: Chimera VIII, Got 'Em All and other counts
            - Everything else: milestones, bestiary, leaderboards, coins
            """.trimIndent()
        )
    }

    init {
        button {
            title = "Pick Achievements"
            text = "Open"
            description = "Opens the achievements: the camera on each one shows whether it is clipped, a click clips it or skips it. Also /sboachievements."
            onClick { mc.schedule { AchievementsGui.open() } }
        }
    }
}
