package net.sbo.mod.utils.clips

import net.sbo.mod.diana.achievements.Achievement
import net.sbo.mod.settings.categories.Drops.MedalDrop
import net.sbo.mod.utils.data.DataManager.dianaTrackerMayorData
import net.sbo.mod.utils.medal.MedalIntegration
import net.sbo.mod.utils.obs.ObsReplayBuffer

object Clips {
    fun onDrop(drop: MedalDrop) {
        val part = part(drop)
        ObsReplayBuffer.onDrop(drop, part)
        MedalIntegration.onDrop(drop, part)
    }

    fun onAchievement(achievement: Achievement) {
        ObsReplayBuffer.onAchievement(achievement)
        MedalIntegration.onAchievement(achievement)
    }

    // Called before the tracker counts the drop, so its number is the count + 1
    fun part(drop: MedalDrop): ClipPart {
        val items = dianaTrackerMayorData.items
        val (name, count) = when (drop) {
            MedalDrop.CHIMERA -> "Chimera Drop" to items.CHIMERA + items.CHIMERA_LS
            MedalDrop.SHIMMERING_WOOL -> "Shimmering Wool Drop" to items.SHIMMERING_WOOL + items.SHIMMERING_WOOL_LS
            MedalDrop.BRAIN_FOOD -> "Brainfood Drop" to items.BRAIN_FOOD + items.BRAIN_FOOD_LS
            MedalDrop.LOOTING_7 -> "Looting 7 Drop" to items.LOOTING_7 + items.LOOTING_7_LS
            MedalDrop.MINOS_RELIC -> "Minos Relic Drop" to items.MINOS_RELIC
            MedalDrop.MANTI_CORE -> "Manti-core Drop" to items.MANTI_CORE + items.MANTI_CORE_LS
            MedalDrop.FATEFUL_STINGER -> "Fateful Stinger Drop" to items.FATEFUL_STINGER + items.FATEFUL_STINGER_LS
            MedalDrop.DAEDALUS_STICK -> "Daedalus Stick Drop" to items.DAEDALUS_STICK
            MedalDrop.BRAIDED_GRIFFIN_FEATHER -> "Braided Griffin Feather Drop" to items.BRAIDED_GRIFFIN_FEATHER
            MedalDrop.MYTHOLOGICAL_DYE -> "Mythological Dye Drop" to items.MYTHOLOGICAL_DYE
            MedalDrop.MYTH_THE_FISH -> "Myth the Fish Drop" to items.MYTH_THE_FISH
            MedalDrop.CROWN_OF_GREED -> "Crown of Greed Drop" to items.CROWN_OF_GREED
            MedalDrop.HILT_OF_REVELATIONS -> "Hilt of Revelations Drop" to items.HILT_OF_REVELATIONS
            MedalDrop.WASHED_UP_SOUVENIR -> "Washed-up Souvenir Drop" to items.WASHED_UP_SOUVENIR
            MedalDrop.DWARF_TURTLE_SHELMET -> "Dwarf Turtle Shelmet Drop" to items.DWARF_TURTLE_SHELMET
            MedalDrop.CROCHET_TIGER_PLUSHIE -> "Crochet Tiger Plushie Drop" to items.CROCHET_TIGER_PLUSHIE
            MedalDrop.ANTIQUE_REMEDIES -> "Antique Remedies Drop" to items.ANTIQUE_REMEDIES
            MedalDrop.CRETAN_URN -> "Cretan Urn Drop" to items.CRETAN_URN
        }
        return ClipPart.drop(name, count + 1)
    }
}
