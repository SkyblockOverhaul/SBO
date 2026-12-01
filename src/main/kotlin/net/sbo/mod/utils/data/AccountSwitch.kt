package net.sbo.mod.utils.data

import net.sbo.mod.SBOKotlin
import net.sbo.mod.utils.data.cloud.CloudSync
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.overlay.OverlayManager

/**
 * Account switcher mods change the Minecraft account in the main menu. SBO then saves the settings and data of the old
 * account into its folder and loads the ones of the new account (see SboFolder), like a restart would.
 * In a world nothing is switched: the BPH report and Cloud Sync pause until the player is back in the main menu.
 */
object AccountSwitch {
    fun init() {
        Register.onTick(20) {
            if (SBOKotlin.mc.level == null && !SboFolder.sameAccount()) switch()
        }
    }

    private fun switch() {
        val from = SboFolder.uuid
        SBOKotlin.settings.save()
        DataManager.switchAccount { SboFolder.switchAccount() }
        SBOKotlin.settings.loadFrom(SboFolder.account)
        CloudSync.onAccountSwitch()
        OverlayManager.reloadPositions()
        SBOKotlin.logger.info("[sbo] Switched the SBO settings and data from account $from to ${SboFolder.uuid}")
    }
}
