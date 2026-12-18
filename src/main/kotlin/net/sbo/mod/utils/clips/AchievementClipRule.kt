package net.sbo.mod.utils.clips

import net.sbo.mod.diana.achievements.Achievement
import net.sbo.mod.settings.categories.Drops
import net.sbo.mod.utils.data.DataManager

/** Which achievements Medal and OBS clip: the kinds of Achievement Clips, unless picked by hand. */
object AchievementClipRule {
    /** By the settings alone, without the ones picked by hand. */
    fun byRule(achievement: Achievement): Boolean = kind(achievement) in Drops.achievementClipKinds

    fun kind(achievement: Achievement): Drops.AchievementKind = Drops.AchievementKind.of(achievement.id)

    fun clips(achievement: Achievement): Boolean = decide(
        achievement.id, byRule(achievement), DataManager.sboData.clipAchievements, DataManager.sboData.skipAchievementClips,
    )

    /** Whether it is picked by hand rather than by the settings. */
    fun picked(achievement: Achievement): Boolean =
        achievement.id in DataManager.sboData.clipAchievements || achievement.id in DataManager.sboData.skipAchievementClips

    /**
     * Flips whether [achievement] is clipped. Only a choice the settings wouldn't make is kept as a pick. Swaps in new
     * sets instead of changing them: [clips] reads them on the achievement thread.
     */
    fun toggle(achievement: Achievement) {
        val data = DataManager.sboData
        val id = achievement.id
        val clip = !clips(achievement)
        val pick = clip != byRule(achievement)
        data.clipAchievements = (data.clipAchievements - id).toMutableSet().apply { if (pick && clip) add(id) }
        data.skipAchievementClips = (data.skipAchievementClips - id).toMutableSet().apply { if (pick && !clip) add(id) }
        DataManager.save(DataManager::sboData)
    }

    fun decide(id: Int, byRule: Boolean, clip: Set<Int>, skip: Set<Int>): Boolean = when (id) {
        in clip -> true
        in skip -> false
        else -> byRule
    }
}
