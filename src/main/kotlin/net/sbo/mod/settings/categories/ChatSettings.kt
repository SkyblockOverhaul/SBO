package net.sbo.mod.settings.categories

import java.awt.Color
import net.sbo.mod.config.Category
import net.sbo.mod.config.Option

object ChatSettings : Category("Chat") {
    override val description = "Chat messages, party commands and waypoints from coordinates in chat."
    override val section = "Quality of Life"
    override val sharedByDefault = false

    enum class HiddenMessage(override val label: String, override val description: String) : Option {
        DIANA("Diana spam", "The treasure arrow hint, ability cooldown, Warping..., blocks in the way, no burrow found, burrow defenders, burrow dug, Griffin Feather, Mythos Fragment and dug out coins messages."),
        AUTOPET("Autopet", "All autopet messages."),
        IMPLOSION("Implosion", "All implosion messages."),
        SACKS("Sacks", "All sack messages."),
        KILL_COMBO("Kill Combo", "The Kill Combo gain and expired messages."),
        LOOTSHARE("Lootshare", "Only hides the lootshare party messages of SBO users in chat. The lootshare party overlay still sees them and keeps working."),
        CHARM("Charm", "The CHARM shard messages of Diana mobs."),
        COCOON("Cocoon", "The CAUGHT cocoon messages."),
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

    var assumeMuted by boolean(false) {
        this.name = literal("Assume Muted")
        this.description = literal("Assumes you are muted and instead of running /pc to send mod messages always prefers to send them client-side to yourself only.")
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
        this.description = literal("Answers commands like !warp or !tps that players in your party write. Pick which commands below.")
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
        this.description = literal("Enables !transfer [Player] command. (if no player is defined it transfers the party to the command writer)")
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
        this.description = literal("Sends your time in party chat. (!time)")
    }

    var tpsCommand by boolean(true) {
        depends(::partyCommands)
        this.name = literal("!tps")
        this.description = literal("Sends the server tps in party chat. (!tps)")
    }

    var dianaPartyCommands by boolean(true) {
        depends(::partyCommands)
        this.name = literal("Diana Stats Commands")
        this.description = literal("Enable Diana party commands. (!chim, !inq, !relic, !stick, !since, !burrow, !mob) (note: you need to have Diana tracker enabled)")
    }

    var blockUser by boolean(true) {
        depends(::partyCommands)
        this.name = "!block and !unblock"
        this.description = "Enables the !block [Player] and !unblock [Player] command."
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
