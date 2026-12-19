package net.sbo.mod.settings.categories

import net.sbo.mod.SBO.mc
import net.sbo.mod.config.Category
import net.sbo.mod.guis.ResetDataGui
import net.sbo.mod.guis.SoundsGui
import net.sbo.mod.utils.overlay.TapestryOverlays

object General : Category("General") {

    override val description = "SBO itself: Toggle Everything Off, new settings, achievements, sounds and your data."

    override val section = "SBO"
    override val sharedByDefault = false

    var toggleEverythingOff by boolean(false) {
        this.name = literal("Toggle Everything Off")
        this.since = "0.8.1-beta.2"
        this.description = literal("Temporarily switches off boolean settings and modes with an Off option. Turn it off to resume using your saved settings.")
    }

    var tapestry by observable(boolean(false) {
        this.name = literal("Tapestry")
        this.since = "0.9.0"
        this.wip = true
        this.description = literal("Use a separate HUD layout for this account. Turn off to restore your original SBO positions.")
    }) { _, enabled -> TapestryOverlays.switch(enabled) }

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
