package net.sbo.mod.utils.render

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.sbo.mod.utils.waypoint.WaypointManager
import org.joml.Matrix4f

object WaypointRenderer : LevelRenderEvents.CollectSubmits {
    var projection: Matrix4f? = null

    override fun collectSubmits(context: LevelRenderContext) {
        WaypointManager.renderAllWaypoints(context)
        projection = null
    }
}
