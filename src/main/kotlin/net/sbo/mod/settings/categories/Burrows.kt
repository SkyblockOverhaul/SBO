package net.sbo.mod.settings.categories

import net.sbo.mod.config.Category
import java.awt.Color

object Burrows : Category("Burrows") {
    override val description = "Finding burrows: the guesses, burrow detection and chains."

    init {
        sub {
            this.title = "Burrow Detection"
            this.description = "You should keep all of these On for the optimal experience. Without the Arrow Guess, your rates will be much worse, and without the Close Burrow Detection your burrows will not turn into Mob/Treasure/Start burrows when getting close and holding a spade, and it will also make your experience and rates worse."
        }
    }

    var arrowGuess by boolean(true) {
        this.name = literal("Arrow Guess")
        this.description = literal("Guesses the burrow location from the arrow direction after digging a burrow. \n" +
            "§cHave Dust and Smoke Particles enabled and /particlequality extreme!\n" +
            "§aDo every burrow you see and Use Spade when the mod tells you to for doing Diana the fastest way!"
        )
    }

    var ClosestGuessColor by color(
        Color(0.6f, 0.2f, 0.8f).rgb) {
        this.name = literal("Closest Guess Color")
        this.subsetting = true
        this.description = literal("Pick a color for closest guess.")
        this.allowAlpha = false
    }

    var OtherGuessColor by color(
        Color(0.0f, 0.964f, 1.0f).rgb) {
        this.name = literal("Other Guess Color")
        this.subsetting = true
        this.description = literal("Pick a color for other guesses.")
        this.allowAlpha = false
    }

    var closeBurrowDetection by boolean(true) {
        this.name = literal("Close Burrow Detection")
        this.recommended = true
        this.description = literal("Detects burrow locations when being close to them from the particles when holding shovel to register/update it as a Treasure, Mob or Start burrow. Needs Critical Hit and Enchant particles, and set /particlequality extreme. To reset waypoints type /sboclearburrows.")
    }

    var StartColor by color(
        Color(0.333f, 1.0f, 0.333f).rgb) {
        this.name = literal("Start Burrow Color")
        this.subsetting = true
        this.description = literal("Pick a color for start burrows.")
        this.allowAlpha = false
    }

    var MobColor by color(
        Color(1.0f, 0.333f, 0.333f).rgb) {
        this.name = literal("Mob Burrow Color")
        this.subsetting = true
        this.description = literal("Pick a color for mob burrows.")
        this.allowAlpha = false
    }

    var TreasureColor by color(
        Color(1f, 0.666f, 0.0f).rgb) {
        this.name = literal("Treasure Burrow Color")
        this.subsetting = true
        this.description = literal("Pick a color for treasure burrows.")
        this.allowAlpha = false
    }

    var avoidDeadMobHitbox by boolean(false) {
        this.name = literal("Avoid Dead Mob Hitbox")
        this.since = "0.8.1-beta.2"
        this.description = literal("While a mob that just died still takes your clicks, only the parts of the burrow you can hit past it are highlighted. This includes sides in the ground, as hits go through dirt and other blocks your spade breaks instantly.")
    }

    init {
        sub {
            this.title = "Spade"
        }
    }

    var spadeGuess by boolean(true) {
        this.name = literal("Spade Guess")
        this.description = literal("Guess the burrow location when using spade ability. Needs Dripping Lava Particles and set /particlequality to Extreme for more accuracy.")
    }

    var curveSpadeGuess by boolean(true) {
        this.name = literal("Curve Spade Guess (WIP)")
        this.recommended = true
        this.since = "0.7.2-beta.2"
        this.description = literal("Guesses the exact block from the spade trail's curve, from the second particle on. Turn off to use the old spade guess if it acts up.")
        depends(::spadeGuess)
    }

    var lookForMaxChains by boolean(false) {
        this.name = literal("Look For Max Chains")
        this.recommended = true
        depends(::spadeGuess)
        this.since = "0.8.0"
        this.description = literal("After starting your game or /sboclearburrows, shows places across the hub to use your spade until you discover 7 chains. The guess line and warp key go to them during the process until 4 spade guesses in a row fail to discover a new chain, which then the feature stops and redirects you to your guess burrows. After /sboclearburrows in the middle of a chain, the places show once that chain is finished or after a lobby swap.")
    }

    var LookForMaxChainsColor by color(
        Color(1.0f, 0.65f, 0.0f).rgb
    ) {
        this.name = literal("Look For Max Chains Color")
        this.subsetting = true
        this.since = "0.8.0"
        depends(::lookForMaxChains)
        this.description = literal("Color of the place to stand and use your spade to find a new chain.")
        this.allowAlpha = false
    }

    var muteBuggedSpadeSounds by boolean(true) {
        this.name = literal("Mute Bugged Spade Sounds")
        this.description = literal("Fixes an Hypixel issue where using the Ancestral, Archaic or the Deific spade sometimes would play a bugged Minecraft music that does not end and could be scary for people. This does the exact same thing SkyHanni option under the same name does, which is to cancel the bugged music from playing, until Hypixel fixes the issue server-side.")
    }

    init {
        sub {
            this.title = "Burrow Waypoint Customization"
        }
    }

    var showArrowSubGuesses by boolean(false) {
        this.name = literal("Show Arrow Sub Guesses")
        this.description = literal("Displays the other possible arrow guess locations as gray (configurable) waypoints until the active guess advances. This is not recommended for inexperienced users to reduce confusion and is so defaults to being disabled.")
    }

    var SubGuessColor by color(
        Color(0.55f, 0.55f, 0.55f).rgb
    ) {
        this.name = literal("Sub Guess Color")
        this.subsetting = true
        depends(::showArrowSubGuesses)
        this.description = literal("Color of inactive arrow guess locations.")
        this.allowAlpha = false
    }

    var showTextOnSubGuess by boolean(false) {
        this.name = literal("Show Text On Sub Guess")
        depends(::showArrowSubGuesses)
        this.description = literal("Shows \"Possible\" text on sub guesses in addition to the block highlight. Might increase visual clutter in exchange of making sub guesses more visible.")
    }

    var showTitleWhenChainEnds by boolean(true) {
        this.name = literal("Show Title When Chain Ends")
        this.description = literal("Shows a title to use spade when the burrow chain is complete and there's no guess or burrow within Chain End Title Distance, which will usually point to a new Start burrow to hold up your concurrent chains. Recommended to keep it enabled.")
    }

    var chainEndTitleDistance by int(90) {
        this.range = 0..150
        this.slider = true
        this.name = literal("Chain End Title Distance")
        this.since = "0.8.0"
        depends(::showTitleWhenChainEnds)
        this.description = literal("The Use Spade title only shows if no guess or burrow is within this many blocks of you when a chain ends. Lower shows it more often, 0 always shows it.")
    }

    var showTitleWhenFailure by boolean(false) {
        this.name = literal("Show Title When Failure")
        this.description = literal("Shows a title to use spade when the arrow guess fails to solve the next burrow's block from the arrow particles, or when the blocks it can be on are too far apart to find it by its particles (the spade guess then picks the right one). A failure might sometimes show wrongfully even if a later attempt of the solver succeeded and added a waypoint. Recommended to keep it disabled, as the title is useless most of the time, since arrow guess automatically runs again next tick when particles are handled again.")
    }

    init {
        sub {
            this.title = "Chains"
        }
    }

    var highlightChainEnds by boolean(true) {
        this.name = literal("Highlight Chain Ends")
        this.recommended = true
        this.since = "0.7.2-beta.2"
        this.description = literal("Gives the last burrow of a chain its own color, also while it is still a spade or arrow guess. Known once you dig the burrow before it.")
    }

    var ChainEndColor by color(
        Color(1.0f, 0.84f, 0.0f).rgb
    ) {
        this.name = literal("Chain End Color")
        this.subsetting = true
        this.since = "0.7.2-beta.2"
        depends(::highlightChainEnds)
        this.description = literal("Color of the last burrow of a chain, also while it is a guess.")
        this.allowAlpha = false
    }

    var showChainStep by boolean(false) {
        this.name = literal("Show Chain Step")
        this.since = "0.7.2-beta.2"
        this.description = literal("Shows which burrow of the chain a spade or arrow guess is, like 3/10. Known once you dig the burrow before it.")
    }

    var ongoingChainsDisplay by boolean(false) {
        this.name = literal("Ongoing Chains Display")
        this.description = literal("Shows a display on screen with active chains amount. You can get up to 7 chains running at the same time.")
    }

    var simpleChainsOverlayMode by boolean(true) {
        this.name = literal("Simple Chains Overlay Mode")
        depends(::ongoingChainsDisplay)
        this.description = literal("Only shows Pending Start and Active waypoint amount, never showing internal state mismatch issues aimed at users that want to troubleshoot/debug mod issues.")
    }
}
