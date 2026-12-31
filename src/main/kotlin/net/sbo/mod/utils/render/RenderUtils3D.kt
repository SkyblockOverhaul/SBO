package net.sbo.mod.utils.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.math.Axis
//#if MC < 26.3
import net.fabricmc.fabric.api.client.rendering.v1.SubmitRenderPhases
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents
//#endif
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Camera
import net.minecraft.client.gui.Font
import net.minecraft.client.renderer.SubmitNodeCollector.CustomGeometryRenderer
import net.minecraft.client.renderer.blockentity.BeaconRenderer
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.client.renderer.rendertype.RenderTypes
//#if MC < 26.3
import net.minecraft.client.renderer.feature.TextFeatureRenderer
//#endif
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.util.ARGB
import net.minecraft.util.FormattedCharSequence
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.burrows.OpenBurrowFaces
import net.sbo.mod.utils.math.SboVec
//#if MC < 26.3
import org.joml.Matrix4f
//#endif
import kotlin.math.max
import kotlin.math.sqrt
import net.sbo.mod.settings.categories.Burrows

object RenderUtils3D {
    private const val OPEN_FACE_MIN_ALPHA = 0.8f
    private const val BLOCK_OUTLINE_WIDTH = 2.5f

    //#if MC < 26.3
    private const val UNSET_LIGHT_COORDS = -1
    private var frameTextLightCoords = UNSET_LIGHT_COORDS

    init {
        LevelExtractionEvents.END_EXTRACTION.register { frameTextLightCoords = UNSET_LIGHT_COORDS }
    }
    //#endif

    internal fun renderWaypoint(
        context: LevelRenderContext,
        geometry: WaypointGeometryBatch,
        renderBlock: Boolean,
        primaryLabel: WaypointLabel?,
        secondaryLabel: WaypointLabel?,
        pos: SboVec,
        rgb: Int,
        textAlpha: Float,
        alpha: Float,
        drawLine: Boolean,
        lineWidth: Float,
        renderBeam: Boolean,
        openFaces: List<List<Vec3>>?
    ) {
        val waypointColor = ARGB.color(alpha.coerceIn(0f, 1f), rgb)
        if (openFaces != null) {
            drawOpenFaces(geometry, pos, openFaces, rgb, alpha)
        } else if (renderBlock) {
            drawFilledBox(geometry, pos, waypointColor)
        }

        if (drawLine) {
            drawLineFromCursor(
                geometry,
                pos,
                waypointColor,
                lineWidth
            )
        }

        if (renderBeam) {
            renderBeaconBeam(context, geometry, pos, rgb)
        }

        if (primaryLabel != null) {
            val textColor = ARGB.color(textAlpha.coerceIn(0f, 1f), rgb)
            drawWaypointText(context, pos, geometry.visibility, primaryLabel, secondaryLabel, textColor)
        }
    }

    internal class WaypointGeometryBatch(context: LevelRenderContext) {
        private var burrowView: OpenBurrowFaces.View? = null
        fun openFaces(pos: SboVec): List<List<Vec3>>? {
            val view = burrowView ?: OpenBurrowFaces.View().also { burrowView = it }
            return view.find(pos)
        }

        private val camera = context.getCamera()
        val cameraPos: Vec3 = camera.position()
        val visibility by lazy(LazyThreadSafetyMode.NONE) {
            val state = context.levelState().cameraRenderState
            WaypointRenderer.projection?.let { WaypointVisibility(it, state.viewRotationMatrix, context.poseStack().last().pose(), cameraPos) }
        }
        val forward: Vec3 by lazy(LazyThreadSafetyMode.NONE) {
            Vec3.directionFromRotation(camera.xRot(), camera.yRot())
        }

        private var cachedBeamTime = Float.NaN

        fun beamTime(gameTime: Long): Float {
            if (cachedBeamTime.isNaN()) {
                cachedBeamTime = Math.floorMod(gameTime, 40) + mc.deltaTracker.getGameTimeDeltaPartialTick(true)
            }
            return cachedBeamTime
        }

        private val lines = GeometryRun(context, SboRenderLayers.LINES_THROUGH_WALLS)
        private val fills = GeometryRun(context, SboRenderLayers.QUADS_THROUGH_WALLS)
        private val linesShareFillPhase = SboRenderLayers.LINES_THROUGH_WALLS.hasBlending()

        fun addLine(geometry: WaypointGeometry) {
            // Blended lines share the fill phase on 26.2. Keep layer switches in submission order.
            if (linesShareFillPhase) fills.flush()
            lines.add(geometry)
        }

        fun addFill(geometry: WaypointGeometry) {
            if (linesShareFillPhase) lines.flush()
            fills.add(geometry)
        }

        fun flush() {
            lines.flush()
            fills.flush()
        }
    }

    /** The faces of a box from 0 0 0 to [w] [h] [d]. The fill layer draws both sides. */
    private fun fillBox(pose: PoseStack.Pose, consumer: VertexConsumer, w: Float, h: Float, d: Float, color: Int) {
        fun vertex(x: Float, y: Float, z: Float) {
            consumer.addVertex(pose, x, y, z).setColor(color)
        }

        // Both faces perpendicular to each axis
        for (side in 0..1) {
            val x = side * w
            vertex(x, 0f, 0f)
            vertex(x, h, 0f)
            vertex(x, h, d)
            vertex(x, 0f, d)

            val y = side * h
            vertex(0f, y, 0f)
            vertex(0f, y, d)
            vertex(w, y, d)
            vertex(w, y, 0f)

            val z = side * d
            vertex(0f, 0f, z)
            vertex(w, 0f, z)
            vertex(w, h, z)
            vertex(0f, h, z)
        }
    }

    private fun outlineBox(
        pose: PoseStack.Pose, consumer: VertexConsumer, w: Float, h: Float, d: Float,
        color: Int, outlineWidth: Float, edgePart: Float = 1f,
    ) {
        fun line(x1: Float, y1: Float, z1: Float, x2: Float, y2: Float, z2: Float, nx: Float, ny: Float, nz: Float) {
            consumer.addVertex(pose, x1, y1, z1).setNormal(pose, nx, ny, nz).setColor(color).setLineWidth(outlineWidth)
            consumer.addVertex(pose, x2, y2, z2).setNormal(pose, nx, ny, nz).setColor(color).setLineWidth(outlineWidth)
        }
        fun edge(x1: Float, y1: Float, z1: Float, x2: Float, y2: Float, z2: Float, nx: Float, ny: Float, nz: Float) {
            if (edgePart >= 0.5f) return line(x1, y1, z1, x2, y2, z2, nx, ny, nz)
            val dx = (x2 - x1) * edgePart
            val dy = (y2 - y1) * edgePart
            val dz = (z2 - z1) * edgePart
            line(x1, y1, z1, x1 + dx, y1 + dy, z1 + dz, nx, ny, nz)
            line(x2 - dx, y2 - dy, z2 - dz, x2, y2, z2, nx, ny, nz)
        }
        for (a in 0..1) for (b in 0..1) {
            edge(0f, a * h, b * d, w, a * h, b * d, 1f, 0f, 0f)
            edge(a * w, 0f, b * d, a * w, h, b * d, 0f, 1f, 0f)
            edge(a * w, b * h, 0f, a * w, b * h, d, 0f, 0f, 1f)
        }
    }

    /**
     * Draws a box for an entity that must not be missed.
     * @param context The world render context.
     * @param box The box in the world, usually the hitbox at its interpolated position.
     * @param rgb The RGB color.
     * @param fillAlpha How solid the fill is (0.0 to 1.0), 0 for none.
     * @param outlineWidth The width of the edges, 0 for none.
     * @param edgePart How much of each edge is drawn from either end, 0.5 and more for all of it.
     * @param throughWalls Whether it covers everything in front of it, otherwise only the part you can see is drawn.
     */
    fun drawEntityBox(
        context: LevelRenderContext,
        box: AABB,
        rgb: Int,
        fillAlpha: Float,
        outlineWidth: Float,
        edgePart: Float = 1f,
        throughWalls: Boolean = true,
    ) {
        val quads = if (throughWalls) SboRenderLayers.QUADS_THROUGH_WALLS else SboRenderLayers.QUADS_DEPTH_TESTED
        val lines = if (throughWalls) SboRenderLayers.LINES_THROUGH_WALLS else SboRenderLayers.LINES_DEPTH_TESTED
        val camera = context.getCamera().position()
        val w = box.xsize.toFloat()
        val h = box.ysize.toFloat()
        val d = box.zsize.toFloat()
        context.pushPop {
            translate(box.minX - camera.x, box.minY - camera.y, box.minZ - camera.z)
            if (fillAlpha > 0f) context.submitNodeCollector().submitCustomGeometry(this, quads) { pose, consumer ->
                fillBox(pose, consumer, w, h, d, ARGB.color(fillAlpha, rgb))
            }
            if (outlineWidth > 0f) context.submitNodeCollector().submitCustomGeometry(this, lines) { pose, consumer ->
                outlineBox(pose, consumer, w, h, d, ARGB.opaque(rgb), outlineWidth, edgePart)
            }
        }
    }

    /** Draws a line from the crosshair to [target], also when that is behind the player. See [drawLine]. */
    fun drawLineFromCrosshair(context: LevelRenderContext, target: Vec3, color: Int, lineWidth: Float) {
        // Any point straight ahead lands on the crosshair and gives the same line on screen. A far one makes a line to
        // a target behind the player reach the screen edge: from 1 block ahead it passes so close to the camera that
        // [drawLine] cuts it off in the middle of the screen.
        val geometry = WaypointGeometryBatch(context)
        val start = geometry.cameraPos.add(geometry.forward.scale(CURSOR_LINE_START_DISTANCE))
        drawLine(geometry, start, target, color, lineWidth)
        geometry.flush()
    }

    private class GeometryRun(private val context: LevelRenderContext, private val layer: RenderType) {
        private var first: WaypointGeometry? = null
        private var remaining: ArrayList<WaypointGeometry>? = null

        fun add(geometry: WaypointGeometry) {
            if (first == null) {
                first = geometry
            } else {
                val entries = remaining ?: ArrayList<WaypointGeometry>().also { remaining = it }
                entries.add(geometry)
            }
        }

        fun flush() {
            val first = first ?: return
            val remaining = remaining
            val renderer = if (remaining == null) {
                first
            } else {
                CustomGeometryRenderer { pose, consumer ->
                    val blockPose = PoseStack.Pose()
                    first.emit(pose, blockPose, consumer)
                    for (entry in remaining) entry.emit(pose, blockPose, consumer)
                }
            }
            context.submitNodeCollector().submitCustomGeometry(context.poseStack(), layer, renderer)
            this.first = null
            this.remaining = null
        }
    }

    internal interface WaypointGeometry : CustomGeometryRenderer {
        override fun render(pose: PoseStack.Pose, consumer: VertexConsumer) {
            emit(pose, pose, consumer)
        }

        fun emit(pose: PoseStack.Pose, blockPose: PoseStack.Pose, consumer: VertexConsumer)
    }

    private fun drawFilledBox(geometry: WaypointGeometryBatch, pos: SboVec, color: Int) {
        if (ARGB.alpha(color) == 0) return
        geometry.addFill(BoxGeometry(pos.toBlockPos(), geometry.cameraPos, color, outline = false))
    }

    private fun drawOpenFaces(
        geometry: WaypointGeometryBatch,
        pos: SboVec,
        openFaces: List<List<Vec3>>,
        rgb: Int,
        alpha: Float,
    ) {
        geometry.addLine(BoxGeometry(pos.toBlockPos(), geometry.cameraPos, ARGB.opaque(rgb), outline = true))
        if (openFaces.isNotEmpty()) {
            val fillColor = ARGB.color(alpha.coerceIn(OPEN_FACE_MIN_ALPHA, 1f), rgb)
            geometry.addFill(OpenFaceGeometry(openFaces, geometry.cameraPos, fillColor))
        }
    }

    internal fun drawOutline(context: LevelRenderContext, box: AABB, color: Int) {
        val outline = BoxGeometry(box, context.getCamera().position(), ARGB.opaque(color))
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(), RenderTypes.lines(), outline)
    }

    private class BoxGeometry(
        private val x: Float, private val y: Float, private val z: Float,
        private val color: Int, private val outline: Boolean,
        private val width: Float = 1f, private val height: Float = 1f, private val depth: Float = 1f
    ) : WaypointGeometry {
        constructor(pos: BlockPos, camera: Vec3, color: Int, outline: Boolean) : this(
            (pos.x - camera.x).toFloat(), (pos.y - camera.y).toFloat(), (pos.z - camera.z).toFloat(), color, outline
        )

        constructor(box: AABB, camera: Vec3, color: Int) : this(
            (box.minX - camera.x).toFloat(), (box.minY - camera.y).toFloat(), (box.minZ - camera.z).toFloat(),
            color, true, box.xsize.toFloat(), box.ysize.toFloat(), box.zsize.toFloat()
        )

        override fun render(pose: PoseStack.Pose, consumer: VertexConsumer) {
            emit(pose, PoseStack.Pose(), consumer)
        }

        override fun emit(pose: PoseStack.Pose, blockPose: PoseStack.Pose, consumer: VertexConsumer) {
            blockPose.set(pose)
            blockPose.translate(x, y, z)
            if (outline) {
                outlineBox(blockPose, consumer, width, height, depth, color, BLOCK_OUTLINE_WIDTH)
            } else {
                fillBox(blockPose, consumer, width, height, depth, color)
            }
        }
    }

    private class OpenFaceGeometry(
        private val openFaces: List<List<Vec3>>,
        private val camera: Vec3,
        private val color: Int,
    ) : WaypointGeometry {
        override fun emit(pose: PoseStack.Pose, blockPose: PoseStack.Pose, consumer: VertexConsumer) {
            fun vertex(point: Vec3) {
                consumer.addVertex(
                    pose,
                    (point.x - camera.x).toFloat(),
                    (point.y - camera.y).toFloat(),
                    (point.z - camera.z).toFloat(),
                ).setColor(color)
            }

            // Emit a fan of quads, repeating the last vertex for a trailing triangle.
            for (part in openFaces) {
                for (i in 1 until part.size - 1 step 2) {
                    vertex(part[0])
                    vertex(part[i])
                    vertex(part[i + 1])
                    vertex(part[minOf(i + 2, part.size - 1)])
                }
            }
        }
    }

    private fun drawWaypointText(
        context: LevelRenderContext,
        pos: SboVec,
        visibility: WaypointVisibility?,
        primaryLabel: WaypointLabel,
        secondaryLabel: WaypointLabel?,
        color: Int,
    ) {
        context.pushPop {
            val camera = context.getCamera()
            val cameraPos = camera.position()
            val cameraYaw = camera.yRot()
            val cameraPitch = camera.xRot()
            val dx = pos.x + 0.5 - cameraPos.x
            val dz = pos.z + 0.5 - cameraPos.z
            val lookAlike = Burrows.lookAlike
            val textScale = Burrows.waypointTextScale
            val shadow = Burrows.waypointTextShadow
            val primaryScale: Double
            val secondaryScale: Double
            if (lookAlike) {
                val player = mc.player!!
                val cameraEyeY = cameraPos.y + player.getEyeHeight(player.pose)
                val y = pos.y + 1.0
                val dy = y - cameraEyeY
                val distance = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(5.0)
                val renderDistance = distance.coerceAtMost(50.0)
                val compression = renderDistance / distance
                primaryScale = renderDistance * (1.5 * textScale / 12.0) * 0.05
                secondaryScale = renderDistance * (1.7 * textScale / 12.0) * 0.05
                translate(
                    cameraPos.x + dx * compression - cameraPos.x,
                    cameraEyeY + (y + 20.0 * distance / 300.0 - cameraEyeY) * compression - cameraPos.y,
                    cameraPos.z + dz * compression - cameraPos.z,
                )
            } else {
                // Scale from the block center, but clamp the position from the label anchor.
                val centerY = pos.y + 0.5 - cameraPos.y
                val dy = pos.y + 1.5 - cameraPos.y
                val distance = sqrt(dx * dx + centerY * centerY + dz * dz)
                val maxDistance = (mc.options.renderDistance().get() * 16.0 - 4.0).coerceAtLeast(5.0)
                primaryScale = max(minOf(distance, maxDistance), 2.5) * (textScale / 100.0)
                secondaryScale = primaryScale
                val textDistance = sqrt(dx * dx + dy * dy + dz * dz)
                if (textDistance > maxDistance) {
                    // Keep the world-space round trip for identical rounding far from the origin.
                    val compression = maxDistance / textDistance
                    translate(
                        cameraPos.x + dx * compression - cameraPos.x,
                        cameraPos.y + dy * compression - cameraPos.y,
                        cameraPos.z + dz * compression - cameraPos.z,
                    )
                } else {
                    translate(dx, dy, dz)
                }
            }

            mulPose(Axis.YP.rotationDegrees(-cameraYaw))
            mulPose(Axis.XP.rotationDegrees(cameraPitch))

            if (secondaryLabel != null) pushPose()
            val primary = primaryScale.toFloat()
            scale(-primary, -primary, primary)
            if (visibility?.text(last().pose()) { primaryLabel.bounds(shadow) } != false) {
                submitText(context, primaryLabel.offset, 0f, primaryLabel.sequence, color, shadow)
            }

            if (secondaryLabel != null) {
                popPose()
                if (lookAlike) translate(0.0, -10.0 * secondaryScale, 0.0)
                val secondary = secondaryScale.toFloat()
                scale(-secondary, -secondary, secondary)
                if (visibility?.text(last().pose()) { secondaryLabel.bounds(shadow) } != false) {
                    submitText(context, secondaryLabel.offset, 0f, secondaryLabel.sequence, color, shadow)
                }
            }
        }
    }

    /**
     * Draws a camera-facing label like a vanilla name tag.
     * It keeps the vanilla name tag size up close and grows with distance so it stays readable.
     * @param context The world render context.
     * @param pos The exact world position of the label's bottom edge, usually an interpolated entity position.
     * @param text The text to draw, colors and styles come from the component.
     * @param linesUp How many text lines above [pos] the label is drawn, so it can stack on top of an existing name tag.
     * @param displayMode Controls depth testing. Defaults to rendering through walls.
     */
    fun drawLabel(
        context: LevelRenderContext,
        pos: Vec3,
        text: Component,
        linesUp: Int = 0,
        displayMode: Font.DisplayMode = Font.DisplayMode.SEE_THROUGH,
    ) {
        val visualOrderText = text.visualOrderText
        drawLabel(context, pos, visualOrderText, mc.font.width(visualOrderText), linesUp, displayMode)
    }

    fun drawLabel(
        context: LevelRenderContext,
        pos: Vec3,
        visualOrderText: FormattedCharSequence,
        textWidth: Int,
        linesUp: Int = 0,
        displayMode: Font.DisplayMode = Font.DisplayMode.SEE_THROUGH,
    ) {
        context.pushPop {
            val camera = context.getCamera()
            val cameraPos = camera.position()
            val growth = (cameraPos.distanceTo(pos) / LABEL_VANILLA_SIZE_DISTANCE).coerceIn(1.0, LABEL_MAX_GROWTH)
            val labelScale = (VANILLA_NAME_TAG_SCALE * growth).toFloat()

            // Variable names must match the 26.3 replacements in build.gradle
            val cameraYaw = camera.yRot()
            val cameraPitch = camera.xRot()

            translate(pos.x - cameraPos.x, pos.y - cameraPos.y, pos.z - cameraPos.z)
            mulPose(Axis.YP.rotationDegrees(-cameraYaw))
            mulPose(Axis.XP.rotationDegrees(cameraPitch))
            scale(-labelScale, -labelScale, labelScale)

            val yOffset = -(mc.font.lineHeight * (linesUp + 1) + linesUp).toFloat()
            submitText(context, -textWidth / 2f, yOffset, visualOrderText, -1, true, displayMode)
        }
    }

    /** Lines are cut this far in front of the camera, a bit past the near plane (0.05). See [drawLine]. */
    private const val LINE_NEAR_PLANE = 0.1
    /** How far in front of the camera the line from the crosshair starts, see [drawLineFromCursor]. */
    private const val CURSOR_LINE_START_DISTANCE = 32.0
    private const val VANILLA_NAME_TAG_SCALE = 0.025
    private const val LABEL_VANILLA_SIZE_DISTANCE = 16.0
    private const val LABEL_MAX_GROWTH = 5.0

    /**
     * Submits already transformed text with the current pose of [context]'s pose stack.
     */
    private fun submitText(
        context: LevelRenderContext,
        xOffset: Float,
        yOffset: Float,
        visualOrderText: FormattedCharSequence,
        color: Int,
        shadow: Boolean,
        displayMode: Font.DisplayMode = Font.DisplayMode.SEE_THROUGH,
    ) {
        // An outline would override SEE_THROUGH with a depth-tested render layer.
        val outlineColor = 0
        val backgroundColor = 0

        val packedLightCoords = if (displayMode == Font.DisplayMode.SEE_THROUGH) {
            // The see-through text shader skips lightmap sampling.
            LightCoordsUtil.FULL_BRIGHT
        } else {
            //#if MC > 26.2
            //$$ context.levelState().playerRenderState.avatarRenderState?.lightCoords ?: LightCoordsUtil.FULL_BRIGHT
            //#else
            if (frameTextLightCoords == UNSET_LIGHT_COORDS) {
                val player = mc.player
                frameTextLightCoords = if (player != null) {
                    mc.entityRenderDispatcher.getPackedLightCoords(player, mc.deltaTracker.getGameTimeDeltaPartialTick(true))
                } else {
                    LightCoordsUtil.FULL_BRIGHT
                }
            }
            frameTextLightCoords
            //#endif
        }

        //#if MC > 26.2
        //$$ context.submitNodeCollector().submitText(context.poseStack(), xOffset, yOffset, visualOrderText, shadow, displayMode, packedLightCoords, color, backgroundColor, outlineColor)
        //#else
        // On 26.2, defer until after terrain as a workaround for https://mojira.dev/MC-298659.
        // Adapted from https://github.com/hannibal002/SkyHanni/pull/6458
        context.submitNodeCollector().submitCustom(
            SubmitRenderPhases.AFTER_TERRAIN,
            TextFeatureRenderer.Submit(
                Matrix4f(context.poseStack().last().pose()),
                xOffset,
                yOffset,
                visualOrderText,
                shadow,
                displayMode,
                packedLightCoords,
                color,
                backgroundColor,
                outlineColor,
            ),
        )
        //#endif
    }

    private fun drawLineFromCursor(
        geometry: WaypointGeometryBatch,
        target: SboVec,
        color: Int,
        lineWidth: Float,
    ) {
        // A point straight ahead lands on the crosshair. Starting farther away lets a line to a target
        // behind the camera reach the screen edge before the near plane cuts it off.
        val startPos = geometry.cameraPos.add(geometry.forward.scale(CURSOR_LINE_START_DISTANCE))
        val endPos = target.center().toVec3d().add(0.0, 0.5, 0.0)
        drawLine(geometry, startPos, endPos, color, lineWidth)
    }

    /** Queues a world-space line, clipping the portion behind the camera's near plane. */
    internal fun drawLine(
        geometry: WaypointGeometryBatch,
        startPos: Vec3,
        endPos: Vec3,
        color: Int,
        lineWidth: Float,
    ) {
        val cameraPos = geometry.cameraPos
        val forward = geometry.forward
        // Made camera relative in doubles: world coordinates as floats lose precision far from 0 0.
        var start = startPos.subtract(cameraPos)
        var end = endPos.subtract(cameraPos)

        // The lines shader widens a line on screen from its projected end points. An end point behind the camera
        // projects to a flipped, meaningless spot, which made the line wobble whenever its target was behind the
        // player. Cut the line at a plane just in front of the camera, the part behind it is not visible anyway.
        val startDepth = start.dot(forward)
        val endDepth = end.dot(forward)
        if (startDepth < LINE_NEAR_PLANE && endDepth < LINE_NEAR_PLANE) return
        if (startDepth < LINE_NEAR_PLANE) {
            start = start.lerp(end, (LINE_NEAR_PLANE - startDepth) / (endDepth - startDepth))
        } else if (endDepth < LINE_NEAR_PLANE) {
            end = end.lerp(start, (LINE_NEAR_PLANE - endDepth) / (startDepth - endDepth))
        }

        // The lines shader uses the normal as the line direction: it projects position + normal to get the direction
        // on screen and widens the line sideways from it. Any other normal makes the line wobble with the view angle.
        // Only its axis matters, so it points away from the camera: position + normal then never lands behind it.
        var dir = end.subtract(start).normalize()
        if (dir.dot(forward) < 0) dir = dir.reverse()
        geometry.addLine(LineGeometry(start, end, dir, color, lineWidth))
    }

    private class LineGeometry(
        private val start: Vec3,
        private val end: Vec3,
        private val direction: Vec3,
        private val color: Int,
        private val width: Float,
    ) : WaypointGeometry {
        override fun emit(pose: PoseStack.Pose, blockPose: PoseStack.Pose, consumer: VertexConsumer) {
            fun vertex(point: Vec3) {
                consumer.addVertex(pose, point.x.toFloat(), point.y.toFloat(), point.z.toFloat())
                    .setNormal(pose, direction.x.toFloat(), direction.y.toFloat(), direction.z.toFloat())
                    .setColor(color)
                    .setLineWidth(width)
            }
            vertex(start)
            vertex(end)
        }
    }

    /**
     * Renders a beacon beam at the given location.
     * @param ctx The world render context.
     * @param vec The position in the world where the beacon beam should be rendered.
     * @param rgb The packed RGB color of the beam.
     */
    private fun renderBeaconBeam(
        ctx: LevelRenderContext,
        geometry: WaypointGeometryBatch,
        vec: SboVec,
        rgb: Int
    ) {
        val player = mc.player ?: return
        val hideDistance = Burrows.beamDistance.toDouble()
        if (hideDistance > 0.0) {
            val dx = vec.x + 0.5 - player.x
            val dy = vec.y + 0.5 - player.y
            val dz = vec.z + 0.5 - player.z
            val distanceSq = dx * dx + dy * dy + dz * dz
            // Only nearby candidates need the original sqrt rounding at the hide boundary.
            if (distanceSq < hideDistance * hideDistance && sqrt(distanceSq) < hideDistance) return
        }

        val world = mc.level ?: return
        val cam = geometry.cameraPos

        ctx.pushPop {
            translate(vec.x - cam.x, vec.y + 1.0 - cam.y, vec.z - cam.z)

            if (PlainBeam.isNeeded) {
                PlainBeam.submit(ctx.poseStack(), ctx.submitNodeCollector(), rgb)
                return@pushPop
            }

            BeaconRenderer.submitBeaconBeam(
                ctx.poseStack(),
                ctx.submitNodeCollector(),
                BeaconRenderer.BEAM_LOCATION,
                1.0f,
                geometry.beamTime(world.gameTime),
                0,
                WaypointVisibility.BEAM_HEIGHT,
                ARGB.opaque(rgb),
                0.2f,
                0.25f
            )
        }
    }

    private fun LevelRenderContext.getCamera(): Camera = gameRenderer().mainCamera()

    private inline fun LevelRenderContext.pushPop(function: PoseStack.() -> Unit) {
        val matrix = poseStack()
        matrix.pushPop(function)
    }

    private inline fun PoseStack.pushPop(function: PoseStack.() -> Unit) {
        this.pushPose()
        function()
        this.popPose()
    }
}
