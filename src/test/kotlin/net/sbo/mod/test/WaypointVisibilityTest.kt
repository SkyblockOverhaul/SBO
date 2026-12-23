package net.sbo.mod.test

import net.minecraft.client.gui.navigation.ScreenRectangle
import net.minecraft.world.phys.Vec3
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.render.WaypointVisibility
import org.joml.Matrix4f
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WaypointVisibilityTest {
    private val projection = Matrix4f().perspective(Math.toRadians(90.0).toFloat(), 1f, .05f, 500f)

    @Test
    fun beamCanEnterViewAboveAnInvisibleBlock() {
        val visibility = WaypointVisibility(projection, Matrix4f(), Matrix4f(), Vec3.ZERO)
        val below = SboVec(0.0, -100.0, -10.0)
        assertFalse(visibility.block(below))
        assertTrue(visibility.beam(below))
        assertFalse(visibility.beam(SboVec(0.0, -350.0, -10.0)))
        assertFalse(visibility.beam(SboVec(0.0, 0.0, 10.0)))
    }

    @Test
    fun blockEdgesUseFlooredPositionAndCameraOffset() {
        val visibility = WaypointVisibility(projection, Matrix4f(), Matrix4f(), Vec3(.5, 0.0, 0.0))
        assertTrue(visibility.block(SboVec(10.9, 0.0, -9.1)))
        assertFalse(visibility.block(SboVec(11.0, 0.0, -9.1)))
        assertTrue(visibility.block(SboVec(-9.9, 0.0, -9.1)))
        assertFalse(visibility.block(SboVec(-11.0, 0.0, -9.1)))
    }

    @Test
    fun labelUsesTransformedGlyphBoundsAtAllFourEdges() {
        val visibility = WaypointVisibility(projection, Matrix4f(), Matrix4f(), Vec3.ZERO)
        val ink = ScreenRectangle(-40, 0, 80, 10)
        fun visible(x: Float, y: Float) = visibility.text(
            Matrix4f().translation(x, y, -10f).scale(-.1f, -.1f, .1f)
        ) { ink }

        assertTrue(visible(-13.9f, 0f))
        assertTrue(visible(13.9f, 0f))
        assertTrue(visible(0f, 10.9f))
        assertTrue(visible(0f, -10f))
        assertFalse(visible(15f, 0f))
        assertFalse(visible(0f, -11f))
        assertTrue(visibility.text(Matrix4f().translation(0f, 0f, -10f)) { error("visible anchor") })
        assertTrue(visibility.text(Matrix4f().translation(20f, 0f, -10f)) { null })
    }
}
