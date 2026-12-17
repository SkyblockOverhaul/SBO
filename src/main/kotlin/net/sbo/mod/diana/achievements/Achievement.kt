package net.sbo.mod.diana.achievements

import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.sbo.mod.SBO.mc
import net.sbo.mod.settings.categories.General
import net.sbo.mod.settings.categories.Debug
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.chat.Chat.textComponent
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.DataManager.achievementsData
import net.sbo.mod.utils.medal.MedalIntegration

class Achievement(
    val id: Int,
    val name: String,
    var description: String,
    val rarity: String,
    val previousId: Int? = null,
    val hidden: Boolean = false,
    val repeatable: Boolean = false,
    // Only a chat message on unlock, no title and no sound
    private val chatOnly: Boolean = false,
) {
    val color = AchievementManager.rarityColorDict[rarity] ?: "§f"

    private fun checkYearReset() {
        val currentYear = DataManager.dianaTrackerMayorData.year
        if (achievementsData.lastEventYear != currentYear) {
            achievementsData.currentEventAchievements.clear()
            achievementsData.lastEventYear = currentYear
            DataManager.save(DataManager::achievementsData)
        }
    }

    private fun showUnlockEffects(isRepeat: Boolean) {
        val unlockMessage = if (isRepeat) "§aAchievement Unlocked Again" else "§aAchievement Unlocked"
        var hiddenExtra = ""
        if (this.hidden) {
            this.description = this.description.substring(2)
            hiddenExtra = "§7[Secret Achievement] "
        }

        val player = mc.player

        if (this.rarity == "Divine" || this.rarity == "Impossible" || this.rarity == "Celestial") {
            Chat.chat(textComponent("§6[SBO] $unlockMessage §7>> $color§kd§r $color$name §kd§r", "$hiddenExtra§a$description"))
            if (chatOnly) return
            Chat.showTitle("§kd§r $color$name §kd§r", "$unlockMessage!", 0, 50, 20)
            mc.level?.playSound(player, player?.blockPosition()!!, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 1.0f, 1.0f)

        } else {
            Chat.chat(textComponent("§6[SBO] $unlockMessage §7>> $color$name", "$hiddenExtra§a$description"))
            if (chatOnly) return
            Chat.showTitle("$color$name", "$unlockMessage!", 0, 50, 20)
            mc.level?.playSound(player, player?.blockPosition()!!, SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 1.0f, 1.0f)
        }
    }

    fun unlock() {
        checkYearReset()

        val currentTotal = achievementsData.totalAchievements.getOrDefault(id, 0)
        achievementsData.totalAchievements[id] = currentTotal + 1


        if (this.repeatable && Debug.repeatableAchie) {
            achievementsData.currentEventAchievements[id] = true
            AchievementManager.achievementsUnlockedEvent += 1
        }
        AchievementManager.achievementsUnlockedTotal += 1

        DataManager.save(DataManager::achievementsData)

        if (!General.disableAchievements) showUnlockEffects(isRepeat = currentTotal > 0)
        MedalIntegration.saveAchievementClip(this)
    }

    fun loadState() {
        if (isUnlocked(total = true)) {
            AchievementManager.achievementsUnlockedTotal += 1
        } else {
            if (this.hidden) this.description = "§k" + this.description
        }
        if (this.repeatable && Debug.repeatableAchie && isUnlocked()) {
            AchievementManager.achievementsUnlockedEvent += 1
        }
    }

    fun canBeUnlocked(): Boolean {
        checkYearReset()

        if (!(this.repeatable && Debug.repeatableAchie)) {
            return achievementsData.totalAchievements[id] ?: 0 == 0
        }
        return achievementsData.currentEventAchievements[id] != true
    }

    fun isUnlocked(total: Boolean = false): Boolean {
        checkYearReset()

        if (this.repeatable && Debug.repeatableAchie && !total) {
            return achievementsData.currentEventAchievements[id] == true
        }
        return achievementsData.totalAchievements[id] ?: 0 > 0
    }
}
