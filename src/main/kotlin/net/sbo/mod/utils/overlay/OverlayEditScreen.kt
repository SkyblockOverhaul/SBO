package net.sbo.mod.utils.overlay

import net.minecraft.client.gui.GuiGraphicsExtractor
import net.sbo.mod.utils.data.DataManager
import net.sbo.tapestry.api.editor.EditorSettings
import net.sbo.tapestry.api.editor.EditorTarget
import net.sbo.tapestry.api.hud.HudContext
import net.sbo.tapestry.api.hud.HudLayout
import net.sbo.tapestry.api.editor.HudEditorScreen
import net.sbo.tapestry.api.Tapestry

/** Keep preview hit testing on the same coordinates used by the SBO renderer. */
internal class OverlayTarget(val element: HudElement) : EditorTarget {
    override val editorBox get() = (element as? WeaveUIOverlay)?.editorBox
    override val editorId = OverlaySource.sourceId(element.name)
    override val styleParts get() = if (Tapestry.enabled) OverlayStyles.parts(element) else emptyList()
    override val label get() = element.label
    override val renderX get() = element.renderX
    override val renderY get() = element.renderY
    override val drawnWidth get() = element.drawnWidth
    override val drawnHeight get() = element.drawnHeight
    override val scale get() = element.scale
    override val hidden get() = element.hiddenByLayout
    override val inactive get() = Tapestry.enabled && element.inactiveNow
    override val locked get() = TapestryOverlays.sourceOf(element)?.layout?.locked == true

    override fun available(context: HudContext) = when (context) {
        HudContext.GAME -> true
        HudContext.CHAT -> CHAT_SCREEN_FILTER in element.allowedScreens
        HudContext.INVENTORY -> CRAFTING_PLAYER_INVENTORY_FILTER in element.allowedScreens
    }

    override fun snapshot() = TapestryOverlays.sourceOf(element)?.saved ?: HudLayout(offsetX = element.x, offsetY = element.y, scale = element.scale)

    override fun restore(saved: HudLayout) {
        element.pushX = 0f
        element.pushY = 0f
        val source = TapestryOverlays.sourceOf(element)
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
        TapestryOverlays.sourceOf(element)?.run { change(layout.copy(hidden = false, locked = false)) }
    }

    override fun visibility(hidden: Boolean) {
        TapestryOverlays.sourceOf(element)?.run { change(layout.copy(hidden = hidden)) }
    }

    override fun lock(locked: Boolean) {
        TapestryOverlays.sourceOf(element)?.run { change(layout.copy(locked = locked)) }
    }
}

/** SBO host for the shared WeaveUI editor. The original data remains editable while Tapestry is off. */
class OverlayEditScreen : HudEditorScreen(
    Tapestry.editor ?: DataManager.sboData.run { EditorSettings.of(hudEditorGrid, hudEditorSnap, hudEditorBlur) }
) {
    internal val edited = mutableSetOf<HudElement>()

    override fun renderHost(ctx: GuiGraphicsExtractor) {
        OverlayManager.renderEditor(ctx, this)
    }

    /**
     * Inactive overlays only show in full while selected or with Draw all. Show inactive measures the others without drawing them,
     * so Tapestry can outline them. Without it they are not drawn at all.
     */
    internal fun drawMode(element: HudElement) = when {
        showsInFull(TapestryOverlays.targetOf(element)) -> DRAW
        settings.showInactive -> MEASURE
        else -> SKIP
    }

    internal fun collect() {
        val overlays = OverlayManager.overlays
        for (i in overlays.indices) {
            val element = overlays[i]
            if (!element.editorAvailable()) continue
            val target = TapestryOverlays.targetOf(element)
            if (element.hiddenByLayout || !settings.showInactive && target.inactive) listHidden(target)
            else if (element.drawnWidth > 0f && element.drawnHeight > 0f) preview(target)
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
