package net.sbo.mod.utils.hubcache

import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.renderer.SectionOcclusionGraph
import net.minecraft.core.SectionPos
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.Level
import net.sbo.mod.settings.categories.Performance
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.TickEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import net.sbo.mod.utils.game.World

object HubIslandRendering {
    private var confirmedLevel: ClientLevel? = null

    // The occlusion graph also reads this snapshot from its background update.
    @Volatile
    private var filter: FilteredView? = null

    private class FilteredView(val level: ClientLevel, val graph: SectionOcclusionGraph)

    fun confirmArea(level: ClientLevel?, packet: ClientboundPlayerInfoUpdatePacket) {
        if (level == null || confirmedLevel === level) return
        // The tab list can still contain the previous server's Area entry after a warp.
        if (packet.entries().any { it.displayName()?.string?.trim() == "Area: Hub" }) confirmedLevel = level
    }

    fun resetArea() {
        confirmedLevel = null
    }

    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) {
        resetArea()
        filter = null
    }

    @SboEvent
    fun onTick(event: TickEvent) {
        val client = event.client
        val level = client.level
        if (level == null) resetArea()
        val previousLevel = filter?.level
        // Keep this level's confirmed filter through a missing Area line. Respawns clear the confirmation.
        val inHub = World.isInHub() || level === previousLevel && World.isNone()
        val visibleHub = level?.takeIf { it === confirmedLevel && inHub && Performance.chunkCacheRenderHubIslandOnly }
        if (previousLevel === visibleHub) return

        if (level == null || level !== visibleHub && level !== previousLevel) {
            filter = null
            return
        }

        val graph = client.levelRenderer.sectionOcclusionGraph()
        filter = visibleHub?.let { FilteredView(it, graph) }
        when {
            HubChunkCache.sodiumLoaded -> SodiumCompat.refreshOutsideIsland(level)
            visibleHub != null -> graph.invalidate()
            // Vanilla can reuse the island's meshes on enable. On disable, compile the sections skipped while active.
            else -> client.levelExtractor.allChanged()
        }
    }

    fun isFiltering(level: Level): Boolean = filter?.level === level

    @JvmStatic
    fun hidesTerrain(level: Level, chunkX: Int, chunkZ: Int): Boolean =
        isFiltering(level) && !HubIsland.containsTerrain(chunkX, chunkZ)

    @JvmStatic
    fun hidesTerrain(graph: SectionOcclusionGraph, sectionNode: Long): Boolean =
        filter?.graph === graph && !HubIsland.containsTerrain(SectionPos.x(sectionNode), SectionPos.z(sectionNode))

    @JvmStatic
    fun hidesEntity(entity: Entity): Boolean {
        val level = filter?.level ?: return false
        if (entity.level() !== level || entity is LocalPlayer) return false
        val chunk = entity.chunkPosition()
        if (HubIsland.containsTerrain(chunk.x(), chunk.z())) return false
        val player = if (entity.isVehicle) Minecraft.getInstance().player else null
        return player == null || !entity.hasIndirectPassenger(player)
    }
}
