package net.sbo.mod.utils.render

//#if MC > 26.2
//$$ import com.mojang.renderpearl.api.pipeline.BlendFunction
//$$ import com.mojang.renderpearl.api.pipeline.ColorTargetState
//$$ import com.mojang.renderpearl.api.pipeline.PrimitiveTopology
//#else
import com.mojang.blaze3d.pipeline.BlendFunction
import com.mojang.blaze3d.pipeline.ColorTargetState
import com.mojang.blaze3d.PrimitiveTopology
//#endif
import com.mojang.blaze3d.pipeline.DepthStencilState
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.platform.CompareOp
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import net.minecraft.client.renderer.BindGroupLayouts
import net.minecraft.client.renderer.RenderPipelines
//#if MC > 26.2
//$$ import net.minecraft.client.renderer.oit.OitPipelineSet
//#endif
import net.sbo.mod.SBO

/** Add new pipelines to [net.sbo.mod.compat.IrisCompatibility] */
object SboRenderPipelines {
    val LINES_THROUGH_WALLS: RenderPipeline = RenderPipelines.register(
        RenderPipeline.builder(RenderPipelines.LINES_SNIPPET)
            .withLocation(SBO.id("pipeline/line_through_walls"))
            .withDepthStencilState(DepthStencilState(CompareOp.ALWAYS_PASS, false, 0.0f, 0.0f))
            //#if MC > 26.2
            //$$ .withColorTargetState(ColorTargetState.DEFAULT)
            //#endif
            .build()
    )

    /** The depth buffer is reversed, nearer is greater. */
    private val DEPTH_TESTED = DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false, 0.0f, 0.0f)

    val LINES_DEPTH_TESTED: RenderPipeline = RenderPipelines.register(
        RenderPipeline.builder(RenderPipelines.LINES_SNIPPET)
            .withLocation(SBO.id("pipeline/lines_depth_tested"))
            .withDepthStencilState(DEPTH_TESTED)
            //#if MC > 26.2
            //$$ .withColorTargetState(ColorTargetState.DEFAULT)
            //#endif
            .build()
    )

    val QUADS_THROUGH_WALLS: RenderPipeline = quads("quads_through_walls", DepthStencilState(CompareOp.ALWAYS_PASS, false, 0.0f, 0.0f))

    val QUADS_DEPTH_TESTED: RenderPipeline = quads("quads_depth_tested", DEPTH_TESTED)

    private fun quads(name: String, depth: DepthStencilState): RenderPipeline = RenderPipelines.register(
        RenderPipeline.builder()
            .withLocation(SBO.id("pipeline/$name"))
            .withVertexShader("core/position_color")
            .withFragmentShader("core/position_color")
            //#if MC > 26.2
            //$$ .withBindGroupLayout(BindGroupLayouts.PROJECTION)
            //$$ .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            //#else
            .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)
            //#endif
            .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
            .withPrimitiveTopology(PrimitiveTopology.QUADS)
            .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
            .withDepthStencilState(depth)
            .withCull(false)
            .build()
    )

    //#if MC > 26.2
    //$$ /**
    //$$  * OIT pipelines for [QUADS_THROUGH_WALLS].
    //$$  * With Improved Transparency on, 26.3 draws every blended custom geometry in the OIT phase.
    //$$  * A render type without OIT pipelines crashes the game there.
    //$$  */
    //$$ val OIT_QUADS_THROUGH_WALLS: OitPipelineSet = RenderPipelines.register(
    //$$     OitPipelineSet.builder("sbo_quads_through_walls", RenderPipeline.builder(RenderPipelines.OIT_DEBUG_FILLED_SNIPPET))
    //$$         .withoutDepthTest()
    //$$         .build()
    //$$ )
    //$$
    //$$ val OIT_QUADS_DEPTH_TESTED: OitPipelineSet = RenderPipelines.register(
    //$$     OitPipelineSet.builder("sbo_quads_depth_tested", RenderPipeline.builder(RenderPipelines.OIT_DEBUG_FILLED_SNIPPET)).build()
    //$$ )
    //#endif
}
