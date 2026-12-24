package net.sbo.mod.utils.render

import net.minecraft.client.gui.navigation.ScreenRectangle
import net.minecraft.network.chat.Component
import net.minecraft.util.FormattedCharSequence
import net.minecraft.world.phys.Vec3
import net.sbo.mod.SBO.mc
import net.sbo.mod.utils.math.SboVec
import org.joml.Matrix4f
import kotlin.math.floor

/** Camera-relative geometry. Use the render projection even when the terrain culling camera is frozen. */
internal class WaypointVisibility(projection: Matrix4f, view: Matrix4f, pose: Matrix4f, private val camera: Vec3) {
    // Only reject outside the screen sides. Leave depth clipping to the GPU to avoid
    // cancellation at the far plane and support both projection depth conventions.
    private val clip = Matrix4f(projection).mul(view).m02(0f).m12(0f).m22(0f).m32(0f)
    private val world = Matrix4f(clip).mul(pose)
    private val label = Matrix4f()

    fun block(pos: SboVec): Boolean {
        val x = (floor(pos.x) - camera.x).toFloat()
        val y = (floor(pos.y) - camera.y).toFloat()
        val z = (floor(pos.z) - camera.z).toFloat()
        return world.testAab(x - .01f, y - .01f, z - .01f, x + 1.01f, y + 1.01f, z + 1.01f)
    }

    fun beam(pos: SboVec): Boolean {
        val x = (pos.x - camera.x).toFloat()
        val y = (pos.y + 1.0 - camera.y).toFloat()
        val z = (pos.z - camera.z).toFloat()
        return world.testAab(x, y - .01f, z, x + 1f, y + BEAM_HEIGHT + .01f, z + 1f)
    }

    inline fun text(pose: Matrix4f, measure: () -> ScreenRectangle?): Boolean {
        clip.mul(pose, label)
        if (label.testPoint(0f, 0f, 0f)) return true
        val bounds = measure() ?: return true
        return label.testAab(
            bounds.left() - 2f, bounds.top() - 2f, -1f,
            bounds.right() + 2f, bounds.bottom() + 2f, 1f
        )
    }

    companion object {
        const val BEAM_HEIGHT = 320
    }
}

/** Font advances alone don't bound glyphs in resource packs. Measure ink only for off-screen anchors. */
internal class WaypointLabel {
    var sequence = FormattedCharSequence.EMPTY
        private set
    var offset = 0f
        private set
    private var measured = false
    private var measuredShadow = false
    private var ink: ScreenRectangle? = null

    fun update(text: String) {
        sequence = Component.nullToEmpty(text).visualOrderText
        offset = -mc.font.width(sequence) / 2f
        measured = false
    }

    fun bounds(shadow: Boolean): ScreenRectangle? {
        if (!measured || shadow != measuredShadow) {
            // Random glyphs can change their ink bounds every frame.
            ink = if (sequence.accept { _, style, _ -> !style.isObfuscated }) {
                mc.font.prepareText(sequence, offset, 0f, -1, shadow, false, 0).bounds()
            } else null
            measuredShadow = shadow
            measured = true
        }
        return ink
    }
}
