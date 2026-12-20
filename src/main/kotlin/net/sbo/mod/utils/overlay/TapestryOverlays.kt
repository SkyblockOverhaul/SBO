package net.sbo.mod.utils.overlay

import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.sbo.mod.SBO.mc
import net.sbo.mod.settings.categories.General
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.SboFolder
import net.sbo.tapestry.api.ChatTransform
import net.sbo.tapestry.api.HudContext
import net.sbo.tapestry.api.EditorSettings
import net.sbo.tapestry.api.HudBounds as SourceBounds
import net.sbo.tapestry.api.HudLayout
import net.sbo.tapestry.api.HudSource
import net.sbo.tapestry.api.Tapestry
import net.sbo.tapestry.api.TapestryHost
import java.util.IdentityHashMap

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
        if (variant is WeaveUIOverlay) variant.prepareLayout()
        if (variant is Overlay) variant.beginFrameMeasurement()
        try {
            size.width = variant.measureWidth()
            size.height = variant.measureHeight()
            return if (size.width > 0 && size.height > 0) size else null
        } finally {
            if (variant is Overlay) variant.endFrameMeasurement()
        }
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
            TapestryOverlays.bind(variant, this)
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
internal object TapestryOverlays : TapestryHost, TapestryAdapter {
    override val sourceLabel = "SBO"
    override val isActive get() = Tapestry.enabled
    override fun createEditor() = OverlayEditScreen()

    override val blockedReason get() = if (General.toggleEverythingOff) "Toggle Everything Off is on in SBO > General." else null

    override fun onSwitch(on: Boolean) {
        clearBindings()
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
    private val sourcesByElement = IdentityHashMap<HudElement, OverlaySource>()
    private val targetsByElement = IdentityHashMap<HudElement, OverlayTarget>()
    private var transformedChat: HudBounds? = null

    fun bind(element: HudElement, source: OverlaySource) {
        sourcesByElement[element] = source
    }

    fun sourceOf(element: HudElement): OverlaySource? = sourcesByElement[element]

    fun targetOf(element: HudElement): OverlayTarget = targetsByElement.getOrPut(element) { OverlayTarget(element) }

    override fun manages(element: HudElement) = element in sourcesByElement

    override fun isEditorScreen(screen: Screen?) = screen is OverlayEditScreen

    override fun init() {
        Tapestry.attach(this)
        initialized = true
        Tapestry.init(SboFolder.uuid, Tapestry.wanted)
    }

    override fun reload() {
        if (initialized) {
            clearBindings()
            Tapestry.init(SboFolder.uuid, Tapestry.wanted)
        } else {
            OverlayManager.overlays.forEach { it.loadPosition() }
        }
    }

    override fun close() {
        Tapestry.close()
    }

    private fun clearBindings() {
        pendingActivation = null
        context = HudContext.GAME
        if (Tapestry.enabled || sources.isNotEmpty()) {
            save()
            sources = emptyList()
            sourcesByElement.clear()
            OverlayManager.overlays.forEach {
                it.hiddenByLayout = false
                it.pushX = 0f
                it.pushY = 0f
                it.loadPosition()
            }
        }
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

    override fun renderGame(ctx: GuiGraphicsExtractor, mouseX: Double, mouseY: Double) {
        context(HudContext.GAME)
        render(ctx, mouseX, mouseY)
    }

    override fun prepareScreen(screen: Screen) {
        context(when (screen) {
            is OverlayEditScreen -> screen.context
            is InventoryScreen -> HudContext.INVENTORY
            is ChatScreen -> HudContext.CHAT
            else -> HudContext.GAME
        })
        ensureSize()
    }

    override fun drawMode(screen: Screen, element: HudElement) =
        (screen as? OverlayEditScreen)?.drawMode(element) ?: DRAW

    override fun collect(screen: Screen) {
        (screen as? OverlayEditScreen)?.collect()
    }

    override fun transformChat(bounds: HudBounds): HudBounds? {
        if (ChatTransform.hidden) return null
        val x = ChatTransform.x(bounds.x)
        val y = ChatTransform.y(bounds.y)
        val w = bounds.width * ChatTransform.scale
        val h = bounds.height * ChatTransform.scale
        val previous = transformedChat
        if (previous != null && previous.x == x && previous.y == y && previous.width == w && previous.height == h) return previous
        return HudBounds(x, y, w, h).also { transformedChat = it }
    }

    override fun isChatContext(screen: Screen) = (screen as? OverlayEditScreen)?.context == HudContext.CHAT

    override fun inventoryPreview(screen: Screen) = (screen as? OverlayEditScreen)?.inventoryPreview

    override fun isDragging(screen: Screen) = (screen as? OverlayEditScreen)?.draggingElement == true

    override fun edited(screen: Screen) = (screen as? OverlayEditScreen)?.edited

    override fun edit(element: HudElement) {
        val source = sourcesByElement[element] ?: return
        source.edit(element)
    }

    override fun save() {
        if (dirty.isEmpty()) return
        Tapestry.save(dirty.associate { it.id to it.saved })
        dirty.clear()
    }
}
