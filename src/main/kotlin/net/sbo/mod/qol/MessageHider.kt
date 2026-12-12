package net.sbo.mod.qol

import net.sbo.mod.utils.events.Register
import java.util.regex.Pattern
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.settings.categories.ChatSettings
import net.sbo.mod.settings.categories.ChatSettings.BurrowMessage
import net.sbo.mod.settings.categories.ChatSettings.SpadeMessage

@SboModule
object MessageHider {
    /** [noFormatting] matches the text without color codes. */
    private data class HideRule(val pattern: Pattern, val noFormatting: Boolean = false, val isEnabled: () -> Boolean)

    private val generalRules = listOf(
        HideRule(Pattern.compile("^§cAutopet §eequipped your (.*?) §a§lVIEW RULE$")) { ChatSettings.HiddenMessage.AUTOPET in ChatSettings.hideMessages },
        HideRule(Pattern.compile("^§7Your Implosion hit (.*?) §7damage\\.$")) { ChatSettings.HiddenMessage.IMPLOSION in ChatSettings.hideMessages },
    )

    private val dianaRules = listOf(
        HideRule(Pattern.compile("^Follow the arrows!$"), noFormatting = true) { ChatSettings.hides(SpadeMessage.ARROW_HINT) },
        HideRule(Pattern.compile("^§cThis ability is on cooldown for (.*?)$")) { ChatSettings.hides(SpadeMessage.COOLDOWN) },
        HideRule(Pattern.compile("""^§7Warping\.\.\.$""")) { ChatSettings.HiddenMessage.WARPING in ChatSettings.hideMessages },
        HideRule(Pattern.compile("^§cThere are blocks in the way!$")) { ChatSettings.hides(SpadeMessage.BLOCKS_IN_WAY) },
        HideRule(Pattern.compile("^Couldn't find an appropriate burrow, try again!$"), noFormatting = true) { ChatSettings.hides(SpadeMessage.NO_BURROW) },
        HideRule(Pattern.compile("^Defeat all the burrow defenders in order to dig it!$"), noFormatting = true) { ChatSettings.hides(BurrowMessage.DEFENDERS) },
        HideRule(Pattern.compile("""^Your Empyrean Siamese Lynx strayed too far from it's burrow and has returned\.\.\.$"""), noFormatting = true) { ChatSettings.HiddenMessage.LYNX in ChatSettings.hideMessages },
    )

    private val killComboRules = listOf(
        HideRule(Pattern.compile("^\\+\\d+ Kill Combo .*$"), noFormatting = true) { ChatSettings.HiddenMessage.KILL_COMBO in ChatSettings.hideMessages },
        HideRule(Pattern.compile("^Your Kill Combo has expired! You reached a \\d+ Kill Combo!$"), noFormatting = true) { ChatSettings.HiddenMessage.KILL_COMBO in ChatSettings.hideMessages },
    )

    fun init() {
        (generalRules + dianaRules + killComboRules).forEach { rule ->
            Register.onChatMessageCancelable(rule.pattern, rule.noFormatting) { _, _ -> !rule.isEnabled() }
        }
    }
}

