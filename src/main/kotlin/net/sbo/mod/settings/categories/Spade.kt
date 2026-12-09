package net.sbo.mod.settings.categories

import java.awt.Color
import net.sbo.mod.config.Category

object Spade : Category("Spade") {
    override val description = "Your spade: the spade guess, looking for max chains and the titles that tell you to use it."
    override val section = "Diana"

    init {
        sub {
            this.title = "Spade Guess"
        }
    }

    var spadeGuess by boolean(true) {
        this.name = literal("Spade Guess")
        this.description = literal("Guesses the burrow from the trail your spade ability leaves. Needs Dripping Lava particles and /particlequality extreme.")
    }

    var lookForMaxChains by boolean(false) {
        this.name = literal("Find Max Chains")
        this.recommended = true
        depends(::spadeGuess)
        this.since = "0.8.0"
        this.description = literal("After starting the game or /sboclearburrows, shows places across the hub to use your spade until you have 7 chains. The guess line and warp key go there. It stops after 4 spade uses in a row find no new chain.")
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

    var muteBuggedSpadeSounds by boolean(true) {
        this.name = literal("Mute Bugged Sounds")
        this.description = literal("Stops the music that sometimes plays without end when you use the Ancestral, Archaic or Deific spade. A Hypixel bug, SkyHanni has the same fix.")
    }

    init {
        sub {
            this.title = "Titles"
        }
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

    var showTitleWhenFailure by boolean(false) {
        this.name = literal("Arrow Fail Title")
        depends(::spadeTitles)
        this.description = literal("Tells you to use your spade when the arrow guess can not find the next burrow. Mostly not needed, the arrow guess tries again right after. Off by default.")
    }
}
