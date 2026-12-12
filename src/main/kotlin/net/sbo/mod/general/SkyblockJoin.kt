package net.sbo.mod.general

import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.achievements.AchievementManager.unlockAchievement
import net.sbo.mod.diana.tracker.MayorReset
import net.sbo.mod.partyfinder.PartyPlayer
import net.sbo.mod.qol.ModConflictsWarning
import net.sbo.mod.settings.SettingsChanges
import net.sbo.mod.settings.categories.Debug
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.version.UpdateChecker
import java.util.regex.Pattern

/**
 * Runs once on the first join into SkyBlock after the game starts.
 * It shows the update and settings notices and loads the party finder stats.
 * It also sets the particle quality unless Debug turns that off.
 * Five seconds later it warns about debug messages and a low render distance.
 */
@SboModule
object SkyblockJoin {
    private val PARTICLES_SET = Pattern.compile("^§aMaximum Particles per Tick now: 50$")

    fun init() {
        Register.onTick(100) { unregister ->
            if (mc.player == null || !World.isInSkyblock()) return@onTick
            onFirstJoin()
            unregister()
        }
    }

    private fun onFirstJoin() {
        if (UpdateChecker.isUpdateAvailable) UpdateChecker.printUpdateMessage()
        SettingsChanges.announce()
        MayorReset.check()
        PartyPlayer.load()
        unlockAchievement(38)
        if (!Debug.disableAutoTweaks) {
            Register.onChatMessageCancelable(PARTICLES_SET) { _, _, unregister ->
                unregister()
                false
            }
            Chat.command("particlequality extreme")
        }
        Register.onTick(100) { unregister ->
            warnings()
            unregister()
        }
    }

    private fun warnings() {
        if (Debug.debugOnlyMessages) {
            Chat.chat("§6[SBO] §cDebug messages are enabled! §eThis option is only intended to be used when instructed by a SBO developer to troubleshoot issues. Please disable the \"Debug Messages\" option from the Debug category within the /sbo settings menu unless you are troubleshooting issues. Having this option enabled WILL result in repeating, unwanted debug messages in chat during gameplay.", true)
        }
        val renderDist = mc.options.renderDistance().get()
        if (renderDist < 8) {
            Chat.chat("§6[SBO] §cLow render distance detected ($renderDist)! §eThis will negatively affect the Diana solvers. Please set your Render Distance to at least 8 from the vanilla options menu.", true)
        }

        ModConflictsWarning.checks()
    }
}
