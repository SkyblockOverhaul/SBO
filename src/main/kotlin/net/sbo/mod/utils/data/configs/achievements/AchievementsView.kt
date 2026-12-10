@file:CommonCode

package net.sbo.mod.utils.data.configs.achievements

import net.sbo.mod.utils.events.annotations.CommonCode
data class AchievementsView(
    var status: String = "all",
    var sort: String = "id",
    var type: String = "all",
    /** Order of the global sort: "least" or "most" players first. */
    var globalOrder: String = "least",
    var hiddenRarities: MutableList<String> = mutableListOf(),
    var uiScale: Float? = null
) {
    companion object {
        /** The old single filter (Default, Rarity, Locked or Unlocked) as the separate status and sort. */
        fun fromLegacyFilter(filter: String): AchievementsView = when (filter.uppercase()) {
            "LOCKED" -> AchievementsView(status = "locked")
            "UNLOCKED" -> AchievementsView(status = "unlocked")
            "RARITY" -> AchievementsView(sort = "rarity")
            else -> AchievementsView()
        }
    }
}
