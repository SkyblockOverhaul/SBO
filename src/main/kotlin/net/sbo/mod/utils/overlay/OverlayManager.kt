package net.sbo.mod.utils.overlay

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.ChatComponent
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.DianaState
import net.sbo.mod.guis.ConfirmGui
import net.sbo.mod.utils.collection.fastForEach
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.GameCloseEvent
import net.sbo.mod.utils.events.impl.guis.GuiMouseClickAfter
import net.sbo.mod.utils.events.impl.guis.GuiPostRenderEvent
import net.sbo.mod.utils.events.impl.render.RenderEvent
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.save
import net.sbo.mod.utils.accessors.ChatLinesAccessor
import net.sbo.mod.utils.accessors.isSboVisible
import net.sbo.mod.utils.render.RenderUtils2D
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.tapestry.api.ChatTransform
import net.sbo.tapestry.api.HudContext
import net.sbo.tapestry.api.Tapestry
import java.util.Arrays

@SboModule
object OverlayManager {
    val overlays = mutableListOf<HudElement>()

    private fun refreshConditions() {
        var unmetRequirements = 0
        if (!World.isInHub()) unmetRequirements = unmetRequirements or HUD_IN_HUB
        if (!DianaState.hasSpade) unmetRequirements = unmetRequirements or HUD_HAS_SPADE
        val editing = mc.gui.screen() is OverlayEditScreen
        overlays.fastForEach { it.updateConditions(unmetRequirements, editing) }
    }

    fun init() {
        Register.onTick(4) { refreshConditions() }

        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is OverlayEditScreen || screen is InventoryScreen || screen is ChatScreen) refreshConditions()
            if (screen is OverlayEditScreen) return@register
            ScreenMouseEvents.allowMouseScroll(screen).register { _, mouseX, mouseY, _, amount ->
                overlays.none { it.overlayScrolled(mouseX, mouseY, amount) }
            }
        }

//        example:
//        val testOverlay = Overlay("test1",50.0f, 10.0f, 2.0f, "both")
//        val textline = OverlayTextLine("Enjoy using SBO-Kotlin!")
//        textline.onHover { drawContext, textRenderer ->
//            val scaleFactor = mc.window.scaleFactor
//            val mouseX = mc.mouse.x / scaleFactor
//            val mouseY = mc.mouse.y / scaleFactor
//            RenderUtils2D.drawHoveringString(drawContext, "this is hovered text", mouseX, mouseY, textRenderer, testOverlay.scale)
//        }

        Register.command("sbohud", "sboguis", "sbomoveguis", "sbomove") {
            mc.schedule {
                mc.gui.setScreen(OverlayEditScreen())
            }
        }

        Register.command("sboresethudpositions") {
            ConfirmGui.confirmReset("Reset all overlay positions?", "Every SBO overlay moves back to where it starts on a new install.") {
                overlays.forEach { it.resetPosition() }
                if (Tapestry.enabled) TapestryOverlays.save() else DataManager.overlayData.save()
            }
        }
    }

    fun reloadPositions() {
        TapestryOverlays.reload()
    }

    @SboEvent
    fun onGameClose(event: GameCloseEvent) {
        TapestryOverlays.save()
        Tapestry.close()
    }

    @SboEvent
    fun onMouseClickAfter(event: GuiMouseClickAfter) {
        val screen = event.screen
        if (screen is OverlayEditScreen || event.button != 0 || !World.isInSkyblock() || mc.gui.hud.isHidden()) return

        val inInventory = screen is InventoryScreen
        val overlay = overlayAt(overlaysShownOn(screen), event.mouseX, event.mouseY, inInventory) ?: return
        if (inInventory && overlay.isOverEye(event.mouseX, event.mouseY)) {
            overlay.toggleCollapsed()
        } else {
            overlay.overlayClicked(event.mouseX, event.mouseY)
        }
    }

    @SboEvent
    fun onPostRender(event: GuiPostRenderEvent) {
        if (event.screen !is OverlayEditScreen) {
            postRender(event.context, event.screen)
        }
    }

    // Draw previews once, above the editor background and grid.
    internal fun renderEditor(context: GuiGraphicsExtractor, screen: OverlayEditScreen) {
        postRender(context, screen)
    }

    @SboEvent
    fun onRender(event: RenderEvent) {
        if (mc.gui.screen() != null || !World.isInSkyblock()) return
        if (mc.gui.hud.isHidden() || isTabListShown() || mc.debugEntries.isOverlayVisible) return

        val drawContext = event.context
        val scaleFactor = mc.window.guiScale
        val mouseX = mc.mouseHandler.xpos() / scaleFactor
        val mouseY = mc.mouseHandler.ypos() / scaleFactor

        if (Tapestry.enabled) {
            TapestryOverlays.context(HudContext.GAME)
            TapestryOverlays.render(drawContext, mouseX, mouseY)
        } else overlays.fastForEach { overlay ->
            // Without a screen everything is at its saved position
            overlay.pushX = 0f
            overlay.pushY = 0f
            overlay.hideEye()

            overlay.render(drawContext, mouseX, mouseY)
        }

        pushedOverlays.clear()
        hasPushedLayout = false
    }

    /**
     * The key alone misses a tab list another mod keeps open (VanillaHUD's toggle mode), the visible flag alone misses
     * one a mod draws itself in place of the vanilla one (SkyHanni's compact tab list).
     */
    private fun isTabListShown(): Boolean {
        if (mc.options.keyPlayerList.isDown) return true
        val tabList = mc.gui.hud.tabList
        return tabList.isSboVisible
    }

    private fun overlaysShownOn(screen: Screen): List<HudElement> =
        overlays.filter { overlay -> overlay.checkCondition() && overlay.allows(screen) }

    private fun overlayAt(shown: List<HudElement>, mouseX: Double, mouseY: Double, inInventory: Boolean): HudElement? =
        shown.lastOrNull { overlay ->
            inInventory && overlay.isOverEye(mouseX, mouseY) ||
                (!inInventory || !overlay.isCollapsed()) && overlay.isOverOverlay(mouseX, mouseY)
        }

    private fun postRender(drawContext: GuiGraphicsExtractor, renderScreen: Screen) {
        if (!World.isInSkyblock() && renderScreen !is OverlayEditScreen) return
        if (mc.gui.hud.isHidden()) return

        val scaleFactor = mc.window.guiScale
        val mouseX = mc.mouseHandler.xpos() / scaleFactor
        val mouseY = mc.mouseHandler.ypos() / scaleFactor

        if (Tapestry.enabled) {
            TapestryOverlays.context(when (renderScreen) {
                is OverlayEditScreen -> renderScreen.context
                is InventoryScreen -> HudContext.INVENTORY
                is ChatScreen -> HudContext.CHAT
                else -> HudContext.GAME
            })
            TapestryOverlays.ensureSize()
        }
        val editing = renderScreen is OverlayEditScreen
        val shown = renderOverlays
        overlays.fastForEach { overlay ->
            overlay.hideEye()
            if (overlay.checkCondition(editing) && (editing || overlay.allows(renderScreen))) {
                shown.add(overlay)
                if (overlay is Overlay) overlay.beginFrameMeasurement()
            }
        }
        try {
            pushApart(shown, renderScreen)
            // In the inventory every overlay gets an eye to collapse it, so it doesn't cover the items
            if (renderScreen !is InventoryScreen) {
                shown.fastForEach {
                    when (if (renderScreen is OverlayEditScreen) renderScreen.drawMode(it) else DRAW) {
                        DRAW -> it.render(drawContext, mouseX, mouseY)
                        MEASURE -> {
                            drawContext.enableScissor(0, 0, 0, 0)
                            try {
                                it.render(drawContext, mouseX, mouseY)
                            } finally {
                                drawContext.disableScissor()
                            }
                        }
                    }
                }
                // Use the same measurements for preview placement and editor outlines.
                if (renderScreen is OverlayEditScreen) renderScreen.collect()
                return
            }
            var overEye = false
            shown.fastForEach {
                it.renderInInventory(drawContext, mouseX, mouseY)
                if (it.isOverEye(mouseX, mouseY)) overEye = true
            }
            if (!overEye) return
            // After all overlays, so it is drawn above them
            val hovered = overlayAt(shown, mouseX, mouseY, inInventory = true) ?: return
            if (!hovered.isOverEye(mouseX, mouseY)) return
            RenderUtils2D.drawHoveringString(drawContext, if (hovered.isCollapsed()) hovered.label else "Collapse ${hovered.label}", mouseX, mouseY, mc.font)
        } finally {
            shown.fastForEach { if (it is Overlay) it.endFrameMeasurement() }
            shown.clear()
        }
    }

    private var chatHeight = 0
    private var chatWidth = 0
    private var chatScale = 0f
    private var chatRows = 0
    private var chatLineHeight = 0
    private var cachedChat: HudBounds? = null
    private var transformedChat: HudBounds? = null

    /** Compare primitive inputs before allocating a new chat obstacle. */
    private fun visibleChat(): HudBounds? {
        val chat = mc.gui.hud.chat
        val rows = minOf(chat.linesPerPage, (chat as? ChatLinesAccessor)?.`sbo$remainingRows`() ?: Int.MAX_VALUE)
        val lineHeight = (mc.font.lineHeight * (1 + mc.options.chatLineSpacing().get())).toInt()
        val height = mc.window.guiScaledHeight
        val width = ChatComponent.getWidth(mc.options.chatWidth().get())
        val scale = mc.options.chatScale().get().toFloat()
        if (height != chatHeight || width != chatWidth || scale != chatScale || rows != chatRows || lineHeight != chatLineHeight) {
            chatHeight = height
            chatWidth = width
            chatScale = scale
            chatRows = rows
            chatLineHeight = lineHeight
            cachedChat = chatBounds(height, width, scale, rows, lineHeight)
        }
        val bounds = cachedChat ?: return null
        if (!Tapestry.enabled) return bounds
        if (ChatTransform.hidden) return null
        val x = ChatTransform.x(bounds.x)
        val y = ChatTransform.y(bounds.y)
        val w = bounds.width * ChatTransform.scale
        val h = bounds.height * ChatTransform.scale
        val previous = transformedChat
        if (previous != null && previous.x == x && previous.y == y && previous.width == w && previous.height == h) return previous
        return HudBounds(x, y, w, h).also { transformedChat = it }
    }

    private val renderOverlays = ArrayList<HudElement>()
    private val pushedOverlays = ArrayList<HudElement>()
    private var pushedLayout = FloatArray(0)
    private var nextLayout = FloatArray(0)
    private var hasPushedLayout = false

    private var lastInventory: HudBounds? = null
    private var lastChat: HudBounds? = null
    private var lastEdited: Set<HudElement>? = null
    private var editedCount = 0

    private fun pushApart(shown: List<HudElement>, screen: Screen) {
        val editor = screen as? OverlayEditScreen
        val chatOpen = screen is ChatScreen || editor?.context == HudContext.CHAT
        val chat = if (chatOpen) visibleChat() else null
        val inventoryScreen = editor?.inventoryPreview ?: (screen as? InventoryScreen)
        val inventory = inventoryScreen?.run {
            val last = lastInventory
            if (last != null && last.x == leftPos.toFloat() && last.y == topPos.toFloat() &&
                last.width == imageWidth.toFloat() && last.height == imageHeight.toFloat()
            ) last else HudBounds(leftPos.toFloat(), topPos.toFloat(), imageWidth.toFloat(), imageHeight.toFloat())
        }
        // Freeze the preview while dragging. The dragged element takes over its own offset on first edit.
        if (editor?.draggingElement == true && editor.edited === lastEdited) return
        val edited = editor?.edited.orEmpty()
        val size = shown.size * 4 + 3
        if (nextLayout.size < size) nextLayout = FloatArray(maxOf(size, nextLayout.size * 2))
        val layout = nextLayout
        val maxRight = mc.window.guiScaledWidth.toFloat()
        val maxBottom = mc.window.guiScaledHeight.toFloat()
        for (i in shown.indices) {
            val overlay = shown[i]
            if (overlay is WeaveUIOverlay) overlay.prepareLayout()
            val width = overlay.drawnWidth
            val height = overlay.drawnHeight
            layout[i * 4] = overlay.x.coerceIn(0f, (maxRight - width).coerceAtLeast(0f))
            layout[i * 4 + 1] = overlay.y.coerceIn(0f, (maxBottom - height).coerceAtLeast(0f))
            layout[i * 4 + 2] = width
            layout[i * 4 + 3] = height
        }
        layout[size - 3] = if (chatOpen) 1f else 0f
        layout[size - 2] = maxRight
        layout[size - 1] = maxBottom
        if (hasPushedLayout && lastInventory == inventory && lastChat == chat && lastEdited === editor?.edited && editedCount == edited.size &&
            shown == pushedOverlays && Arrays.equals(layout, 0, size, pushedLayout, 0, size)
        ) return

        lastInventory = inventory
        lastChat = chat
        lastEdited = editor?.edited
        editedCount = edited.size
        pushedOverlays.clear()
        pushedOverlays.addAll(shown)
        nextLayout = pushedLayout
        pushedLayout = layout
        hasPushedLayout = true
        // Overlays no longer shown here aren't drawn, so they keep no old push
        overlays.forEach {
            it.pushX = 0f
            it.pushY = 0f
        }

        if (chatOpen && chat == null) return
        // Keep deliberate edits pinned, then prefer manually positioned overlays over fresh defaults.
        val order = shown.indices.filter { layout[it * 4 + 2] > 0 && layout[it * 4 + 3] > 0 }
            .sortedWith(compareBy(
                { shown[it] !in edited }, { editor != null && shown[it].atDefaultPosition },
                { layout[it * 4 + 1] }, { layout[it * 4] }
            ))
        val bases = order.map { i -> HudBounds(layout[i * 4], layout[i * 4 + 1], layout[i * 4 + 2], layout[i * 4 + 3]) }
        val targets = if (chat != null) {
            positionForChat(bases, chat, maxRight, maxBottom)
        } else if (inventory != null) {
            val placed = mutableListOf(inventory)
            bases.mapIndexed { i, base ->
                val overlay = shown[order[i]]
                val eye = !overlay.isCollapsed()
                overlay.eyeOnLeft = eye && base.right + HudElement.EYE_SPACE > maxRight
                val bounds = if (eye) base.withEye(overlay.eyeOnLeft) else base
                val target = bounds.nearestFree(maxRight, maxBottom, placed)
                    ?: bounds.nearestFree(maxRight, maxBottom, listOf(inventory))
                    ?: bounds
                placed.add(target)
                base.copy(x = base.x + (target.x - bounds.x), y = target.y)
            }
        } else {
            val placed = mutableListOf<HudBounds>()
            bases.forEachIndexed { i, base ->
                val pinned = shown[order[i]] in edited
                placed.add(if (pinned) base else base.nearestFree(maxRight, maxBottom, placed) ?: base)
            }
            placed
        }
        order.forEachIndexed { i, index ->
            shown[index].pushX = targets[i].x - bases[i].x
            shown[index].pushY = targets[i].y - bases[i].y
        }
    }
}
