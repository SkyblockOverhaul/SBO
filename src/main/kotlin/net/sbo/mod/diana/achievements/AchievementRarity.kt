package net.sbo.mod.diana.achievements

/** Declaration order is the GUI sort order. Filter settings store the original labels. */
enum class AchievementRarity(val label: String, val color: String, val challengeEffects: Boolean = false) {
    COMMON("Common", "§f"),
    UNCOMMON("Uncommon", "§a"),
    RARE("Rare", "§9"),
    EPIC("Epic", "§5"),
    LEGENDARY("Legendary", "§6"),
    MYTHIC("Mythic", "§d"),
    DIVINE("Divine", "§b", challengeEffects = true),
    CELESTIAL("Celestial", "§1", challengeEffects = true),
    IMPOSSIBLE("Impossible", "§4", challengeEffects = true)
}
