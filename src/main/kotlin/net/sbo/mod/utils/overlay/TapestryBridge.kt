package net.sbo.mod.utils.overlay

import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.InventoryScreen

internal const val DRAW = 0
internal const val MEASURE = 1
internal const val SKIP = 2

/** SBO-only contract so Tapestry classes are never loaded unless the mod is installed. */
internal interface TapestryAdapter {
    val isActive: Boolean
    fun init()
    fun reload()
    fun save()
    fun close()
    fun createEditor(): Screen
    fun isEditorScreen(screen: Screen?): Boolean
    fun manages(element: HudElement): Boolean
    fun edit(element: HudElement)
    fun renderGame(ctx: GuiGraphicsExtractor, mouseX: Double, mouseY: Double)
    fun prepareScreen(screen: Screen)
    fun drawMode(screen: Screen, element: HudElement): Int
    fun collect(screen: Screen)
    fun transformChat(bounds: HudBounds): HudBounds?
    fun isChatContext(screen: Screen): Boolean
    fun inventoryPreview(screen: Screen): InventoryScreen?
    fun isDragging(screen: Screen): Boolean
    fun edited(screen: Screen): Set<HudElement>?
}

/**
 * Optional gateway to Tapestry. Checks mod presence once at startup.
 * Falls back to [LegacyOverlayEditScreen] when Tapestry is not installed.
 */
internal object TapestryBridge {
    val installed: Boolean = FabricLoader.getInstance().isModLoaded("tapestry")
    private val adapter: TapestryAdapter? = if (installed) {
        Class.forName("net.sbo.mod.utils.overlay.TapestryOverlays").getField("INSTANCE").get(null) as TapestryAdapter
    } else null

    val enabled: Boolean get() = adapter?.isActive == true

    fun init() {
        adapter?.init()
    }

    fun reload() {
        val impl = adapter
        if (impl != null) impl.reload() else OverlayManager.overlays.forEach { it.loadPosition() }
    }

    fun save() {
        adapter?.save()
    }

    fun close() {
        adapter?.close()
    }

    fun createEditor(): Screen = adapter?.createEditor() ?: LegacyOverlayEditScreen()

    fun isEditorScreen(screen: Screen?): Boolean =
        screen is LegacyOverlayEditScreen || adapter?.isEditorScreen(screen) == true

    fun manages(element: HudElement): Boolean = adapter?.manages(element) == true

    fun edit(element: HudElement) {
        adapter?.edit(element)
    }

    fun renderGame(ctx: GuiGraphicsExtractor, mouseX: Double, mouseY: Double) {
        adapter?.renderGame(ctx, mouseX, mouseY)
    }

    fun prepareScreen(screen: Screen) {
        adapter?.prepareScreen(screen)
    }

    fun drawMode(screen: Screen, element: HudElement): Int = adapter?.drawMode(screen, element) ?: DRAW

    fun collect(screen: Screen) {
        if (screen is LegacyOverlayEditScreen) return
        adapter?.collect(screen)
    }

    fun transformChat(bounds: HudBounds): HudBounds? {
        val impl = adapter ?: return bounds
        return impl.transformChat(bounds)
    }

    fun isChatContext(screen: Screen): Boolean = adapter?.isChatContext(screen) == true

    fun inventoryPreview(screen: Screen): InventoryScreen? = adapter?.inventoryPreview(screen)

    fun isDragging(screen: Screen): Boolean =
        (screen as? LegacyOverlayEditScreen)?.isDragging ?: (adapter?.isDragging(screen) == true)

    fun edited(screen: Screen): Set<HudElement>? =
        (screen as? LegacyOverlayEditScreen)?.edited ?: adapter?.edited(screen)
}
