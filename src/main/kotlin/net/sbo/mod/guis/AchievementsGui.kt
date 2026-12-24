package net.sbo.mod.guis

import net.sbo.mod.diana.achievements.AchievementRarity
import net.sbo.mod.guis.look.SboLook
import net.sbo.mod.guis.look.UiScale
import net.sbo.mod.guis.look.useSboScale
import net.sbo.mod.guis.look.useSboTheme
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.chips
import net.sbo.weaveui.core.dsl.classNames
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.header
import net.sbo.weaveui.core.dsl.img
import net.sbo.weaveui.core.dsl.input
import net.sbo.weaveui.core.dsl.scroll
import net.sbo.weaveui.core.dsl.segmented
import net.sbo.weaveui.core.dsl.select
import net.sbo.weaveui.core.dsl.span
import net.sbo.weaveui.fabric.WeaveUI
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.achievements.Achievement
import net.sbo.mod.diana.achievements.AchievementManager
import net.sbo.mod.diana.achievements.GlobalAchievements
import net.sbo.mod.settings.categories.Debug
import net.sbo.mod.settings.categories.Drops
import net.sbo.mod.utils.clips.AchievementClipRule
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.data.configs.achievements.AchievementsView
import java.util.Locale
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.guis.look.closeButton

@SboModule
object AchievementsGui {
    private val STYLES = listOf("sbo:ui/achievements/achievements.css", SboLook.STYLE)
    private val rarityLabels = AchievementRarity.entries.map { it.label }

    /** Opens the window. Must run on the client thread. */
    fun open() {
        ScreenBack.open { WeaveUI.open(App, STYLES, title = "SBO Achievements") }
    }

    fun init() {
        Register.command("sboachievements") { mc.schedule { open() } }
    }

    private enum class AchievementStatus(val id: String, val label: String) {
        ALL("all", "All"),
        LOCKED("locked", "Locked"),
        UNLOCKED("unlocked", "Unlocked"),
        CLIPPED("clipped", "Clipped");

        companion object {
            fun fromId(id: String) = entries.firstOrNull { it.id == id } ?: ALL
        }
    }

    private data class Entry(val achievement: Achievement, val unlocked: Boolean, val times: Int, val thisEvent: Boolean)

    private const val SORT_GLOBAL = "global"

    private fun loadView(): AchievementsView =
        DataManager.sboData.achievementsView ?: AchievementsView.fromLegacyFilter(DataManager.sboData.achievementFilter)

    private fun entries(): List<Entry> {
        val totals = DataManager.achievementsData.totalAchievements
        return AchievementManager.achievements.values.map { a ->
            Entry(a, a.isUnlocked(total = true), totals[a.id] ?: 0, a.repeatable && Debug.repeatableAchie && a.isUnlocked())
        }
    }

    private val App = component("Achievements") {
        var view by useState(loadView())
        var query by useState("")
        val grouped = view.sort == "grouped"
        val forceUpdate = useForceUpdate()
        useSboScale(UiScale.own(view.uiScale))
        useSboTheme("achievements")

        useEffect {
            val remove = GlobalAchievements.addListener { forceUpdate() }
            GlobalAchievements.refresh()
            onCleanup { remove() }
        }
        val global = GlobalAchievements.stats?.takeIf { GlobalAchievements.enabled }
        val globalOrder: Comparator<Entry>? = global?.let { g ->
            if (view.globalOrder == "most") compareBy({ -g.count(it.achievement.id) }, { it.achievement.id })
            else compareBy({ g.count(it.achievement.id) }, { it.achievement.id })
        }
        val sort = if (view.sort == SORT_GLOBAL && globalOrder == null) "id" else view.sort
        // The global sort shows its order toggle in place of the type toggle and lists every type
        val type = if (sort == SORT_GLOBAL) "all" else view.type

        fun update(next: AchievementsView) {
            view = next
            DataManager.sboData.achievementsView = next
            DataManager.save(DataManager::sboData)
        }

        // The camera only shows while Medal or OBS clips achievements
        val clipping = Drops.medalEnabled && Drops.medalAchievementClips || Drops.obsEnabled && Drops.obsAchievementClips
        val onClip: (() -> Unit)? = if (clipping) forceUpdate else null
        val status = AchievementStatus.fromId(view.status).takeUnless { it == AchievementStatus.CLIPPED && !clipping } ?: AchievementStatus.ALL

        val ofType = entries().filter { type != "repeatable" || it.achievement.repeatable }
        val unlockedCount = ofType.count { it.unlocked }
        val percent = if (ofType.isEmpty()) 0.0 else unlockedCount * 100.0 / ofType.size
        val shown = ofType
            .asSequence()
            .filter { e ->
                when (status) {
                    AchievementStatus.LOCKED -> !e.unlocked
                    AchievementStatus.UNLOCKED -> e.unlocked
                    AchievementStatus.CLIPPED -> AchievementClipRule.clips(e.achievement)
                    AchievementStatus.ALL -> true
                }
            }
            .filter { it.achievement.rarity.label !in view.hiddenRarities }
            .filter { (achievement, unlocked) ->
                // The description of a locked secret achievement stays hidden, also from the search
                val description = if (achievement.hidden && !unlocked) "" else achievement.description
                query.isBlank() || listOf(achievement.name, description, achievement.rarity.label).any { it.contains(query.trim(), ignoreCase = true) }
            }
            .sortedWith(
                when (sort) {
                    "rarity" -> compareBy({ it.achievement.rarity }, { it.achievement.id })
                    SORT_GLOBAL -> globalOrder
                    else -> null
                } ?: compareBy { it.achievement.id }
            )
            .toList()

        div(className = "ach-window") {
            header(className = "ach-header") {
                span(className = "ach-title") { +"Achievements" }
                div(className = "ach-progress", title = if (type == "repeatable") "Repeatable achievements you have unlocked" else "Achievements you have unlocked") {
                    span(className = "ach-progress-text") { +"$unlockedCount/${ofType.size} · ${String.format(Locale.ROOT, "%.1f", percent)}%" }
                    div(className = "ach-bar") { div(className = "ach-bar-fill", style = "width: ${String.format(Locale.ROOT, "%.2f", percent)}%") }
                }
                div(className = "ach-spacer")
                select(value = UiScale.id(UiScale.own(view.uiScale)), onChange = { e -> update(view.copy(uiScale = UiScale.parse(e.value))) }, className = "ach-scale-select") {
                    UiScale.OWN_CHOICES.forEach { scale -> option(UiScale.id(scale), "Size: ${UiScale.label(scale)}") }
                }
                closeButton("ach-close") { WeaveUI.close() }
            }

            div(className = "ach-toolbar") {
                input(type = "text", value = query, placeholder = "Search...", onChange = { query = it.value }, className = "ach-search")
                select(value = status.id, onChange = { e -> update(view.copy(status = AchievementStatus.fromId(e.value).id)) }) {
                    AchievementStatus.entries.forEach {
                        if (clipping || it != AchievementStatus.CLIPPED) option(it.id, it.label)
                    }
                }
                segmented(value = sort, onChange = { update(view.copy(sort = it)) }) {
                    option("id", "Default")
                    option("rarity", "Rarity")
                    option("grouped", "Grouped", title = "A section per rarity with its own progress")
                    if (global != null) option(SORT_GLOBAL, "Global", title = "Sorted by how many players have each achievement")
                }
                if (sort == SORT_GLOBAL) {
                    segmented(value = view.globalOrder, onChange = { update(view.copy(globalOrder = it)) }) {
                        option("least", "Rarest", title = "The achievements the fewest players have first")
                        option("most", "Most common", title = "The achievements the most players have first")
                    }
                } else {
                    segmented(value = view.type, onChange = { update(view.copy(type = it)) }) {
                        option("all", "All")
                        option("repeatable", "Repeatable", title = "Achievements you can unlock again every Diana event")
                    }
                }
            }
            chips(
                values = rarityLabels.filter { it !in view.hiddenRarities },
                onChange = { shownRarities -> update(view.copy(hiddenRarities = rarityLabels.asSequence().filter { it !in shownRarities }
                    .toMutableList())) },
                className = "ach-rarities"
            ) {
                AchievementRarity.entries.forEach { option(it.label, it.label, className = rarityClass(it)) }
            }

            scroll(className = "ach-list weaveui-autohide") {
                when {
                    shown.isEmpty() -> div(className = "ach-empty") { +"No achievements match." }
                    grouped -> AchievementRarity.entries.forEach { rarity ->
                        val group = shown.filter { it.achievement.rarity == rarity }
                        if (group.isEmpty()) return@forEach
                        val all = ofType.filter { it.achievement.rarity == rarity }
                        div(className = classNames("ach-group-title", rarityClass(rarity)), key = "group:${rarity.label}") {
                            span(className = "ach-group-name") { +rarity.label }
                            span(className = "ach-group-count") { +"${all.count { it.unlocked }}/${all.size}" }
                        }
                        div(className = "ach-grid", key = "grid:${rarity.label}") { group.forEach { card(it, global, onClip) } }
                    }
                    else -> div(className = "ach-grid") { shown.forEach { card(it, global, onClip) } }
                }
            }
        }
    }

    private fun NodeBuilder.card(entry: Entry, global: GlobalAchievements.Stats?, onClip: (() -> Unit)?) {
        val a = entry.achievement
        div(className = classNames("ach-card", rarityClass(a.rarity), "unlocked" to entry.unlocked), key = a.id) {
            div(className = "ach-card-head") {
                span(className = "ach-name") { +a.name }
                if (onClip != null) clipButton(a, onClip)
                if (entry.unlocked) img(src = "sbo:ui/achievements/check.svg", className = "ach-check", title = "Unlocked")
            }
            div(className = "ach-desc") { +a.description }
            div(className = "ach-card-foot") {
                span(className = "ach-rarity") { +a.rarity.label }
                if (a.hidden) span(className = "ach-tag", title = "Hidden until unlocked") { +"Secret" }
                if (a.repeatable) span(className = "ach-tag", title = "Can be unlocked again every Diana event") { +"Repeatable" }
                if (entry.times > 1) span(className = "ach-tag", title = "Unlocked ${entry.times} times") { +"×${entry.times}" }
                if (entry.thisEvent) span(className = "ach-tag ok", title = "Unlocked in the current Diana event") { +"This event" }
                if (global != null) span(className = "ach-global", title = globalTitle(global, a.id)) { +percentText(global.percent(a.id), global.count(a.id)) }
            }
        }
    }

    private fun NodeBuilder.clipButton(a: Achievement, onClip: () -> Unit) {
        val clipped = AchievementClipRule.clips(a)
        val picked = AchievementClipRule.picked(a)
        val why = when {
            picked -> if (clipped) "Clipped, picked by you" else "Not clipped, skipped by you"
            clipped -> "Clipped: ${AchievementClipRule.kind(a).label}"
            else -> "Not clipped: ${AchievementClipRule.kind(a).label} is off in Achievement Clips"
        }
        button(
            className = classNames("ach-clip", "on" to clipped, "picked" to picked),
            title = "$why. Click to ${if (clipped) "not clip it" else "clip it"}.",
            onClick = {
                AchievementClipRule.toggle(a)
                onClip()
            },
        ) { img(src = "sbo:ui/achievements/clip.svg", className = "ach-clip-icon") }
    }

    private fun rarityClass(rarity: AchievementRarity) = "ach-r-${rarity.label.lowercase()}"

    /** An achievement only very few players have shows as <0.1% instead of 0%. */
    private fun percentText(percent: Double, count: Int): String =
        if (count > 0 && percent < 0.1) "<0.1%" else "${String.format(Locale.ROOT, "%.1f", percent)}%"

    private fun globalTitle(global: GlobalAchievements.Stats, id: Int): String {
        val count = global.count(id)
        val players = global.players
        return """
            ${percentText(global.percent(id), count)} of players have this achievement
            ${String.format(Locale.ROOT, "%,d", count)} of ${String.format(Locale.ROOT, "%,d", players)} players

            Only counts players with Global Achievements on.
        """.trimIndent()
    }

}
