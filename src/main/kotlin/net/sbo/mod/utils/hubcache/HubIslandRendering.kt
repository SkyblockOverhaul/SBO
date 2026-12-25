package net.sbo.mod.utils.hubcache

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.SectionOcclusionGraph
import net.minecraft.core.SectionPos
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket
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
        val visibleHub = level?.takeIf { it === confirmedLevel && World.isInHub() && Performance.chunkCacheRenderHubIslandOnly }
        val previousLevel = filter?.level
        if (previousLevel === visibleHub) return

        filter = visibleHub?.let { FilteredView(it, client.levelRenderer.sectionOcclusionGraph()) }
        // Rebuild cached meshes once per effective change. The extractor also reloads Sodium's renderer.
        if (level != null && (level === visibleHub || level === previousLevel)) client.levelExtractor.allChanged()
    }

    fun isFiltering(level: Level): Boolean = filter?.level === level

    @JvmStatic
    fun hidesTerrain(level: Level, chunkX: Int, chunkZ: Int): Boolean =
        isFiltering(level) && !HubIsland.containsTerrain(chunkX, chunkZ)

    @JvmStatic
    fun hidesTerrain(graph: SectionOcclusionGraph, sectionNode: Long): Boolean =
        filter?.graph === graph && !HubIsland.containsTerrain(SectionPos.x(sectionNode), SectionPos.z(sectionNode))
}
