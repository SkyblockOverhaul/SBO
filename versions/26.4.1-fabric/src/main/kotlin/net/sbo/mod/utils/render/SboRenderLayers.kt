package net.sbo.mod.utils.render

import net.minecraft.client.renderer.rendertype.RenderSetup
import net.minecraft.client.renderer.rendertype.RenderType

object SboRenderLayers {
    val LINES_THROUGH_WALLS: RenderType = RenderType.create(
        "sbo/lines_through_walls",
        RenderSetup.nonOitBuilder(SboRenderPipelines.LINES_THROUGH_WALLS).createRenderSetup()
    )

    val QUADS_THROUGH_WALLS: RenderType = RenderType.create(
        "sbo/quads_through_walls",
        RenderSetup.builder(SboRenderPipelines::throughWallQuads).sortOnUpload().createRenderSetup()
    )

    val LINES_DEPTH_TESTED: RenderType = RenderType.create(
        "sbo/lines_depth_tested",
        RenderSetup.nonOitBuilder(SboRenderPipelines.LINES_DEPTH_TESTED).createRenderSetup()
    )

    val QUADS_DEPTH_TESTED: RenderType = RenderType.create(
        "sbo/quads_depth_tested",
        RenderSetup.builder(SboRenderPipelines::depthTestedQuads).sortOnUpload().createRenderSetup()
    )
}
