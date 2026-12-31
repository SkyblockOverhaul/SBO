package net.sbo.mod.settings.categories

import net.sbo.mod.SBO.mc
import net.sbo.mod.config.Category
import net.sbo.mod.config.Option
import net.sbo.mod.guis.ResetDataGui
import net.sbo.mod.guis.SoundsGui

object General : Category("General") {

    override val description = "SBO itself: Toggle Everything Off, new settings, achievements, sounds and your data."

    override val section = "SBO"
    override val sharedByDefault = false

    var toggleEverythingOff by boolean(false) {
        this.name = literal("Toggle Everything Off")
        this.since = "0.8.1-beta.2"
        this.description = literal("Temporarily switches off boolean settings and modes with an Off option. Turn it off to resume using your saved settings.")
    }

    init {
        sub {
            this.title = "New Settings"
        }
    }

    var disableNewSettings by boolean(false) {
        this.name = literal("New Settings Start Off")
        this.inverted = true
        this.description = literal("New features start switched off after an update. What's New in the settings lists them, turn on the ones you want.")
    }

    init {
        sub {
            this.title = "Achievements"
        }
    }

    var disableAchievements by boolean(false) {
        this.name = literal("Disable Achievements")
        this.inverted = true
        this.description = literal("No chat message, title or sound when you unlock an achievement. They still count in the background.")
    }

    var achievementsButton by boolean(true) {
        this.name = literal("Pause Menu Button")
        this.description = literal("Shows the SBO Achievements button in the pause menu.")
    }

    init {
        sub {
            this.title = "Sounds"
        }

        button {
            title = "Sound Settings"
            text = "Configure"
            description = "Open the sound GUI: sounds, volumes, master volume and the sound folder."
            onClick {
                SoundsGui.open()
            }
        }
    }

    enum class DoubleSoundOrder(override val label: String, override val description: String) : Option {
        BEFORE("Before", "Play the helmet sound first, then the item's drop sound."),
        REPLACE("Replace", "Play only the helmet sound when one is set."),
        AFTER("After", "Play the item's drop sound first, then the helmet sound."),
    }

    var archfiendDoubleSoundOrder by option(DoubleSoundOrder.BEFORE) {
        this.name = literal("Archfiend Helmet Double Sound")
        this.since = "0.9.1-beta.1"
        this.description = literal("When the helmet doubles a drop, play its sound before, instead of, or after the item's sound. Pick both sounds in /sbosounds.")
    }

    init {
        sub {
            this.title = "Your Data"
        }

        button {
            title = "Reset Data"
            text = "Open"
            description = "Resets settings, trackers or other data on this PC, in the cloud or both. Also /sboresetdata."
            onClick {
                mc.schedule { ResetDataGui.open() }
            }
        }
    }
}
