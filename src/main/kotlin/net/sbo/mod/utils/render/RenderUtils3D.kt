package net.sbo.mod.utils.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.math.Axis
//#if MC < 26.3
import net.fabricmc.fabric.api.client.rendering.v1.SubmitRenderPhases
//#endif
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Camera
import net.minecraft.client.gui.Font
import net.minecraft.client.renderer.blockentity.BeaconRenderer
//#if MC < 26.3
import net.minecraft.client.renderer.feature.TextFeatureRenderer
//#endif
import net.minecraft.network.chat.Component
import net.minecraft.util.ARGB
import net.minecraft.util.FormattedCharSequence
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.Shapes
import net.sbo.mod.SBO.mc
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

    fun renderWaypoint(
        context: LevelRenderContext,
        renderText: Boolean,
        textWidth: Int,
        visualOrderText: FormattedCharSequence,
        secondaryTextWidth: Int,
        secondaryVisualOrderText: FormattedCharSequence?,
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
            drawOpenFaces(context, pos, openFaces, rgb, alpha)
        } else {
            drawFilledBox(context, pos, waypointColor)
        }

        if (drawLine) {
            drawLineFromCursor(
                context,
                pos,
                waypointColor,
                lineWidth
            )
        }

        if (renderBeam) {
            renderBeaconBeam(context, pos, rgb)
        }

        if (renderText) {
            val textColor = ARGB.color(textAlpha.coerceIn(0f, 1f), rgb)
            drawString(
                context,
                pos,
                if (Burrows.lookAlike) 1.0 else 1.5,
                0.0,
                textWidth,
                visualOrderText,
                textColor,
                Burrows.waypointTextShadow,
                if (Burrows.lookAlike) 1.5 * Burrows.waypointTextScale / 12.0 else Burrows.waypointTextScale / 100.0
            )

            if (secondaryVisualOrderText != null) {
                drawString(
                    context,
                    pos,
                    if (Burrows.lookAlike) 1.0 else 11.5,
                    if (Burrows.lookAlike) 10.0 else 0.0,
                    secondaryTextWidth,
                    secondaryVisualOrderText,
                    textColor,
                    Burrows.waypointTextShadow,
                    if (Burrows.lookAlike) 1.7 * Burrows.waypointTextScale / 12.0 else Burrows.waypointTextScale / 100.0
                )
            }
        }
    }

    /**
     * Draws a filled box at the specified world coordinates.
     * @param context The world render context.
     * @param pos The position in the world where the box should be drawn.
     * @param color The packed ARGB color of the box.
     */
    private fun drawFilledBox(
        context: LevelRenderContext,
        pos: SboVec,
        color: Int
    ) {
        if (ARGB.alpha(color) == 0) return

        val blockPos = pos.toBlockPos()
        val camera = context.getCamera().position()
        context.pushPop {
            translate(blockPos.x - camera.x, blockPos.y - camera.y, blockPos.z - camera.z)
            context.submitNodeCollector().submitCustomGeometry(this, SboRenderLayers.QUADS_THROUGH_WALLS) { pose, consumer ->
                fillBox(pose, consumer, 1f, 1f, 1f, color)
            }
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
                val color = ARGB.opaque(rgb)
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
        }
    }

    /** Draws a line from the crosshair to [target], also when that is behind the player. See [drawLine]. */
    fun drawLineFromCrosshair(context: LevelRenderContext, target: Vec3, color: Int, lineWidth: Float) {
        val camera = context.getCamera()

        // Any point straight ahead lands on the crosshair and gives the same line on screen. A far one makes a line to
        // a target behind the player reach the screen edge: from 1 block ahead it passes so close to the camera that
        // [drawLine] cuts it off in the middle of the screen.
        val start = camera.position().add(Vec3.directionFromRotation(camera.xRot(), camera.yRot()).scale(CURSOR_LINE_START_DISTANCE))
        drawLine(context, start, target, color, lineWidth)
    }

    /**
     * Draws the outline of the block at the specified world coordinates and fills only the given parts of its faces.
     * @param context The world render context.
     * @param pos The position in the world of the block.
     * @param openFaces The parts to fill, each one the corners of a convex shape.
     * @param rgb The RGB color.
     * @param alpha The alpha value for transparency (0.0 to 1.0), raised so small parts stay easy to see.
     */
    private fun drawOpenFaces(
        context: LevelRenderContext,
        pos: SboVec,
        openFaces: List<List<Vec3>>,
        rgb: Int,
        alpha: Float,
    ) {
        val blockPos = pos.toBlockPos()
        val camera = context.getCamera().position()
        val outlineColor = ARGB.opaque(rgb)
        context.pushPop {
            translate(blockPos.x - camera.x, blockPos.y - camera.y, blockPos.z - camera.z)
            context.submitNodeCollector().submitCustomGeometry(this, SboRenderLayers.LINES_THROUGH_WALLS) { pose, consumer ->
                Shapes.block().forAllEdges { x1, y1, z1, x2, y2, z2 ->
                    val nx = (x2 - x1).toFloat()
                    val ny = (y2 - y1).toFloat()
                    val nz = (z2 - z1).toFloat()
                    consumer.addVertex(pose, x1.toFloat(), y1.toFloat(), z1.toFloat())
                        .setNormal(pose, nx, ny, nz)
                        .setColor(outlineColor)
                        .setLineWidth(BLOCK_OUTLINE_WIDTH)
                    consumer.addVertex(pose, x2.toFloat(), y2.toFloat(), z2.toFloat())
                        .setNormal(pose, nx, ny, nz)
                        .setColor(outlineColor)
                        .setLineWidth(BLOCK_OUTLINE_WIDTH)
                }
            }
        }

        if (openFaces.isEmpty()) return
        val fillColor = ARGB.color(alpha.coerceIn(OPEN_FACE_MIN_ALPHA, 1f), rgb)
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(), SboRenderLayers.QUADS_THROUGH_WALLS) { pose, consumer ->
            fun vertex(point: Vec3) {
                consumer.addVertex(
                    pose,
                    (point.x - camera.x).toFloat(),
                    (point.y - camera.y).toFloat(),
                    (point.z - camera.z).toFloat()
                ).setColor(fillColor)
            }

            for (part in openFaces) {
                // Emit a fan of quads, repeating the last vertex for a trailing triangle.
                for (i in 1 until part.size - 1 step 2) {
                    vertex(part[0])
                    vertex(part[i])
                    vertex(part[i + 1])
                    vertex(part[minOf(i + 2, part.size - 1)])
                }
            }
        }
    }

    /**
     * Draws a string in the 3D world that always faces the player.
     * @param context The render context used for transformations.
     * @param pos The position in the world where the text should be drawn.
     * @param worldYOffset The vertical offset of the text in world space.
     * @param screenYOffset The vertical offset of the text in screen space, used when [Burrows.lookAlike] is enabled.
     * @param textWidth The width of the text in pixels, used to center it horizontally.
     * @param visualOrderText The text in visual order for rendering.
     * @param color The color of the text in ARGB format.
     * @param shadow Whether to draw the text with a shadow.
     * @param scale The scale of the text.
     */
    private fun drawString(
        context: LevelRenderContext,
        pos: SboVec,
        worldYOffset: Double,
        screenYOffset: Double,
        textWidth: Int,
        visualOrderText: FormattedCharSequence,
        color: Int,
        shadow: Boolean,
        scale: Double
    ) {
        context.pushPop {
            val camera = context.getCamera()
            val cameraPos = camera.position()
            val cameraYaw = camera.yRot()
            val cameraPitch = camera.xRot()

            val textWorldPos = Vec3(pos.x + 0.5, pos.y + 0.5, pos.z + 0.5)
            val distance = cameraPos.distanceTo(textWorldPos)

            val player = mc.player!!
            val eyeHeight = player.getEyeHeight(player.pose)

            val x = pos.x + 0.5
            val y = pos.y + worldYOffset
            val z = pos.z + 0.5

            val dX = x - cameraPos.x
            val dY = y - (cameraPos.y + eyeHeight)
            val dZ = z - cameraPos.z

            val distToPlayer = sqrt(dX * dX + dY * dY + dZ * dZ).coerceAtLeast(5.0)
            val distRender = distToPlayer.coerceAtMost(50.0)
            val maxTextDistance = (mc.options.renderDistance().get() * 16.0 - 4.0).coerceAtLeast(5.0)
            val textPos = Vec3(pos.x + 0.5, pos.y + 1.5, pos.z + 0.5)
            val textOffset = textPos.subtract(cameraPos)
            val textDistance = textOffset.length()
            val effectiveDistance = minOf(distance, maxTextDistance)

            val dynamicScale = if (Burrows.lookAlike) {
                distRender * scale * 0.05
            } else {
                max(effectiveDistance, 2.5) * scale
            }

            val renderPos = if (Burrows.lookAlike) {
                val compression = distRender / distToPlayer

                Vec3(
                    cameraPos.x + dX * compression,
                    cameraPos.y + eyeHeight + (y + 20.0 * distToPlayer / 300.0 - (cameraPos.y + eyeHeight)) * compression,
                    cameraPos.z + dZ * compression
                )
            } else {
                if (textDistance > maxTextDistance) {
                    cameraPos.add(textOffset.scale(maxTextDistance / textDistance))
                } else {
                    textPos
                }
            }

            translate(renderPos.x - cameraPos.x, renderPos.y - cameraPos.y, renderPos.z - cameraPos.z)

            mulPose(Axis.YP.rotationDegrees(-cameraYaw))
            mulPose(Axis.XP.rotationDegrees(cameraPitch))

            if (Burrows.lookAlike) translate(0.0, -screenYOffset * dynamicScale, 0.0)

            scale(-dynamicScale.toFloat(), -dynamicScale.toFloat(), dynamicScale.toFloat())

            val xOffset = -textWidth / 2f
            val yOffset = 0f

            submitText(context, xOffset, yOffset, visualOrderText, color, shadow)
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

            val visualOrderText = text.visualOrderText
            val yOffset = -(mc.font.lineHeight * (linesUp + 1) + linesUp).toFloat()
            submitText(context, -mc.font.width(visualOrderText) / 2f, yOffset, visualOrderText, -1, true, displayMode)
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

        val packedLightCoords = mc.entityRenderDispatcher.getPackedLightCoords(mc.player!!, mc.deltaTracker.getGameTimeDeltaPartialTick(true))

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

    /**
     * Draws a line from the player's eyes to a target point in the world.
     * @param context The world render context.
     * @param target The target position in the world.
     * @param color The packed ARGB color of the line.
     * @param lineWidth The width of the line.
     */
    private fun drawLineFromCursor(
        context: LevelRenderContext,
        target: SboVec,
        color: Int,
        lineWidth: Float
    ) {
        val endPos = target.center()
            .toVec3d()
            .add(0.0, 0.5, 0.0)

        drawLineFromCrosshair(context, endPos, color, lineWidth)
    }

    /**
     * Draws a line from a start point to a target point in the world. The part behind the camera is cut off.
     * @param context The world render context.
     * @param startPos The start position in the world.
     * @param endPos The end position in the world.
     * @param color The packed ARGB color of the line.
     * @param lineWidth The width of the line.
     */
    fun drawLine(
        context: LevelRenderContext,
        startPos: Vec3,
        endPos: Vec3,
        color: Int,
        lineWidth: Float
    ) {
        val camera = context.getCamera()

        // Made camera relative in doubles: world coordinates as floats lose precision far from 0 0.
        var start = startPos.subtract(camera.position())
        var end = endPos.subtract(camera.position())

        // The lines shader widens a line on screen from its projected end points. An end point behind the camera
        // projects to a flipped, meaningless spot, which made the line wobble whenever its target was behind the
        // player. Cut the line at a plane just in front of the camera, the part behind it is not visible anyway.
        val forward = Vec3.directionFromRotation(camera.xRot(), camera.yRot())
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
        val nx = dir.x.toFloat()
        val ny = dir.y.toFloat()
        val nz = dir.z.toFloat()

        context.submitNodeCollector().submitCustomGeometry(
            context.poseStack(),
            SboRenderLayers.LINES_THROUGH_WALLS
        ) { pose, consumer ->
            consumer
                .addVertex(pose, start.x.toFloat(), start.y.toFloat(), start.z.toFloat())
                .setNormal(pose, nx, ny, nz)
                .setColor(color)
                .setLineWidth(lineWidth)

            consumer
                .addVertex(pose, end.x.toFloat(), end.y.toFloat(), end.z.toFloat())
                .setNormal(pose, nx, ny, nz)
                .setColor(color)
                .setLineWidth(lineWidth)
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
        vec: SboVec,
        rgb: Int
    ) {
        val player = mc.player ?: return
        if (vec.center().distanceTo(player.x, player.y, player.z) < Burrows.beamDistance) return

        val world = mc.level ?: return
        val partialTicks = mc.deltaTracker.getGameTimeDeltaPartialTick(true)
        val cam = ctx.getCamera().position()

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
                Math.floorMod(world.gameTime, 40)
                    + partialTicks,
                0,
                320,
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
