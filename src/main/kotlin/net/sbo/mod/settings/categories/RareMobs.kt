package net.sbo.mod.settings.categories

import java.awt.Color
import net.sbo.mod.config.Category
import net.sbo.mod.settings.previews.MessageKind
import net.sbo.mod.settings.previews.MessagePreview
import net.sbo.mod.settings.previews.MessageProps
import net.sbo.mod.settings.previews.FadePlayersPreview
import net.sbo.mod.settings.previews.LynxGlowPreview
import net.sbo.mod.settings.previews.RareMobGlowPreview
import net.sbo.mod.settings.previews.SpawnTitlePreview
import net.sbo.mod.config.Option
import net.sbo.mod.diana.DropMessages
import net.sbo.mod.diana.highlight.ExtraHighlightMob
import net.sbo.mod.diana.highlight.ExtraHighlightPreview
import net.sbo.mod.diana.highlight.ExtraHighlightStyle
import net.sbo.mod.diana.highlight.ExtraHighlightTracers
import net.sbo.mod.diana.LootshareDisplay
import net.sbo.mod.diana.RareMob
import net.sbo.mod.utils.chat.Chat

object RareMobs : Category("Rare Mobs") {

    override val description = "Inquisitor, Manticore, King Minos and Sphinx: sharing, waypoints, highlights, lootshare, alerts and spawn messages."

    override val section = "Diana"

    init {
        sub {
            this.title = "Sharing"
        }
    }

    var shareRareMob by boolean(true) {
        this.name = literal("Share Mobs")
        this.description = literal("Sends the coordinates of rare mobs to your party or public chat. (King, Manti, Sphinx, Inq)")
    }

    var shareRareMobInPublicChat by boolean(false) {
        this.name = literal("Public Chat")
        depends(::shareRareMob)
        this.description = literal("Send rare mob coordinates to public chat instead of party chat.")
    }

    var ShareMobs by options(RareMob.INQ, RareMob.MANTICORE, RareMob.KING, RareMob.SPHINX) {
        this.name = literal("Mobs")
        depends(::shareRareMob)
        this.description = literal("Select which mobs to share.")
    }

    var receiveRareMob by boolean(true) {
        this.name = literal("Receive Mobs")
        this.description = literal("Create a waypoint when someone in your party shares a rare mob. (King, Manti, Sphinx, Inq)")
    }

    var ReceiveMobs by options(RareMob.INQ, RareMob.MANTICORE, RareMob.KING, RareMob.SPHINX) {
        this.name = literal("Mobs")
        depends(::receiveRareMob)
        this.description = literal("Select which mobs to receive.")
    }

    var scanWorldForRareMob by boolean(true) {
        this.name = literal("Scan for Mobs")
        this.description = literal("Create a waypoint when finding a rare mob entity in a loaded chunk automatically. (King, Manti, Sphinx, Inq)")
    }

    init {
        sub {
            this.title = "Waypoints"
        }
    }

    var RareMobColor by color(
        Color(1.0f, 0.84f, 0.0f).rgb) {
        this.name = literal("Waypoint Color")
        this.description = literal("Pick a color for rare mob waypoints.")
        this.allowAlpha = false
    }

    var hideOwnWaypoints by options<OwnWaypoint> {
        this.name = literal("Hide Own Waypoints")
        this.description = literal("Hides waypoints of your own: the ones from coordinates you sent in chat, and the ones of rare mobs you spawned.")
    }

    /** Whether Hide Own Waypoints hides the waypoint of a [mob] you spawned. */
    fun hidesOwn(mob: RareMob) = hideOwnWaypoints.any { it.mob == mob }

    /**
     * What Hide Own Waypoints can hide. The rare mobs keep the ids of [RareMob], so older settings still read.
     * Coordinates was Hide Own Coordinate Waypoints until settings version 4.
     */
    enum class OwnWaypoint(override val label: String, val mob: RareMob?) : Option {
        COORDINATES("Coordinates", null),
        INQ(RareMob.INQ.label, RareMob.INQ),
        MANTICORE(RareMob.MANTICORE.label, RareMob.MANTICORE),
        KING(RareMob.KING.label, RareMob.KING),
        SPHINX(RareMob.SPHINX.label, RareMob.SPHINX),
    }

    init {
        sub {
            this.title = "Highlight"
        }
    }

    var HighlightRareMobs by boolean(true) {
        this.name = literal("Highlight Rare Mobs")
        this.preview = { RareMobGlowPreview() }
        this.description = literal("Highlights rare mobs (King, Manti, Sphinx, Inq) with a glowing effect.")
    }

    var filterDianaGhosts by boolean(false) {
        this.name = literal("Filter Glitched Diana Mobs")
        this.since = "0.9.0"
        this.description = literal("Skip highlights and Lootshare labels on suspected leftover player models. Uses matched Diana nametags. Turn off to restore normal matching.")
    }

    var hideDianaGhosts by boolean(false) {
        this.name = literal("Hide Glitched Diana Mobs")
        this.since = "0.9.0"
        this.description = literal("Hide stationary Diana player models missing their nametag for 5 seconds, lingering Harpy corpses and orphaned Bleeds counters. May hide real mobs. Turn off to show them immediately.")
    }

    var hideRareMobDamage by boolean(false) {
        this.name = literal("Hide Damage Near Rare Mobs")
        this.since = "0.9.1-beta.1"
        this.description = literal("Hides damage numbers within 5 blocks of a rare mob. (King Minos, Manticore, Sphinx, Inquisitor)")
    }

    var simpleMobHighlight by boolean(false) {
        this.name = literal("Simple Highlight")
        this.preview = { RareMobGlowPreview() }
        this.since = "0.9.0"
        this.description = literal("Draw a box around highlighted rare mobs and the hittable Siamese Lynx instead of using vanilla glow.")
        dependsAny(::HighlightRareMobs, ::highlightLynx)
    }

    var MinosInquisitorGlowColor by color(
        Color(1.0f, 0.35f, 0.75f).rgb
    ) {
        this.name = literal("Inquisitor")
        depends(::HighlightRareMobs)
        this.description = literal("Glow color for Minos Inquisitor.")
        this.allowAlpha = true
    }

    var ManticoreGlowColor by color(
        Color(0.0f, 0.45f, 0.0f).rgb
    ) {
        this.name = literal("Manticore")
        depends(::HighlightRareMobs)
        this.description = literal("Glow color for Manticore.")
        this.allowAlpha = true
    }

    var KingMinosGlowColor by color(
        Color(1.0f, 0.55f, 0.0f).rgb
    ) {
        this.name = literal("King Minos")
        depends(::HighlightRareMobs)
        this.description = literal("Glow color for King Minos.")
        this.allowAlpha = true
    }

    var SphinxGlowColor by color(
        Color(0.35f, 0.8f, 1.0f).rgb
    ) {
        this.name = literal("Sphinx")
        depends(::HighlightRareMobs)
        this.description = literal("Glow color for Sphinx.")
        this.allowAlpha = true
    }

    var highlightLynx by boolean(true) {
        this.name = literal("Highlight Siamese Lynx")
        this.preview = { LynxGlowPreview() }
        this.since = "0.8.1"
        this.description = literal("Highlights the Siamese Lynx you can hit right now with a glowing effect. It is the cat with the angry particles, and it changes after every hit.")
    }

    var lynxGlowColor by color(
        Color(1.0f, 0.9f, 0.2f).rgb
    ) {
        this.name = literal("Siamese Lynx")
        this.since = "0.8.1"
        depends(::highlightLynx)
        this.description = literal("Glow color for the Siamese Lynx you can hit.")
        this.allowAlpha = false
    }

    var hideLynxParticles by boolean(false) {
        this.name = literal("Hide Siamese Lynx Particles")
        this.since = "0.9.1-beta.1"
        depends(::highlightLynx)
        this.description = literal("Hides the angry particles on the Siamese Lynx. The glow still shows which cat you can hit.")
    }

    var extraHighlight by boolean(false) {
        this.name = literal("Extra Highlight")
        this.since = "0.8.1"
        this.description = literal("Draws a box around Diana mobs that you can't miss, also through other players but not through blocks.")
        this.preview = { ExtraHighlightPreview() }
    }

    var extraHighlightMobs by options(ExtraHighlightMob.entries.filter { it != ExtraHighlightMob.OTHER }) {
        this.name = literal("Mobs")
        this.since = "0.8.1"
        depends(::extraHighlight)
        this.description = literal("Which mobs get a box. Of the common mobs only the ones you dug out.")
    }

    var ExtraHighlightColor by color(
        Color(0.0f, 1.0f, 0.25f).rgb
    ) {
        this.name = literal("Color")
        this.since = "0.8.1"
        depends(::extraHighlight)
        this.description = literal("Color of the box and the tracers.")
        this.allowAlpha = false
    }

    var extraHighlightStyle by option(ExtraHighlightStyle.FILLED_OUTLINE) {
        this.name = literal("Box")
        this.since = "0.8.1"
        depends(::extraHighlight)
        this.description = literal("How the box looks.")
    }

    var extraHighlightFill by int(45) {
        this.name = literal("Fill")
        this.since = "0.8.1"
        this.range = 5..100
        this.slider = true
        depends(on(::extraHighlight), state(::extraHighlightStyle, "filled") { it.filled })
        this.description = literal("How solid the inside of the box is, in percent. At 100 you no longer see the mob in it.")
    }

    var extraHighlightLineWidth by int(5) {
        this.name = literal("Line Width")
        this.since = "0.8.1"
        this.range = 1..12
        this.slider = true
        depends(on(::extraHighlight), state(::extraHighlightStyle, "with lines") { it.outlined })
        this.description = literal("How thick the edges of the box are.")
    }

    var extraHighlightTracers by option(ExtraHighlightTracers.NEAREST) {
        this.name = literal("Tracers")
        this.since = "0.8.1"
        depends(::extraHighlight)
        this.description = literal("Lines from your crosshair to the mobs, also when they are above or behind you.")
    }

    var extraHighlightTracerWidth by int(6) {
        this.name = literal("Tracer Width")
        this.since = "0.8.1"
        this.range = 1..12
        this.slider = true
        depends(on(::extraHighlight), notOff(::extraHighlightTracers))
        this.description = literal("How thick the tracers are.")
    }

    init {
        sub {
            this.title = "Player Opacity"
        }
    }

    var fadePlayersNearRareMobs by boolean(false) {
        this.name = literal("Fade Players Near Rare Mobs")
        this.preview = { FadePlayersPreview() }
        this.since = "0.8.1"
        this.description = literal("Makes other players see-through while they stand close to a rare mob. (King, Manti, Sphinx, Inq)")
    }

    var fadedPlayerOpacity by int(30) {
        this.name = literal("Opacity")
        this.since = "0.8.1"
        depends(::fadePlayersNearRareMobs)
        this.description = literal("Opacity (%) of players close to a rare mob. 0 hides them completely, including their name tag.")
        this.range = 0..100
        this.slider = true
    }

    var fadePlayersRange by int(5) {
        this.name = literal("Range")
        this.since = "0.8.1"
        depends(::fadePlayersNearRareMobs)
        this.description = literal("How close (blocks) a player has to be to a rare mob to be faded.")
        this.range = 1..30
        this.slider = true
    }

    init {
        sub {
            this.title = "Lootshare"
        }
    }

    var lootshareDisplay by boolean(true) {
        this.name = literal("Lootshare Display")
        this.description = literal("In a party, shows Lootshared above rare mobs you did not spawn: grey until you hit 1% of their HP, then aqua.")
    }

    var lootshareMessage by boolean(true) {
        this.name = literal("Lootshare Message")
        this.preview = { MessagePreview(MessageProps(MessageKind.LOOTSHARE, ::lootshareText)) }
        this.description = literal("Sends a party chat message once you dealt enough damage to lootshare a rare mob.")
    }

    var lootshareDamageMessage by boolean(false) {
        this.name = literal("Lootshare Damage Message")
        this.description = literal("Sends your damage in party chat when a rare mob you shared with your current party dies.")
        this.since = "0.8.1-beta.5"
    }

    var lootshareText: Array<String> by strings(LootshareDisplay.DEFAULT_TEXT) {
        this.name = literal("Text")
        this.preview = { MessagePreview(MessageProps(MessageKind.LOOTSHARE, ::lootshareText)) }
        this.since = "0.7.2-beta.2"
        this.description = literal("The lootshare party message, \"${LootshareDisplay.DEFAULT_TEXT}\" when empty. Use {mob} for the mob's name. Colors can be used with & and a color code (stripped when sending to party). ${LootshareDisplay.MARKER} is added at the end, so SBO users in your party see you lootshared.")
        depends(::lootshareMessage)
    }

    var lootsharePartyOverlay by boolean(false) {
        this.name = literal("Lootshare Party Overlay")
        this.description = literal("While a rare mob is around, lists your party in red until they sent the SBO lootshare message, then aqua. /sboguis to move it.")
        depends(::lootshareDisplay, ::lootshareMessage)
    }

    var everyoneLootsharedNotification by boolean(false) {
        this.name = literal("Everyone Lootshared Notification")
        this.since = "0.9.0"
        this.description = literal("Plays a level-up sound and shows a green title when everyone except the spawner has a checkmark on the lootshare overlay.")
        depends(::lootsharePartyOverlay)
    }

    init {
        sub {
            this.title = "Alerts"
        }
    }

    var lowHpAlert by boolean(false) {
        this.name = literal("Low HP Alert")
        this.description = literal("Warns you when a rare mob drops below an HP value: with a title, a sound or both. Set the values below.")
    }

    var hpAlert by double(0.0) {
        this.name = literal("Title Below HP")
        depends(::lowHpAlert)
        this.description = literal("Shows a title when a rare mob is below this HP in million. 0 for no title.")
    }

    var soundHpAlert by double(0.0) {
        this.name = literal("Sound Below HP")
        depends(::lowHpAlert)
        this.description = literal("Plays the low HP sound when a rare mob is below this HP in million. 0 for no sound.")
    }

    var fireFreezeTimer by boolean(false) {
        this.name = literal("Fire Freeze Timer")
        this.description = literal("When you use your Fire Freeze Staff in the Hub, counts down above every Inquisitor, King Minos and Sphinx in its circle: 5s until they freeze, then the 10s they stay frozen. They do not have to be your own mobs. Nothing shows when no rare mob is in the circle, and normal Diana mobs get no timer. Manticore can not be frozen. Fire Freezes of other players do not count.")
        this.since = "0.8.1-beta.5"
        this.wip = true
    }

    var fireFreezeAlert by boolean(true) {
        this.name = literal("Freeze Again Alert")
        depends(::fireFreezeTimer)
        this.description = literal("Title and sound when a frozen rare mob has 5s left. A Fire Freeze used then freezes it right when the old one ends.")
        this.since = "0.8.1-beta.5"
        this.wip = true
    }

    var noShurikenOverlay by boolean(false) {
        this.name = literal("Shuriken Overlay")
        this.description = literal("Shows an overlay when the RareMob has no shuriken applied, /sboguis to move it.")
    }

    var NoShurikenMobs by options(RareMob.INQ, RareMob.MANTICORE, RareMob.KING, RareMob.SPHINX) {
        this.name = literal("Mobs")
        depends(::noShurikenOverlay)
        this.description = literal("Select which mobs to check for shuriken.")
    }

    var mythosMobHp by boolean(true) {
        this.name = literal("Mob Info")
        this.description = literal("Displays HP and your lootshare status of mythological mobs near you, /sboguis to move it.")
    }

    init {
        sub {
            this.title = "Spawn Title"
        }
    }

    var rareMobSpawnTitle by boolean(true) {
        this.name = literal("Spawn Title")
        this.preview = { SpawnTitlePreview() }
        this.description = literal("Shows a title when a rare mob spawns: yours, or a shared one picked in Receive Rare Mobs. The spawn sound plays either way.")
    }

    var rareMobTitleFadeInTime by int(0) {
        this.name = literal("Fade In")
        depends(::rareMobSpawnTitle)
        this.description = literal("Fade-in (ticks) for rare mob titles.")
        this.range = 0..100
        this.slider = true
    }

    var rareMobTitleStayTime by int(60) {
        this.name = literal("Stay")
        depends(::rareMobSpawnTitle)
        this.description = literal("Display time (ticks) for rare mob titles.")
        this.range = 0..100
        this.slider = true
    }

    var rareMobTitleFadeOutTime by int(0) {
        this.name = literal("Fade Out")
        depends(::rareMobSpawnTitle)
        this.description = literal("Fade-out (ticks) for rare mob titles.")
        this.range = 0..100
        this.slider = true
    }

    init {
        sub {
            this.title = "Spawn Messages"
        }
    }

    var announceInqText: Array<String> by strings("") {
        this.name = literal("Inquisitor")
        this.preview = { MessagePreview(MessageProps(MessageKind.SPAWN, ::announceInqText)) }
        this.description = literal("Sends a party message when you spawn an Inquisitor, even if coordinate sharing is off or this mob is deselected.")
    }

    var announceMantiText: Array<String> by strings("") {
        this.name = literal("Manticore")
        this.preview = { MessagePreview(MessageProps(MessageKind.SPAWN, ::announceMantiText)) }
        this.description = literal("Sends a party message when you spawn a Manticore, even if coordinate sharing is off or this mob is deselected.")
    }

    var announceKingText: Array<String> by strings("") {
        this.name = literal("King Minos")
        this.preview = { MessagePreview(MessageProps(MessageKind.SPAWN, ::announceKingText)) }
        this.description = literal("Sends a party message when you spawn King Minos, even if coordinate sharing is off or this mob is deselected.")
    }

    var announceSphinxText: Array<String> by strings("") {
        this.name = literal("Sphinx")
        this.preview = { MessagePreview(MessageProps(MessageKind.SPAWN, ::announceSphinxText)) }
        this.description = literal("Sends a party message when you spawn a Sphinx, even if coordinate sharing is off or this mob is deselected.")
    }

    init {
        button {
            title = "Send All Test Messages"
            text = "Send Test"
            description = "Sends all test messages for the Rare Mob spawn message."
            onClick {
                Chat.chat("Inq Message: " + DropMessages.getSpawnMessage(announceInqText[0], RareMob.INQ))
                Chat.chat("Sphinx Message: " + DropMessages.getSpawnMessage(announceSphinxText[0], RareMob.SPHINX))
                Chat.chat("Manti Message: " + DropMessages.getSpawnMessage(announceMantiText[0], RareMob.MANTICORE))
                Chat.chat("King Message: " + DropMessages.getSpawnMessage(announceKingText[0], RareMob.KING))
            }
        }
    }

    var showKillTimeMessage by boolean(true) {
        this.name = literal("Kill Time Message")
        this.description = literal("Tells you in chat how long it took to kill a rare mob you spawned, with your personal best.")
        this.since = "0.8.1-beta.5"
    }

    var showKillTimeHundredths by boolean(false) {
        this.name = literal("Show Kill Time Hundredths")
        this.description = literal("Show two decimal places for kill times and !pb results under 10 seconds.")
        this.since = "0.9.1-beta.1"
    }

    var sendKillTimeMessage by boolean(true) {
        this.name = literal("Kill Time Party Message")
        this.description = literal("Sends the kill time of a rare mob you spawned to your party, for the mobs picked in Share Mobs. When off, SBO sends a short message instead that SBO users do not see. Their waypoint of the mob goes away either way.")
    }

    var killTimerOverlay by boolean(false) {
        this.name = literal("Kill Timer Overlay")
        this.description = literal("Shows a timer from the spawn of a rare mob you spawned until it dies. The kill time stays for a few seconds after. /sboguis to move it.")
        this.since = "0.8.1-beta.5"
    }

    var cocoonAlert by boolean(true) {
        this.name = literal("Cocoon Alert")
        this.description = literal("Tells you and your party when you cocoon a rare mob: a party message, a title or both. Pick below.")
    }

    var announceCocoon by boolean(true) {
        this.name = literal("Party Message")
        depends(::cocoonAlert)
        this.description = literal("Sends a party message when you cocoon a mob whose coordinates SBO already sent to your party or to public chat.")
    }

    var cocoonTitle by boolean(true) {
        this.name = literal("Title")
        depends(::cocoonAlert)
        this.description = literal("Shows a title on cocoon.")
    }

    init {
        sub {
            this.title = "Sphinx"
        }
    }

    var sphinxSolver by boolean(true) {
        this.name = literal("Sphinx Solver")
        this.description = literal(
            "Helps you solve the sphinx riddle by showing you the answer choices in chat and it automatically clicks the correct one for you when you click anywhere while the chat is open.\n" +
                "Theres also the option to use a key in the Keybinds category but §c⚠ USE AT YOUR OWN RISK ⚠"
        )
    }
}
