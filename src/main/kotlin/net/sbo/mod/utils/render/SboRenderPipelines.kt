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
import net.sbo.mod.SBOKotlin

/** Add new pipelines to [net.sbo.mod.compat.IrisCompatibility] */
object SboRenderPipelines {
    val LINES_THROUGH_WALLS: RenderPipeline = RenderPipelines.register(
        RenderPipeline.builder(RenderPipelines.LINES_SNIPPET)
            .withLocation(SBOKotlin.id("pipeline/line_through_walls"))
            .withDepthStencilState(DepthStencilState(CompareOp.ALWAYS_PASS, false, 0.0f, 0.0f))
            //#if MC > 26.2
            //$$ .withColorTargetState(ColorTargetState.DEFAULT)
            //#endif
            .build()
    )

    val QUADS_THROUGH_WALLS: RenderPipeline = RenderPipelines.register(
        RenderPipeline.builder()
            .withLocation(SBOKotlin.id("pipeline/quads_through_walls"))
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
            .withDepthStencilState(DepthStencilState(CompareOp.ALWAYS_PASS, false, 0.0f, 0.0f))
            .withCull(false)
            .build()
    )
}
