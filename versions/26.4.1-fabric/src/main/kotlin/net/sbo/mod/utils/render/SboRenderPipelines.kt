package net.sbo.mod.utils.render

import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.renderpearl.api.pipeline.BlendFunction
import com.mojang.renderpearl.api.pipeline.ColorTargetState
import com.mojang.renderpearl.api.pipeline.CompareOp
import com.mojang.renderpearl.api.pipeline.DepthStencilState
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology
import net.minecraft.client.renderer.BindGroupLayouts
import net.minecraft.client.renderer.oit.OitStage
import net.minecraft.client.renderer.pipeline.RenderPipelines
import net.minecraft.client.renderer.pipeline.variant.DebugPrimitiveRenderPipelineVariant
import net.minecraft.client.renderer.pipeline.variant.LineRenderPipelineVariant
import net.minecraft.resources.Identifier

/** Keep distinct pipeline identities for IrisCompatibility, including the depth-tested variants. */
object SboRenderPipelines {
    private fun lines(name: String, compare: CompareOp): RenderPipeline {
        val variant = LineRenderPipelineVariant(name, ColorTargetState.DEFAULT, DepthStencilState(compare, false), false)
        return RenderPipelines.lines(RenderPipelines.LinesParameters(variant, null))
    }

    val LINES_THROUGH_WALLS = lines("sbo_lines_through_walls", CompareOp.ALWAYS_PASS)
    val LINES_DEPTH_TESTED = lines("sbo_lines_depth_tested", CompareOp.GREATER_THAN_OR_EQUAL)

    private val depthTested = DebugPrimitiveRenderPipelineVariant("sbo_quads_depth_tested", PrimitiveTopology.QUADS)
    fun depthTestedQuads(stage: OitStage?): RenderPipeline =
        RenderPipelines.debugPrimitive(RenderPipelines.DebugPrimitiveParameters(depthTested, stage))

    val QUADS_DEPTH_TESTED = depthTestedQuads(null)
    val QUADS_THROUGH_WALLS = throughWalls(null)
    private val oitThroughWalls = OitStage.entries.associateWith(::throughWalls)

    fun throughWallQuads(stage: OitStage?): RenderPipeline =
        if (stage == null) QUADS_THROUGH_WALLS else oitThroughWalls.getValue(stage)

    // Vanilla debug primitives always depth-test. Override depth after applying each OIT snippet.
    private fun throughWalls(stage: OitStage?): RenderPipeline {
        val suffix = stage?.let { "_${it.name.lowercase()}" }.orEmpty()
        val builder = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
            .withLocation(Identifier.fromNamespaceAndPath("sbo", "pipeline/quads_through_walls$suffix"))
            .withBindGroupLayout(BindGroupLayouts.PROJECTION)
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withVertexShader("core/position_color")
            .withFragmentShader("core/position_color")
            .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
            .withPrimitiveTopology(PrimitiveTopology.QUADS)
            .withCull(false)
        when (stage) {
            null -> builder.withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT))
            OitStage.DEPTH_BOUNDS -> builder.withSnippet(RenderPipelines.OIT_DEPTH_BOUNDS_SNIPPET)
            OitStage.TRANSMITTANCE -> builder.withSnippet(RenderPipelines.OIT_TRANSMITTANCE_SNIPPET)
            OitStage.ACCUMULATE -> builder.withSnippet(RenderPipelines.OIT_ACCUMULATE_SNIPPET)
        }
        return builder.withDepthStencilState(DepthStencilState(CompareOp.ALWAYS_PASS, false)).build()
    }
}
