package net.sbo.mod.utils.data

import net.sbo.mod.utils.data.configs.achievements.AchievementsData
import net.sbo.mod.utils.data.configs.diana.DianaStatsData
import net.sbo.mod.utils.data.configs.overlay.OverlayData
import net.sbo.mod.utils.data.configs.partyfinder.PartyFinderConfigState

fun AchievementsData.save() = DataManager.save(DataManager::achievementsData)

fun DianaStatsData.save() = DataManager.save(DataManager::dianaStatsData)

fun OverlayData.save() = DataManager.save(DataManager::overlayData)

fun PartyFinderConfigState.save() = DataManager.save(DataManager::partyFinderConfigState)
