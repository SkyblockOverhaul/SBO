package net.sbo.mod.utils.overlay

import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.navigation.ScreenRectangle
import net.minecraft.client.renderer.state.gui.GuiTextRenderState
import net.minecraft.util.FormattedCharSequence
import net.minecraft.util.FormattedCharSink
import org.joml.Matrix3x2f

internal class PreparedOverlayText(
    val font: Font,
    val fontGeneration: Int,
    val sequence: FormattedCharSequence,
    val x: Int,
    val y: Int,
    val shadow: Boolean
) {
    val glyphs: Font.PreparedText = font.prepareText(sequence, x.toFloat(), y.toFloat(), -1, shadow, false, 0)
    val bounds: ScreenRectangle? = glyphs.bounds()
}

/** Submits consecutive lines under the overlay's pose and clip with a single GUI layer search. */
internal class OverlayTextBatch(private val context: GuiGraphicsExtractor, private val font: Font) {
    private var runs = ArrayList<PreparedOverlayText>()
    private var bounds: ScreenRectangle? = null

    fun add(run: PreparedOverlayText) {
        val runBounds = run.bounds ?: return
        val previous = bounds
        // Overlapping glyphs need separate layers to preserve their original draw order.
        bounds = if (previous == null || previous.intersects(runBounds)) {
            flush()
            runBounds
        } else {
            val left = minOf(previous.left(), runBounds.left())
            val top = minOf(previous.top(), runBounds.top())
            ScreenRectangle(
                left, top,
                maxOf(previous.right(), runBounds.right()) - left,
                maxOf(previous.bottom(), runBounds.bottom()) - top
            )
        }
        runs.add(run)
    }

    fun flush() {
        val bounds = bounds ?: return
        val pose = Matrix3x2f(context.pose())
        val scissor = context.scissorStack.peek()
        val transformed = bounds.transformMaxBounds(pose)
        val clipped = if (scissor == null) transformed else scissor.intersection(transformed)

        if (clipped != null) {
            val state = if (runs.size == 1) {
                val run = runs[0]
                GuiTextRenderState(font, run.sequence, pose, run.x, run.y, -1, 0, run.shadow, false, scissor).also {
                    it.preparedText = run.glyphs
                }
            } else {
                val batch = TextRuns(runs, bounds)
                runs = ArrayList()
                GuiTextRenderState(font, batch, pose, 0, 0, -1, 0, false, false, scissor).also { it.preparedText = batch }
            }
            // Minecraft calculates bounds only when it prepares the glyphs itself.
            state.bounds = clipped
            context.guiRenderState.addText(state)
        }
        runs.clear()
        this.bounds = null
    }

    private class TextRuns(private val runs: List<PreparedOverlayText>, private val bounds: ScreenRectangle) :
        Font.PreparedText, FormattedCharSequence {
        override fun bounds(): ScreenRectangle = bounds

        override fun visit(visitor: Font.GlyphVisitor) {
            for (run in runs) run.glyphs.visit(visitor)
        }

        override fun accept(sink: FormattedCharSink): Boolean {
            for (run in runs) if (!run.sequence.accept(sink)) return false
            return true
        }
    }
}
