package net.sbo.mod.diana.guide.tabs

import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.a
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.details
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.img
import net.sbo.weaveui.core.dsl.item
import net.sbo.weaveui.core.dsl.li
import net.sbo.weaveui.core.dsl.p
import net.sbo.weaveui.core.dsl.span
import net.sbo.weaveui.core.dsl.ul
import net.sbo.mod.diana.guide.DianaGuide
import net.sbo.mod.diana.guide.GearScan
import net.sbo.mod.diana.guide.GuideData
import net.sbo.mod.diana.guide.GuideGui
import net.sbo.mod.diana.guide.ago
import net.sbo.mod.diana.guide.link
import net.sbo.mod.diana.guide.menus.MenuGuide
import net.sbo.mod.diana.guide.menus.PetRulesReader
import net.sbo.mod.diana.guide.menus.RuleState

/**
 * The Pet Rules tab. Each rule shows the trigger and then the pet with its held item like the Hypixel Autopet menu.
 * After the Autopet menu was opened once each rule also shows whether the player has it set up.
 */
internal fun NodeBuilder.petRulesTab(guide: DianaGuide, now: Long) {
    val readAt = PetRulesReader.readAt
    div(className = "dg-toolbar") {
        span(className = "dg-hint dg-grow") {
            +if (readAt == null) "Open your Autopet rules once to check which ones you have."
            else "Checked against your Autopet rules ${ago(now - readAt)}. Open them again after a change."
        }
        button(
            disabled = !GearScan.onSkyblock(),
            title = if (GearScan.onSkyblock()) "Opens /pets and outlines where to click" else "Join SkyBlock to open your pets",
            onClick = { MenuGuide.start(MenuGuide.AUTOPET) { GuideGui.open("pets") } }
        ) { +"Update Pet Rules" }
    }
    guide.petRules.forEach { group ->
        div(className = "dg-section", key = "title:${group.title}") {
            +group.title
            group.hint?.let { span(className = "dg-hint") { +it } }
        }
        group.rules.forEachIndexed { i, rule ->
            val state = rule.match?.let { PetRulesReader.state(it) } ?: RuleState.UNKNOWN
            div(className = "dg-rule ${state.name.lowercase()}", key = "${group.title}:$i") {
                div(className = "dg-rule-when") {
                    div { +rule.`when` }
                    rule.unless?.let { div(className = "dg-hint") { +it } }
                    rule.why?.let { div(className = "dg-rule-why") { +it } }
                }
                span(className = "dg-rule-arrow") { +"→" }
                div(className = "dg-rule-pet") {
                    div(className = "dg-rule-icon") {
                        rule.icon?.let { key -> GuideData.icon(key)?.let { item(it, className = "dg-rule-item", decorations = false) } }
                        rule.badge?.let { key -> GuideData.icon(key)?.let { item(it, className = "dg-slot-badge", decorations = false) } }
                    }
                    span(className = "dg-r-${rule.rarity}") { +rule.pet }
                }
                ruleChip(state)
            }
        }
    }
}

private fun NodeBuilder.ruleChip(state: RuleState) {
    when (state) {
        RuleState.SET_UP -> span(className = "dg-chip have") { +"✓ Set up" }
        RuleState.DISABLED -> span(className = "dg-chip disabled") { +"Disabled" }
        RuleState.MISSING -> span(className = "dg-chip missing") { +"Missing" }
        RuleState.UNKNOWN -> span(className = "dg-chip unknown") { +"Not checked" }
    }
}


/**
 * The Technique tab. The written guide chapter with one collapsible section per topic. Where to ask about the guide
 * shows at both ends. The full guide credit is already at the bottom of every tab.
 */
internal fun NodeBuilder.techniqueTab(guide: DianaGuide, onSetting: (String) -> Unit) {
    val credit = guide.credit
    div(className = "dg-credit") {
        +"${credit.questions} "
        link("SBO Discord", credit.discord)
    }
    guide.technique.forEachIndexed { i, section ->
        details(
            section.title,
            defaultOpen = GuideGui.openSections?.contains(section.title) ?: (i == 0),
            onToggle = { open -> GuideGui.toggleSection(guide, section.title, open) },
            className = "dg-article",
            key = section.title
        ) {
            section.parts.forEachIndexed { j, part ->
                div(className = "dg-part", key = "$i:$j") {
                    part.heading?.let { div(className = "dg-part-heading") { +it } }
                    part.text?.let { p(className = "dg-part-text") { +it } }
                    if (part.bullets.isNotEmpty()) ul(className = "dg-part-list") {
                        part.bullets.forEach { li(key = it) { +it } }
                    }
                    part.link?.let { link(it.label, it.url) }
                    if (part.settings.isNotEmpty()) div(className = "dg-part-settings") {
                        part.settings.forEach { setting ->
                            a(
                                className = "dg-link dg-setting-link",
                                key = setting.id,
                                title = "Opens this SBO setting. Escape comes back here.",
                                onClick = { onSetting(setting.id) }
                            ) {
                                img(src = "sbo:ui/dianaguide/settings.svg", className = "dg-setting-icon")
                                +setting.label
                            }
                        }
                    }
                }
            }
        }
    }
    div(className = "dg-credit dg-credit-end") {
        +"${credit.questions} "
        link("SBO Discord", credit.discord)
    }
}
