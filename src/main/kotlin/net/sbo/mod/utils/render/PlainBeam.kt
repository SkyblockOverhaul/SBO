package net.sbo.mod.utils.render

import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.util.ARGB

/**
 * A beacon beam without texture for Mesa's zink driver (OpenGL on Vulkan). There, filled boxes and sometimes text are not
 * visible in a frame with a vanilla beam, seen with Mesa 26.2.7.
 */
internal object PlainBeam {
    private const val HEIGHT = WaypointVisibility.BEAM_HEIGHT * 1f
    private const val CORE_RADIUS = 0.15f
    private const val GLOW_RADIUS = 0.25f
    private const val GLOW_ALPHA = 32

    val isNeeded: Boolean by lazy { RenderSystem.getDevice().deviceInfo.name().startsWith("zink") }

    fun submit(poseStack: PoseStack, collector: SubmitNodeCollector, rgb: Int) {
        collector.submitCustomGeometry(poseStack, RenderTypes.debugQuads()) { pose, consumer ->
            fun column(radius: Float, color: Int) {
                val min = 0.5f - radius
                val max = 0.5f + radius
                fun side(x1: Float, z1: Float, x2: Float, z2: Float) {
                    consumer.addVertex(pose, x1, HEIGHT, z1).setColor(color)
                    consumer.addVertex(pose, x1, 0f, z1).setColor(color)
                    consumer.addVertex(pose, x2, 0f, z2).setColor(color)
                    consumer.addVertex(pose, x2, HEIGHT, z2).setColor(color)
                }
                side(min, min, max, min)
                side(max, min, max, max)
                side(max, max, min, max)
                side(min, max, min, min)
            }
            column(CORE_RADIUS, ARGB.opaque(rgb))
            column(GLOW_RADIUS, ARGB.color(GLOW_ALPHA, rgb))
        }
    }
}
