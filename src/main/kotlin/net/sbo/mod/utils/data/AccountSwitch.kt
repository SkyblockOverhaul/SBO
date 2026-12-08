package net.sbo.mod.utils.data

import net.sbo.mod.SBOKotlin
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.data.cloud.CloudSync
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.overlay.OverlayManager
import net.sbo.mod.utils.events.annotations.SboModule

/**
 * Account switcher mods change the Minecraft account in the main menu. SBO then saves the settings and data of the old
 * account into its folder and loads the ones of the new account (see SboFolder), like a restart would.
 * In a world nothing is switched: the BPH report and Cloud Sync pause until the player is back in the main menu.
 */
@SboModule
object AccountSwitch {
    /**
     * The account a switch to failed for. It is not tried again until the player changes accounts again, an error in
     * the client tick would crash the game. SboFolder tells the player in chat once they join a world.
     */
    private var failedFor: String? = null

    fun init() {
        Register.onTick(20) {
            if (SBOKotlin.mc.level != null || SboFolder.sameAccount()) return@onTick
            val to = runCatching { Player.accountUuid() }.getOrNull() ?: return@onTick
            if (to == failedFor) return@onTick
            try {
                switch()
                failedFor = null
            } catch (e: Exception) {
                failedFor = to
                SBOKotlin.logger.error("[sbo] Could not switch the SBO settings and data to account $to", e)
            }
        }
    }

    private fun switch() {
        val from = SboFolder.uuid
        SBOKotlin.settings.save()
        DataManager.switchAccount { SboFolder.switchAccount() }
        CloudSync.onAccountSwitch()
        OverlayManager.reloadPositions()
        SBOKotlin.logger.info("[sbo] Switched the SBO settings and data from account $from to ${SboFolder.uuid}")
    }
}
