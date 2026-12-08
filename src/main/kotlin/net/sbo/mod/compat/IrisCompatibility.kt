package net.sbo.mod.compat

import net.irisshaders.iris.api.v0.IrisApi
import net.irisshaders.iris.api.v0.IrisProgram
import net.sbo.mod.utils.render.SboRenderPipelines

object IrisCompatibility {
    fun init() {
        IrisApi.getInstance().assignPipeline(SboRenderPipelines.LINES_THROUGH_WALLS, IrisProgram.LINES)
        IrisApi.getInstance().assignPipeline(SboRenderPipelines.QUADS_THROUGH_WALLS, IrisProgram.BASIC)
    }
}
