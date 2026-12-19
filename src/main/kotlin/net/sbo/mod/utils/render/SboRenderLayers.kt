package net.sbo.mod.utils.render

import net.minecraft.client.renderer.rendertype.RenderSetup
import net.minecraft.client.renderer.rendertype.RenderType

object SboRenderLayers {
    val LINES_THROUGH_WALLS: RenderType = RenderType.create(
        "sbo/lines_through_walls",
        RenderSetup.builder(SboRenderPipelines.LINES_THROUGH_WALLS)
            .createRenderSetup()
    )

    val QUADS_THROUGH_WALLS: RenderType = RenderType.create(
        "sbo/quads_through_walls",
        RenderSetup.builder(SboRenderPipelines.QUADS_THROUGH_WALLS)
            .sortOnUpload()
            //#if MC > 26.2
            //$$ .setOitPipelines(SboRenderPipelines.OIT_QUADS_THROUGH_WALLS)
            //#endif
            .createRenderSetup()
    )

    val LINES_DEPTH_TESTED: RenderType = RenderType.create(
        "sbo/lines_depth_tested",
        RenderSetup.builder(SboRenderPipelines.LINES_DEPTH_TESTED)
            .createRenderSetup()
    )

    val QUADS_DEPTH_TESTED: RenderType = RenderType.create(
        "sbo/quads_depth_tested",
        RenderSetup.builder(SboRenderPipelines.QUADS_DEPTH_TESTED)
            .sortOnUpload()
            //#if MC > 26.2
            //$$ .setOitPipelines(SboRenderPipelines.OIT_QUADS_DEPTH_TESTED)
            //#endif
            .createRenderSetup()
    )
}
