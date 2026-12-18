package net.sbo.mod.settings.categories

import net.sbo.mod.config.Category
import net.sbo.mod.config.Option

object Privacy : Category("Privacy") {

    override val description = "What SBO sends to the SBO API. Turn something off and it is no longer sent."

    override val section = "SBO"
    override val sharedByDefault = false

    enum class BphSharing(override val label: String, override val description: String) : Option {
        SHARE("Share", "Your Diana burrows and playtime go to the SBO API, the party finder shows your burrows per hour."),
        KEEP("Don't share", "Nothing goes to the SBO API and the party finder shows no burrows per hour for you. Your trackers keep counting."),
    }

    enum class AchievementSharing(override val label: String, override val description: String) : Option {
        SHARE("Share", "The achievements you unlocked go to the SBO API, the achievements window shows how many players have each one."),
        KEEP("Don't share", "Nothing goes to the SBO API and your achievements are taken out of the global numbers."),
    }

    var bphSharing by option(BphSharing.SHARE) {
        this.name = literal("Burrows per Hour")
        this.since = "0.8.1-beta.4"
        this.description = literal("Sends your Diana burrows and playtime to the SBO API so the party finder can show your burrows per hour.")
    }

    var globalAchievements by option(AchievementSharing.SHARE) {
        this.name = literal("Global Achievements")
        this.since = "0.8.1-beta.5"
        this.description = literal("Sends the achievements you unlocked to the SBO API and shows how many players have each one.")
    }
}
