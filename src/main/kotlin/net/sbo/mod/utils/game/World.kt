package net.sbo.mod.utils.game

import net.sbo.mod.utils.HypixelModApi
import net.sbo.mod.utils.events.Register
import net.sbo.mod.settings.categories.Debug
import net.minecraft.world.entity.LivingEntity
import net.sbo.mod.SBO.mc
import net.sbo.mod.utils.hubcache.hubIslandFilter

object World {
    @Volatile
    private var location = "None"
    private var inHub = false
    private var none = true

    private var isInSkyblock = false

    init {
        Register.onTick {
            isInSkyblock = Debug.alwaysInSkyblock ||
                if (HypixelModApi.isOnHypixel) HypixelModApi.isOnSkyblock
                else ScoreBoard.getTitle().contains("SKYBLOCK")
        }
    }

    /**
     * Re-reads the area from the TabList. Called by TabList whenever its cache was rebuilt.
     */
    internal fun updateLocation() {
        location = TabList.findInfo("Area: ") ?: "None"
        val wasInHub = inHub
        inHub = "Hub" == location
        if (wasInHub != inHub) hubIslandFilter.locationChanged(inHub)
        none = "None" == location
    }

    /**
     * Retrieves the current world name from the TabList.
     * If the world name is not found, it returns "None".
     */
    fun getWorld(): String = location

    fun isInHub(): Boolean = inHub

    fun isNone(): Boolean = none

    /**
     * Checks if the player is currently in Skyblock.
     * On Hypixel the location packet decides, the scoreboard title can still say SkyBlock in a lobby.
     * The title is only used off Hypixel.
     * @return true if the player is in Skyblock, false otherwise.
     */
    fun isInSkyblock(): Boolean = isInSkyblock

    /**
     * Checks that a player is in the Hub and this living entity is alive and indexed in the current client level.
     * Invisible entities can still be valid.
     */
    fun LivingEntity.isValidEntityInHub(): Boolean {
        val level = mc.level

        // isAlive rejects discarded entities. The ID lookup also rejects duplicate-UUID entities that
        // can receive a load event even when the client did not index them.
        return mc.player != null && level != null && this.level() === level && !this.dead && isInHub() &&
            this.isAlive && level.getEntity(this.id) === this
    }
}
