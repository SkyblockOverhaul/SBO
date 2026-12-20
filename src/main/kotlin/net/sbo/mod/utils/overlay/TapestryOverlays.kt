package net.sbo.mod.utils.overlay

import net.minecraft.client.gui.GuiGraphicsExtractor
import net.sbo.mod.SBO
import net.sbo.mod.SBO.mc
import net.sbo.mod.settings.categories.General
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.SboFolder
import net.sbo.tapestry.api.HudContext
import net.sbo.tapestry.api.EditorSettings
import net.sbo.tapestry.api.HudBounds as SourceBounds
import net.sbo.tapestry.api.HudLayout
import net.sbo.tapestry.api.HudSource
import net.sbo.tapestry.api.Tapestry
import net.sbo.tapestry.api.TapestryHost

/** One source per saved name. Legacy and WeaveUI variants share the same position and scale. */
internal class OverlaySource(private val variants: List<HudElement>) : HudSource {
    override val id = sourceId(variants.first().name)
    override val displayName get() = variants.first().label
    override val ownsPosition = true
    private val size = SourceBounds()
    private val initial = placement(variants.first())
    private var base = Tapestry.layout(id) ?: initial
    var layout: HudLayout = base
        private set
    val saved get() = base

    private fun visible(editing: Boolean): HudElement? {
        for (i in variants.indices) {
            val variant = variants[i]
            if (variant.checkCondition(editing)) return variant
        }
        return null
    }

    override fun bounds(): SourceBounds? {
        val variant = visible(mc.gui.screen() is OverlayEditScreen) ?: return null
        return variant.measureSource(size)
    }

    /** Reuses the SBO renderer and its pose. No additional allocations or content measurements. */
    override fun render(ctx: GuiGraphicsExtractor, layout: HudLayout, mouseX: Double, mouseY: Double) {
        if (layout.hidden) return
        val screen = mc.gui.screen()
        val variant = visible(screen is OverlayEditScreen) ?: return
        if (screen == null) {
            variant.pushX = 0f
            variant.pushY = 0f
            variant.hideEye()
        }
        variant.render(ctx, mouseX, mouseY)
    }

    fun resolve(width: Int, height: Int) {
        layout = base.inContext(TapestryOverlays.context)
        val x = layout.x(width)
        val y = layout.y(height)
        for (i in variants.indices) {
            val variant = variants[i]
            variant.source = this
            variant.hiddenByLayout = layout.hidden
            variant.x = x
            variant.y = y
            variant.scale = layout.scale
        }
    }

    fun edit(element: HudElement) {
        change(placement(element, layout))
    }

    fun change(value: HudLayout) {
        restore(base.replace(TapestryOverlays.context, value))
    }

    fun restore(saved: HudLayout) {
        base = saved
        TapestryOverlays.mark(this)
        resolve(mc.window.guiScaledWidth, mc.window.guiScaledHeight)
    }

    companion object {
        fun sourceId(name: String) = "sbo:" + name.lowercase().replace(' ', '_')

        private fun placement(element: HudElement, base: HudLayout = HudLayout()) =
            base.moved(element.x, element.y, element.scale, mc.window.guiScaledWidth, mc.window.guiScaledHeight)
    }
}

/** No tick listener. An active HUD pass compares the two GUI dimensions before reusing resolved positions. */
internal object TapestryOverlays : TapestryHost {
    override val sourceLabel = "SBO"
    override val enabled get() = General.tapestry
    override fun createEditor() = OverlayEditScreen()

    override val blockedReason get() = if (General.toggleEverythingOff) "Toggle Everything Off is on in SBO > General." else null

    /**
     * The observer of [General.tapestry] calls [switch]. Saving keeps the choice after a restart.
     * The observer only fires on a change, so an unchanged value starts again directly.
     */
    override fun switchTo(on: Boolean) {
        if (General.tapestry == on) return switch(on, reload = true)
        General.tapestry = on
        SBO.settings.save()
    }

    var context = HudContext.GAME
        private set

    fun context(value: HudContext) {
        if (context == value || !Tapestry.enabled) return
        context = value
        resolve()
    }

    fun mark(source: OverlaySource) {
        dirty.add(source)
    }

    private var initialized = false
    private var pendingActivation: (() -> Unit)? = null
    private var width = 0
    private var height = 0
    private var sources = emptyList<OverlaySource>()
    private val dirty = mutableSetOf<OverlaySource>()

    fun init() {
        Tapestry.attach(this)
        initialized = true
        switch(General.tapestry)
    }

    fun reload() {
        if (initialized) switch(General.tapestry, reload = true)
        else OverlayManager.overlays.forEach { it.loadPosition() }
    }

    fun switch(enabled: Boolean, reload: Boolean = false) {
        if (!initialized) return
        pendingActivation = null
        context = HudContext.GAME
        if (reload || Tapestry.enabled) {
            save()
            sources = emptyList()
            OverlayManager.overlays.forEach {
                it.source = null
                it.hiddenByLayout = false
                it.pushX = 0f
                it.pushY = 0f
                it.loadPosition()
            }
        }
        Tapestry.init(SboFolder.uuid, enabled)
    }

    override fun activate() {
        sources = OverlayManager.overlays.groupBy { it.name }.values.map(::OverlaySource)
        sources.forEach(Tapestry::register)
        resolve()
    }

    /** Never replace the layout in the middle of a legacy drag. */
    override fun whenReady(activate: () -> Unit) {
        if (mc.gui.screen() is OverlayEditScreen) pendingActivation = activate else activate()
    }

    fun editorClosed() {
        val activate = pendingActivation
        pendingActivation = null
        activate?.invoke()
    }

    override fun migrate(): Pair<EditorSettings, Map<String, HudLayout>> {
        val data = DataManager.sboData
        val settings = EditorSettings(data.hudEditorGrid, data.hudEditorSnap, data.hudEditorBlur)
        val window = mc.window
        val layouts = DataManager.overlayData.overlays.entries.associate { (name, value) ->
            OverlaySource.sourceId(name) to HudLayout().moved(
                value.x, value.y, value.scale.coerceIn(0.5f, 5f), window.guiScaledWidth, window.guiScaledHeight
            )
        }
        return settings to layouts
    }

    fun ensureSize() {
        if (width != mc.window.guiScaledWidth || height != mc.window.guiScaledHeight) resolve()
    }

    private fun resolve() {
        width = mc.window.guiScaledWidth
        height = mc.window.guiScaledHeight
        for (i in sources.indices) sources[i].resolve(width, height)
    }

    fun render(ctx: GuiGraphicsExtractor, mouseX: Double, mouseY: Double) {
        ensureSize()
        for (i in sources.indices) {
            val source = sources[i]
            source.render(ctx, source.layout, mouseX, mouseY)
        }
    }

    fun edit(element: HudElement) {
        val source = element.source ?: return
        source.edit(element)
    }

    fun save() {
        if (dirty.isEmpty()) return
        Tapestry.save(dirty.associate { it.id to it.saved })
        dirty.clear()
    }
}
