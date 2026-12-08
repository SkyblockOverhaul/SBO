package net.sbo.mod.partyfinder

import com.mojang.blaze3d.platform.InputConstants
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.fabricmc.fabric.api.client.screen.v1.Screens
import net.minecraft.ChatFormatting
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.Tooltip
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.Slot
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.partyfinder.gui.PartyFinderGui
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.save

/** Reads Hypixel's chest menus and adds an SBO Party Finder button above some of them, like the Kuudra party finder and the Safari entry. */
internal object HypixelMenus {
    private const val CHEST_WIDTH = 176
    private const val CHEST_BASE_HEIGHT = 114
    private const val SLOT_SIZE = 18
    private const val ITEM_SIZE = 16
    private const val BUTTON_WIDTH = 100
    private const val BUTTON_HEIGHT = 20

    /** Names and lore lines of the menu's own items, without the player's inventory. */
    fun lines(screen: AbstractContainerScreen<*>): List<String> = items(screen).flatMap { slot ->
        listOf(slot.item.hoverName.removeFormatting()) + loreOf(slot)
    }

    fun loreOf(slot: Slot): List<String> = slot.item.get(DataComponents.LORE)?.lines.orEmpty().map { it.removeFormatting() }

    fun slotAt(screen: AbstractContainerScreen<*>, mouseX: Double, mouseY: Double): Slot? {
        val (left, top) = corner(screen) ?: return null
        return items(screen).firstOrNull { slot ->
            mouseX >= left + slot.x && mouseX < left + slot.x + ITEM_SIZE && mouseY >= top + slot.y && mouseY < top + slot.y + ITEM_SIZE
        }
    }

    /**
     * Adds a button above the menu that opens the parties of key. Hypixel fills the menu a moment after it opens,
     * so the button stays hidden until show is true for the items. onUse runs before the menu closes.
     * A right click on it turns the button off. Shift and a held left click drag it somewhere else. The spot is saved
     * relative to the menu for every menu with this button.
     */
    fun addPartyButton(
        screen: AbstractContainerScreen<*>, key: String, tooltip: String,
        onUse: () -> Unit = {}, show: (AbstractContainerScreen<*>) -> Boolean
    ) {
        if (!DataManager.partyFinderConfigState.menuButtons) return
        corner(screen) ?: return
        val button = Button.builder(Component.literal("SBO Party Finder")) {
            onUse()
            mc.player?.closeContainer()
            mc.schedule { PartyFinderGui.openParties(key) }
        }
            .bounds(0, 0, BUTTON_WIDTH, BUTTON_HEIGHT)
            .tooltip(Tooltip.create(
                Component.literal(tooltip)
                    .append(Component.literal("\n\nShift + drag to move it. Right click to hide these buttons.").withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC))
            ))
            .build()
        button.visible = false
        Screens.getWidgets(screen).add(button)
        place(screen, button)
        ScreenEvents.afterTick(screen).register {
            if (!button.visible && DataManager.partyFinderConfigState.menuButtons) button.visible = show(screen)
        }
        var grab: Pair<Double, Double>? = null
        // The button only takes left clicks, so the right click and the shift click are caught before the menu gets them
        ScreenMouseEvents.allowMouseClick(screen).register { _, click ->
            if (!button.visible || !button.isMouseOver(click.x, click.y)) return@register true
            when {
                click.buttonInfo().button == InputConstants.MOUSE_BUTTON_RIGHT -> {
                    button.visible = false
                    turnOffButtons()
                    false
                }
                click.buttonInfo().button == InputConstants.MOUSE_BUTTON_LEFT && click.hasShiftDown() -> {
                    grab = click.x - button.x to click.y - button.y
                    false
                }
                else -> true
            }
        }
        ScreenMouseEvents.allowMouseDrag(screen).register { _, click, _, _ ->
            val (grabX, grabY) = grab ?: return@register true
            moveTo(screen, button, (click.x - grabX).toInt(), (click.y - grabY).toInt())
            false
        }
        ScreenMouseEvents.allowMouseRelease(screen).register { _, _ ->
            if (grab == null) return@register true
            grab = null
            saveOffset(screen, button)
            false
        }
    }

    /**
     * Puts [button] where it was dragged to, relative to the menu. Before it was ever dragged it goes above the top
     * left corner of the menu. Low windows have no room above big menus. It then goes next to the menu instead.
     */
    private fun place(screen: AbstractContainerScreen<*>, button: Button) {
        val (left, top) = corner(screen) ?: return
        val config = DataManager.partyFinderConfigState
        val offsetX = config.menuButtonOffsetX
        val offsetY = config.menuButtonOffsetY
        if (offsetX != null && offsetY != null) {
            moveTo(screen, button, left + offsetX, top + offsetY)
            return
        }
        val above = top - BUTTON_HEIGHT - 2
        val right = left + CHEST_WIDTH + 4
        val (x, y) = when {
            above >= 0 -> left to above
            right + BUTTON_WIDTH <= screen.width -> right to top
            else -> left to 0
        }
        button.setPosition(x, y)
    }

    /** Moves [button] to [x] [y] and keeps it inside the screen. */
    private fun moveTo(screen: AbstractContainerScreen<*>, button: Button, x: Int, y: Int) {
        button.setPosition(
            x.coerceIn(0, (screen.width - BUTTON_WIDTH).coerceAtLeast(0)),
            y.coerceIn(0, (screen.height - BUTTON_HEIGHT).coerceAtLeast(0))
        )
    }

    /** Saves where [button] is relative to the top left corner of the menu. */
    private fun saveOffset(screen: AbstractContainerScreen<*>, button: Button) {
        val (left, top) = corner(screen) ?: return
        val config = DataManager.partyFinderConfigState
        config.menuButtonOffsetX = button.x - left
        config.menuButtonOffsetY = button.y - top
        config.save()
    }

    private fun turnOffButtons() {
        val config = DataManager.partyFinderConfigState
        config.menuButtons = false
        config.save()
        Chat.chat("§6[SBO] §eSBO buttons in Hypixel menus are hidden. You can turn them back on in the settings of /sbopf.")
    }

    private fun items(screen: AbstractContainerScreen<*>): List<Slot> {
        val own = mc.player?.inventory
        return screen.menu.slots.filter { it.container !== own && !it.item.isEmpty }
    }

    // The screen's position fields are protected, so it is calculated the same way the screen does it
    private fun corner(screen: AbstractContainerScreen<*>): Pair<Int, Int>? {
        val rows = (screen.menu as? ChestMenu)?.rowCount ?: return null
        return (screen.width - CHEST_WIDTH) / 2 to (screen.height - CHEST_BASE_HEIGHT - rows * SLOT_SIZE) / 2
    }
}
