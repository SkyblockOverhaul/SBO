package net.sbo.mod.settings.categories

import java.awt.Color
import net.sbo.mod.utils.waypoint.WaypointManager
import net.sbo.mod.config.Category
import net.sbo.mod.settings.previews.WaypointPreview
import net.sbo.mod.settings.previews.WaypointScene

object Burrows : Category("Burrows") {
    override val description = "Finding burrows: arrow and spade guesses, burrow detection, chains, your spade and how the waypoints look."
    override val section = "Diana"

    init {
        sub {
            this.title = "Guesses"
        }
    }

    var arrowGuess by observable(boolean(true) {
        this.name = literal("Arrow Guess")
        this.preview = { WaypointPreview(WaypointScene.GUESSES) }
        this.description = literal("Guesses the burrow location from the arrow direction after digging a burrow. " +
            "Guess 62% is how likely the guess is when the arrow can point at more than one block.\n" +
            "§cHave Dust and Smoke Particles enabled and /particlequality extreme!\n" +
            "§aDo every burrow you see and Use Spade when the mod tells you to for doing Diana the fastest way!"
        )
    }) { _, _ -> WaypointManager.markWaypointsChanged() }

    var ClosestGuessColor by color(
        Color(0.6f, 0.2f, 0.8f).rgb) {
        this.name = literal("Closest Color")
        dependsAny(::arrowGuess, ::spadeGuess)
        this.description = literal("Pick a color for closest guess.")
        this.allowAlpha = false
    }

    var OtherGuessColor by color(
        Color(0.0f, 0.964f, 1.0f).rgb) {
        this.name = literal("Color")
        dependsAny(::arrowGuess, ::spadeGuess)
        this.description = literal("Pick a color for other guesses.")
        this.allowAlpha = false
    }

    var showArrowSubGuesses by boolean(false) {
        this.name = literal("Arrow Sub Guesses")
        this.recommended = true
        depends(::arrowGuess)
        this.description = literal("Shows the other blocks the arrow guess could point at as grey waypoints, until the guess moves on. Off by default, it can be confusing for new players.")
    }

    var SubGuessColor by color(
        Color(0.55f, 0.55f, 0.55f).rgb
    ) {
        this.name = literal("Color")
        depends(::showArrowSubGuesses)
        this.description = literal("Color of inactive arrow guess locations.")
        this.allowAlpha = false
    }

    var showTextOnSubGuess by boolean(false) {
        this.name = literal("Text")
        this.recommended = true
        depends(::showArrowSubGuesses)
        this.description = literal("Writes Possible on sub guesses too, not only the block highlight. Easier to see, but more clutter.")
    }

    var spadeGuess by observable(boolean(true) {
        this.name = literal("Spade Guess")
        this.preview = { WaypointPreview(WaypointScene.GUESSES) }
        this.description = literal("Guesses the burrow from the trail your spade ability leaves. Needs Dripping Lava particles and /particlequality extreme.")
    }) { _, _ -> WaypointManager.markWaypointsChanged() }

    var lookForMaxChains by boolean(false) {
        this.name = literal("Find Max Chains")
        this.recommended = true
        depends(::spadeGuess)
        this.since = "0.8.0"
        this.description = literal("Shows where to use your spade until you have 7 chains. Starts on launch, after resetting burrows at Diana, after /sboclearburrows, or when no burrow, arrow or guess waypoints remain. The first spade use is right where you are, then at the Wizard and Castle warps if you allow them in Warps. The guess line and warp key go there. It stops after 4 spade uses in a row find no new chain.")
    }

    var LookForMaxChainsColor by color(
        Color(1.0f, 0.65f, 0.0f).rgb
    ) {
        this.name = literal("Color")
        this.since = "0.8.0"
        depends(::lookForMaxChains)
        this.description = literal("Color of the place to stand and use your spade to find a new chain.")
        this.allowAlpha = false
    }

    var closeBurrowDetection by observable(boolean(true) {
        this.name = literal("Burrow Detection")
        this.preview = { WaypointPreview(WaypointScene.BURROWS) }
        this.recommended = true
        this.description = literal("Finds burrows near you from their particles while you hold a shovel and marks them as Start, Mob or Treasure. Needs Critical Hit and Enchant particles and /particlequality extreme. /sboclearburrows resets the waypoints.")
    }) { _, _ -> WaypointManager.markWaypointsChanged() }

    var StartColor by color(
        Color(0.333f, 1.0f, 0.333f).rgb) {
        this.name = literal("Start Color")
        depends(::closeBurrowDetection)
        this.description = literal("Pick a color for start burrows.")
        this.allowAlpha = false
    }

    var MobColor by color(
        Color(1.0f, 0.333f, 0.333f).rgb) {
        this.name = literal("Mob Color")
        depends(::closeBurrowDetection)
        this.description = literal("Pick a color for mob burrows.")
        this.allowAlpha = false
    }

    var TreasureColor by color(
        Color(1f, 0.666f, 0.0f).rgb) {
        this.name = literal("Treasure Color")
        depends(::closeBurrowDetection)
        this.description = literal("Pick a color for treasure burrows.")
        this.allowAlpha = false
    }

    var avoidDeadMobHitbox by boolean(false) {
        this.name = literal("Avoid Dead Mob Hitbox")
        this.recommended = true
        this.since = "0.8.1-beta.2"
        this.description = literal("While a dying mob still takes your clicks, only the parts of the burrow you can hit past it are highlighted, including sides in the ground.")
    }

    init {
        sub {
            this.title = "Chains"
        }
    }

    var highlightChainEnds by boolean(true) {
        this.name = literal("Highlight Chain End")
        this.preview = { WaypointPreview(WaypointScene.GUESSES) }
        this.recommended = true
        this.since = "0.7.2-beta.2"
        this.description = literal("Gives the last burrow of a chain its own color, also while it is a guess. Known once you dig the burrow before it.")
    }

    var ChainEndColor by color(
        Color(1.0f, 0.84f, 0.0f).rgb
    ) {
        this.name = literal("Color")
        this.since = "0.7.2-beta.2"
        depends(::highlightChainEnds)
        this.description = literal("Color of the last burrow of a chain, also while it is a guess.")
        this.allowAlpha = false
    }

    var showChainStep by boolean(false) {
        this.name = literal("Chain number")
        this.recommended = true
        this.preview = { WaypointPreview(WaypointScene.GUESSES) }
        this.since = "0.7.2-beta.2"
        this.description = literal("Shows which burrow of the chain a spade or arrow guess is, like 3/10. Known once you dig the burrow before it.")
    }

    var ongoingChainsDisplay by boolean(false) {
        this.name = literal("Chain Overlay")
        this.description = literal("Shows a display on screen with active chains amount. You can get up to 7 chains running at the same time.")
    }

    var simpleChainsOverlayMode by boolean(true) {
        this.name = literal("Simple Mode")
        depends(::ongoingChainsDisplay)
        this.description = literal("Only shows the Pending Start and Active counts, without the details for finding mod issues.")
    }

    init {
        sub {
            this.title = "Spade"
        }
    }

    var muteBuggedSpadeSounds by boolean(true) {
        this.name = literal("Mute Bugged Sounds")
        this.description = literal("Stops the music that sometimes plays without end when you use the Ancestral, Archaic or Deific spade. A Hypixel bug, SkyHanni has the same fix.")
    }

    var spadeTitles by boolean(true) {
        this.name = literal("Spade Titles")
        this.description = literal("Titles that tell you to use your spade: when a chain ends, and when the arrow guess fails. Pick which below.")
    }

    var showTitleWhenChainEnds by boolean(true) {
        this.name = literal("Chain End Title")
        depends(::spadeTitles)
        this.description = literal("Tells you to use your spade when a chain is done and no guess or burrow is within Distance below. That usually finds a new start burrow.")
    }

    var chainEndTitleDistance by int(90) {
        this.range = 0..150
        this.slider = true
        this.name = literal("Distance")
        this.since = "0.8.0"
        depends(::showTitleWhenChainEnds)
        this.description = literal("The Title on Chain End only shows with no guess or burrow this close to you. 0 always shows it.")
    }

    var showTitleWhenFailure by boolean(true) {
        this.name = literal("Arrow Fail Title")
        this.recommended = true
        depends(::spadeTitles)
        this.description = literal("Tells you to use your spade when the arrow guess can not find the next burrow. Useful if the arrow guess ever fails.")
    }

    init {
        sub {
            this.title = "Waypoints"
            this.description = "§bDisable View Bobbing in controls if lines are buggy."
        }
    }

    var waypointLines by boolean(true) {
        this.name = literal("Lines")
        this.preview = { WaypointPreview(WaypointScene.LOOK) }
        this.description = literal("Lines from you to the closest guess or burrow and to rare mobs. Pick which below.")
    }

    var dianaLineWidth by int(5) {
        this.range = 1..20
        this.slider = true
        this.name = literal("Width")
        depends(::waypointLines)
        dependsAny(::guessAndBurrowLine, ::inqLine)
        this.description = literal("The width of the lines drawn for Diana waypoints.")
    }

    var guessAndBurrowLine by boolean(true) {
        this.name = literal("Guess & Burrow")
        depends(::waypointLines)
        this.description = literal("Draws line to the closest guess and/or burrow, Disable View Bobbing in controls if its buggy.")
    }

    var inqLine by boolean(true) {
        this.name = literal("Rare Mob")
        depends(::waypointLines)
        this.description = literal("Draws line to rare mob waypoints, Disable View Bobbing in controls if its buggy.")
    }

    var drawOptimalOrderLines by boolean(true) {
        this.name = literal("Optimal Order")
        this.preview = { WaypointPreview(WaypointScene.LOOK) }
        this.recommended = true
        this.description = literal("Draws lines between your burrows in the best order to dig them, from the closest to the farthest.")
    }

    var OptimalOrderLineColor by color(
        Color(1.0f, 1.0f, 1.0f).rgb) {
        this.name = literal("Color")
        depends(::drawOptimalOrderLines)
        this.description = literal("Color of the line drawn between guesses in the optimal order to them.")
        this.allowAlpha = false
    }

    var showBeaconBeam by boolean(true) {
        this.name = literal("Beacon Beam")
        this.preview = { WaypointPreview(WaypointScene.LOOK) }
        this.description = literal("Shows a beacon beam for waypoints going to the sky if enabled.")
    }

    var beamDistance by int(8) {
        this.name = literal("Hide Distance")
        depends(::showBeaconBeam)
        this.description = literal("Hide the beam when this many blocks or more close to it.")
    }

    init {
        sub {
            this.title = "Waypoint Look"
        }
    }

    var lookAlike by boolean(true) {
        this.name = literal("SkyHanni Look")
        this.preview = { WaypointPreview(WaypointScene.LOOK) }
        this.description = literal("Makes the block outlines and the guess and distance text look like SkyHanni, if you are used to its look.")
    }

    var dynamicWaypointOpacity by boolean(true) {
        this.name = literal("Dynamic Opacity")
        this.preview = { WaypointPreview(WaypointScene.LOOK) }
        this.description = literal("Waypoints get more see-through the closer you are. Opacity below does nothing while this is on.")
    }

    var waypointOpacity by int(50) {
        this.range = 0..100
        this.name = literal("Opacity")
        dependsOff(::dynamicWaypointOpacity)
        this.description = literal("Sets waypoint opacity. Values below 20% still render at 20% opacity. 100% is fully opaque. Default is 50%.")
    }

    var waypointText by boolean(true) {
        this.name = literal("Waypoint Text")
        this.preview = { WaypointPreview(WaypointScene.LOOK) }
        this.description = literal("Shows the name and distance above waypoints. Turn it off to see only the block highlight, the line and the beam.")
    }

    var waypointTextOpacity by int(100) {
        this.range = 0..100
        this.name = literal("Opacity")
        depends(::waypointText)
        this.description = literal("How see-through the text above waypoints is: 100 is solid, 0 is invisible.")
    }

    var waypointTextShadow by boolean(true) {
        this.name = literal("Shadow")
        depends(::waypointText)
        this.description = literal("Enables shadow for waypoint text.")
    }

    var waypointTextScale by float(0.7f) {
        this.name = literal("Size")
        depends(::waypointText)
        this.description = literal("Scale of the waypoint text.")
        this.range = 0.3f..2.0f
        this.slider = true
    }

    var showTimesDug by boolean(true) {
        this.name = literal("Times Dug")
        depends(::waypointText)
        this.description = literal("Shows times dug on the waypoint text for known burrows.")
    }

    var showDistanceCutoff by int(50) {
        this.range = 0..150
        this.name = literal("Distance")
        depends(::showTimesDug)
        this.description = literal("Closer than this many blocks, the text shows times dug instead of the distance. 0 always shows both.")
    }
}
