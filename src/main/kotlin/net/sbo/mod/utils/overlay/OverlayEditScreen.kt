package net.sbo.mod.utils.overlay

import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.input.MouseButtonEvent
import net.sbo.mod.utils.data.DataManager
import net.sbo.tapestry.api.EditorSettings
import net.sbo.tapestry.api.EditorTarget
import net.sbo.tapestry.api.HudContext
import net.sbo.tapestry.api.HudLayout
import net.sbo.tapestry.api.HudEditorScreen
import net.sbo.tapestry.api.Tapestry

/** Keep preview hit testing on the same coordinates used by the SBO renderer. */
internal class OverlayTarget(val element: HudElement) : EditorTarget {
    override val editorBox get() = (element as? WeaveUIOverlay)?.editorBox
    override val editorId = OverlaySource.sourceId(element.name)
    override val label get() = element.label
    override val renderX get() = element.renderX
    override val renderY get() = element.renderY
    override val drawnWidth get() = element.drawnWidth
    override val drawnHeight get() = element.drawnHeight
    override val scale get() = element.scale
    override val hidden get() = element.hiddenByLayout
    override val inactive get() = Tapestry.enabled && element.inactiveNow
    override val locked get() = element.source?.layout?.locked == true

    override fun available(context: HudContext) = when (context) {
        HudContext.GAME -> true
        HudContext.CHAT -> CHAT_SCREEN_FILTER in element.allowedScreens
        HudContext.INVENTORY -> CRAFTING_PLAYER_INVENTORY_FILTER in element.allowedScreens
    }

    override fun snapshot() = element.source?.saved ?: HudLayout(offsetX = element.x, offsetY = element.y, scale = element.scale)

    override fun restore(saved: HudLayout) {
        element.pushX = 0f
        element.pushY = 0f
        val source = element.source
        if (source != null) {
            source.restore(saved)
        } else {
            val values = DataManager.overlayData.overlays.getValue(element.name)
            values.x = saved.offsetX
            values.y = saved.offsetY
            values.scale = saved.scale
            element.loadPosition()
        }
        element.placeAt(element.drawnWidth, element.drawnHeight)
    }

    override fun moveTo(x: Float, y: Float) {
        element.beginEdit()
        element.x = x
        element.y = y
        element.placeAt(element.drawnWidth, element.drawnHeight)
    }

    override fun commitPosition() = element.clampPosition()

    override fun scaleTo(value: Float) = element.resize(value)

    override fun reset() {
        element.resetPosition()
        element.resize(1f)
        element.source?.run { change(layout.copy(hidden = false, locked = false)) }
    }

    override fun visibility(hidden: Boolean) {
        element.source?.run { change(layout.copy(hidden = hidden)) }
    }

    override fun lock(locked: Boolean) {
        element.source?.run { change(layout.copy(locked = locked)) }
    }
}

/** SBO host for the shared WeaveUI editor. The original data remains editable while Tapestry is off. */
internal const val DRAW = 0
internal const val MEASURE = 1
internal const val SKIP = 2

class OverlayEditScreen : HudEditorScreen(
    Tapestry.editor ?: DataManager.sboData.run { EditorSettings(hudEditorGrid, hudEditorSnap, hudEditorBlur) }
) {
    internal val edited = mutableSetOf<HudElement>()

    override fun primary(click: MouseButtonEvent) = click.buttonInfo().button == 0

    override fun renderHost(ctx: GuiGraphicsExtractor) {
        OverlayManager.renderEditor(ctx, this)
    }

    /**
     * Inactive overlays only show in full while selected or with Draw all. Show inactive measures the others without drawing them,
     * so Tapestry can outline them. Without it they are not drawn at all.
     */
    internal fun drawMode(element: HudElement) = when {
        showsInFull(element.editorTarget) -> DRAW
        settings.showInactive -> MEASURE
        else -> SKIP
    }

    internal fun collect() {
        val overlays = OverlayManager.overlays
        for (i in overlays.indices) {
            val element = overlays[i]
            if (!element.editorAvailable()) continue
            if (element.hiddenByLayout || !settings.showInactive && element.editorTarget.inactive) listHidden(element.editorTarget)
            else if (element.drawnWidth > 0f && element.drawnHeight > 0f) preview(element.editorTarget)
        }
    }

    override fun pinned(target: EditorTarget) = target is OverlayTarget && target.element in edited

    override fun onEdit(target: EditorTarget, pin: Boolean) {
        if (target !is OverlayTarget) return
        if (pin) edited.add(target.element) else edited.remove(target.element)
    }

    override fun onContextChanged() {
        edited.clear()
        TapestryOverlays.context(context)
    }

    override fun saveLegacy(settings: EditorSettings) {
        DataManager.sboData.run {
            hudEditorGrid = settings.grid
            hudEditorSnap = settings.snap
            hudEditorBlur = settings.blur
            save()
        }
    }

    override fun removed() {
        super.removed()
        if (Tapestry.enabled) {
            TapestryOverlays.save()
            TapestryOverlays.context(HudContext.GAME)
        } else DataManager.save(DataManager::overlayData)
        TapestryOverlays.editorClosed()
    }
}
