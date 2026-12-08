package net.sbo.mod.utils.http

import net.sbo.mod.SBOKotlin
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.events.annotations.SboModule

/** Tells the backend every few minutes that this player is online in Skyblock. */
@SboModule
object ActiveUsers {
    fun init() {
        Register.onTick(20 * 60 * 4) {
            if (World.isInSkyblock()) {
                countActiveUser()
            }
        }
    }

    /** Tells the backend this player is online, it counts everyone from the last 5 minutes. */
    private fun countActiveUser() {
        SboApi.countActiveUsers()
            .result { response ->
                if (!response.isSuccessful) {
                    SBOKotlin.logger.error("Failed to count active players: ${response.code} ${response.message}")
                }
            }
            .error { exception ->
                SBOKotlin.logger.error("Error while counting active players", exception)
            }
    }
}
