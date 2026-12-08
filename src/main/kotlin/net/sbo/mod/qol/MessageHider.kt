package net.sbo.mod.qol

import net.sbo.mod.settings.categories.General
import net.sbo.mod.utils.events.Register
import java.util.regex.Pattern
import net.sbo.mod.utils.events.annotations.SboModule

@SboModule
object MessageHider {
    /** [noFormatting] matches the text without color codes. */
    private data class HideRule(val pattern: Pattern, val noFormatting: Boolean = false, val isEnabled: () -> Boolean)

    private val generalRules = listOf(
        HideRule(Pattern.compile("^§cAutopet §eequipped your (.*?) §a§lVIEW RULE$")) { General.HiddenMessage.AUTOPET in General.hideMessages },
        HideRule(Pattern.compile("^§7Your Implosion hit (.*?) §7damage\\.$")) { General.HiddenMessage.IMPLOSION in General.hideMessages },
    )

    private val dianaRules = listOf(
        HideRule(Pattern.compile("^Follow the arrows!$"), noFormatting = true) { General.HiddenMessage.DIANA in General.hideMessages },
        HideRule(Pattern.compile("^§cThis ability is on cooldown for (.*?)$")) { General.HiddenMessage.DIANA in General.hideMessages },
        HideRule(Pattern.compile("""^§7Warping\.\.\.$""")) { General.HiddenMessage.DIANA in General.hideMessages },
        HideRule(Pattern.compile("^§cThere are blocks in the way!$")) { General.HiddenMessage.DIANA in General.hideMessages },
        HideRule(Pattern.compile("^Couldn't find an appropriate burrow, try again!$"), noFormatting = true) { General.HiddenMessage.DIANA in General.hideMessages },
        HideRule(Pattern.compile("^Defeat all the burrow defenders in order to dig it!$"), noFormatting = true) { General.HiddenMessage.DIANA in General.hideMessages },
    )

    private val killComboRules = listOf(
        HideRule(Pattern.compile("^\\+\\d+ Kill Combo .*$"), noFormatting = true) { General.HiddenMessage.KILL_COMBO in General.hideMessages },
        HideRule(Pattern.compile("^Your Kill Combo has expired! You reached a \\d+ Kill Combo!$"), noFormatting = true) { General.HiddenMessage.KILL_COMBO in General.hideMessages },
    )

    fun init() {
        (generalRules + dianaRules + killComboRules).forEach { rule ->
            Register.onChatMessageCancelable(rule.pattern, rule.noFormatting) { _, _ -> !rule.isEnabled() }
        }
    }
}

