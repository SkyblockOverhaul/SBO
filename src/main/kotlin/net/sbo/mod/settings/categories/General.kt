package net.sbo.mod.settings.categories

import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.config.Category
import net.sbo.mod.config.Option
import net.sbo.mod.guis.ResetDataGui
import net.sbo.mod.guis.SoundsGui

object General : Category("General") {

    override val description = "SBO itself: Toggle Everything Off, new settings, achievements, sounds and your data."

    override val section = "SBO"
    override val sharedByDefault = false

    /** A choice without an off option, so Toggle Everything Off and Disable All New Settings leave it alone. */
    enum class BphSharing(override val label: String, override val description: String) : Option {
        SHARE("Share", "Your Diana burrows and playtime go to the SBO API, the party finder shows your burrows per hour."),
        KEEP("Don't share", "Nothing goes to the SBO API and the party finder shows no burrows per hour for you. Your trackers keep counting."),
    }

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

    var bphSharing by option(BphSharing.SHARE) {
        this.name = literal("Burrows per Hour")
        this.since = "0.8.1-beta.4"
        this.description = literal("Sends your Diana burrows and playtime to the SBO API so the party finder can show your burrows per hour.")
    }
}
