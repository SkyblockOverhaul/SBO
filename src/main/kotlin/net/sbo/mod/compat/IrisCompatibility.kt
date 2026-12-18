package net.sbo.mod.compat

import net.fabricmc.loader.api.FabricLoader
import net.irisshaders.iris.api.v0.IrisApi
import net.irisshaders.iris.api.v0.IrisProgram
import net.sbo.mod.utils.render.SboRenderPipelines
import net.sbo.mod.utils.events.annotations.SboModule

/** Tells Iris which shader programs the SBO render pipelines use. Does nothing without Iris. */
@SboModule
object IrisCompatibility {
    fun init() {
        if (FabricLoader.getInstance().isModLoaded("iris")) assignPipelines()
    }

    /** Only runs with Iris loaded, so the Iris classes are never touched without it. */
    private fun assignPipelines() {
        IrisApi.getInstance().assignPipeline(SboRenderPipelines.LINES_THROUGH_WALLS, IrisProgram.LINES)
        IrisApi.getInstance().assignPipeline(SboRenderPipelines.QUADS_THROUGH_WALLS, IrisProgram.BASIC)
        IrisApi.getInstance().assignPipeline(SboRenderPipelines.LINES_DEPTH_TESTED, IrisProgram.LINES)
        IrisApi.getInstance().assignPipeline(SboRenderPipelines.QUADS_DEPTH_TESTED, IrisProgram.BASIC)
    }
}
