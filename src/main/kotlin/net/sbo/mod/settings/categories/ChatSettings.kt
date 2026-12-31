package net.sbo.mod.settings.categories

import java.awt.Color
import net.sbo.mod.config.Category
import net.sbo.mod.config.Option

object ChatSettings : Category("Chat") {
    override val description = "Chat messages, party commands and waypoints from coordinates in chat."
    override val section = "Quality of Life"
    override val sharedByDefault = false

    enum class HiddenMessage(override val label: String, override val description: String, override val wip: Boolean = false) : Option {
        SPADE("Spade", "The treasure arrow hint, no burrow found, blocks in the way and ability cooldown messages. Pick which in Spade Messages."),
        WARPING("Warping", "The Warping... message."),
        BURROWS("Burrows", "The burrow dug, mob dug and burrow defender messages. Pick which in Burrow Messages."),
        BURROW_LOOT("Burrow loot", "The Griffin Feather, Mythos Fragment and dug out coins messages. Pick which in Burrow Loot Messages."),
        SPHINX("Sphinx question", "The Sphinx question with its answers, taken out of chat once you answered it, and the Right answer! message.", wip = true),
        AUTOPET("Autopet", "All autopet messages."),
        IMPLOSION("Implosion", "All implosion messages."),
        SACKS("Sacks", "All sack messages."),
        KILL_COMBO("Kill Combo", "The Kill Combo gain and expired messages."),
        LOOTSHARE("Lootshare", "Only hides the lootshare party messages of SBO users in chat. The lootshare party overlay still sees them and keeps working."),
        CHARM("Charm", "The CHARM shard messages of Diana mobs."),
        COCOON("Cocoon", "The CAUGHT cocoon messages."),
        MOB_TP("Mobs TP", "The mobs returning to their burrow message. (e.g: Your Empyrean Siamese Lynx strayed too far from it's burrow and has returned...)"),
    }

    /** The single messages of [HiddenMessage.SPADE]. */
    enum class SpadeMessage(override val label: String, override val description: String) : Option {
        ARROW_HINT("Arrow hint", "Follow the arrows!"),
        NO_BURROW("No burrow found", "Couldn't find an appropriate burrow, try again!"),
        BLOCKS_IN_WAY("Blocks in the way", "There are blocks in the way!"),
        COOLDOWN("Ability cooldown", "This ability is on cooldown for ..."),
    }

    /** The single messages of [HiddenMessage.BURROWS]. */
    enum class BurrowMessage(override val label: String, override val description: String) : Option {
        BURROW_DUG("Burrow dug", "You dug out a Griffin Burrow! and You finished the Griffin burrow chain!"),
        MOB_DUG("Mob dug", "You dug out a mob, like a Minos Hunter or a Siamese Lynx."),
        DEFENDERS("Burrow defenders", "Defeat all the burrow defenders in order to dig it!"),
    }

    /** The single messages of [HiddenMessage.BURROW_LOOT]. */
    enum class BurrowLootMessage(override val label: String, override val description: String) : Option {
        GRIFFIN_FEATHER("Griffin Feather", "RARE DROP! You dug out a Griffin Feather!"),
        MYTHOS_FRAGMENT("Mythos Fragment", "RARE DROP! You dug out a Mythos Fragment!"),
        COINS("Coins", "Wow! You dug out ... coins!"),
    }

    init {
        sub {
            this.title = "Chat"
        }
    }

    // Was one Hide ... Messages switch each
    var hideMessages by options<HiddenMessage> {
        this.name = literal("Hide Messages")
        this.since = "0.8.1-beta.4"
        this.description = literal("Chat messages to hide, hover an option for which ones.")
    }

    var hideSpadeMessages by options(SpadeMessage.entries) {
        this.name = literal("Spade Messages")
        this.since = "0.8.1-beta.5"
        this.description = literal("Which spade messages Spade in Hide Messages hides.")
        depends(state(::hideMessages, "hides Spade") { HiddenMessage.SPADE in it })
    }

    var hideBurrowMessages by options(BurrowMessage.entries) {
        this.name = literal("Burrow Messages")
        this.since = "0.8.1-beta.5"
        this.description = literal("Which burrow messages Burrows in Hide Messages hides.")
        depends(state(::hideMessages, "hides Burrows") { HiddenMessage.BURROWS in it })
    }

    var hideBurrowLootMessages by options(BurrowLootMessage.entries) {
        this.name = literal("Burrow Loot Messages")
        this.since = "0.8.1-beta.5"
        this.description = literal("Which loot messages Burrow loot in Hide Messages hides.")
        depends(state(::hideMessages, "hides Burrow loot") { HiddenMessage.BURROW_LOOT in it })
    }

    /** True when [message] is hidden. Its group in Hide Messages and the message itself both have to be picked. */
    fun hides(message: SpadeMessage) = HiddenMessage.SPADE in hideMessages && message in hideSpadeMessages

    /** True when [message] is hidden. Its group in Hide Messages and the message itself both have to be picked. */
    fun hides(message: BurrowMessage) = HiddenMessage.BURROWS in hideMessages && message in hideBurrowMessages

    /** True when [message] is hidden. Its group in Hide Messages and the message itself both have to be picked. */
    fun hides(message: BurrowLootMessage) = HiddenMessage.BURROW_LOOT in hideMessages && message in hideBurrowLootMessages

    var assumeMuted by boolean(false) {
        this.name = literal("Assume Muted")
        this.description = literal("Assumes you are muted and instead of running /pc to send mod messages always prefers to send them client-side to yourself only.")
    }

    var resendRefusedMessages by boolean(false) {
        this.name = literal("Resend Refused Messages")
        this.description = literal("Hypixel refuses a message that is close to your last one with \"You cannot say the same message twice!\". Coordinates a few blocks apart count as the same. SBO then hides that error and sends its coordinates, rare mob and kill messages again with a short random tag at the end.")
        this.since = "0.8.1-beta.5"
        this.wip = true
    }

    var phoenixAnnouncer by boolean(true) {
        this.name = literal("Phoenix Announcer")
        this.description = literal("Announces on screen when you drop a phoenix pet.")
    }

    init {
        sub {
            this.title = "Party Commands"
        }
    }

    var partyCommands by boolean(true) {
        this.name = literal("Party Commands")
        this.description = literal("Answers commands in party and co-op chat. Party management and player blocking only work in party chat.")
    }

    var warpCommand by boolean(false) {
        depends(::partyCommands)
        this.name = literal("!warp")
        this.description = literal("Enables !w, !warp command.")
    }

    var allinviteCommand by boolean(false) {
        depends(::partyCommands)
        this.name = literal("!allinvite")
        this.description = literal("Enables !allinv, !allinvite command.")
    }

    var transferCommand by boolean(false) {
        depends(::partyCommands)
        this.name = literal("!transfer")
        this.description = literal("Enables !transfer [Player] command, also known as !ptme. (if no player is defined it transfers the party to the command writer)")
    }

    var moteCommand by boolean(false) {
        depends(::partyCommands)
        this.name = literal("!promote and !demote")
        this.description = literal("Enables !promote/demote [Player] command. (if no player is defined it pro/demotes the command writer)")
    }

    var carrotCommand by boolean(false) {
        depends(::partyCommands)
        this.name = literal("!carrot")
        this.description = literal("Enables the !carrot command.")
    }

    var timeCommand by boolean(false) {
        depends(::partyCommands)
        this.name = literal("!time")
        this.description = literal("Sends your time in party or co-op chat. (!time)")
    }

    var tpsCommand by boolean(true) {
        depends(::partyCommands)
        this.name = literal("!tps")
        this.description = literal("Sends the server tps in party or co-op chat. (!tps)")
    }

    var dianaPartyCommands by boolean(true) {
        depends(::partyCommands)
        this.name = literal("Diana Stats Commands")
        this.description = literal("Enable Diana commands in party and co-op chat. (!chim, !inq, !relic, !stick, !since, !burrow, !mob, !stats {player}) (note: you need to have Diana tracker enabled)")
    }

    var blockUser by boolean(true) {
        depends(::partyCommands)
        this.name = "!block and !unblock"
        this.description = "Enables the !block [Player] and !unblock [Player] command."
    }

    var helpCommand by boolean(true) {
        depends(::partyCommands, ::dianaPartyCommands)
        this.name = literal("!help")
        this.description = literal("Lists the Diana commands in your own chat when someone writes !help in party or co-op chat. Nothing is sent to the others.")
        this.since = "0.9.1-beta.1"
    }

    var versionCommand by boolean(true) {
        depends(::partyCommands)
        this.name = literal("!version")
        this.description = literal("Sends your SBO and Minecraft version in party or co-op chat. (!version)")
        this.since = "0.9.1-beta.1"
    }

    var queueCommand by boolean(true) {
        depends(::partyCommands)
        this.name = literal("!q")
        this.description = literal("Sends whether your party is in the Party Finder queue. Only answers while you are the party leader. (!q)")
        this.since = "0.9.1-beta.1"
    }

    var roleCommand by boolean(true) {
        depends(::partyCommands)
        this.name = literal("!role")
        this.description = literal("Lets members of your Party Finder party change their role with !role [Role]. Only works while you are the party leader. Members also need it to change their role in the Party Finder window.")
        this.since = "0.9.1-beta.1"
    }

    init {
        sub {
            this.title = "Chat Waypoints"
        }
    }

    var patcherWaypoints by boolean(true) {
        this.name = literal("Chat Waypoints")
        this.description = literal("Creates waypoints from chat messages. (format: x: 20, y: 60, z: 80)")
    }

    var OtherWaypointColor by color(
        Color(0.0f, 0.2f, 1.0f).rgb) {
        this.name = literal("Color")
        depends(::patcherWaypoints)
        this.description = literal("Pick a color for other waypoints, e.g., waypoints created from non-SBO player-sent coordinates. (Separate from rare mob color)")
        this.allowAlpha = false
    }
}
