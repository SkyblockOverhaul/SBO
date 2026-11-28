package net.sbo.mod.diana.guide.menus

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.ItemStack
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.diana.guide.GuideApi
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.events.TickScheduler.sleep
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.guis.GuiOpenEvent

/**
 * Reads the worn equipment (necklace, cloak, belt and bracelet) from "Stats & Equipment" (/stats) and "Your Equipment
 * and Stats" (/equipment). The SBO profile shows equipment only a few minutes later, so an item that was just bought
 * and put on would count as missing until then. The Loadout scan treats these items like the ones in the inventory.
 * They are kept until the game closes. They only count while they are newer than the SBO profile, see [newer].
 */
internal object EquipmentReader {
    private const val MENU_ITEMS_DELAY_MS = 500L
    private val TITLES = listOf("Stats & Equipment", "Your Equipment")

    /** Every item of the last read menu, the player inventory left out. */
    @Volatile
    var items: List<ItemStack> = emptyList()
        private set

    @Volatile
    var readAt: Long? = null
        private set

    /** True when the menu was read after the SBO profile was fetched, so its equipment is the newer one. */
    fun newer(): Boolean {
        val at = readAt ?: return false
        return GuideApi.dataAt?.let { at > it } ?: true
    }

    /** The items arrive a moment after the menu opens. */
    @SboEvent
    fun onMenuOpen(event: GuiOpenEvent) {
        val screen = event.screen as? AbstractContainerScreen<*> ?: return
        val title = screen.title.string.removeFormatting()
        if (TITLES.none { title.startsWith(it) }) return
        sleep(MENU_ITEMS_DELAY_MS) { read(screen) }
    }

    private fun read(screen: AbstractContainerScreen<*>) {
        val own = mc.player?.inventory
        val found = screen.menu.slots.filter { it.container !== own && !it.item.isEmpty }.map { it.item.copy() }
        if (found.isEmpty()) return
        items = found
        readAt = System.currentTimeMillis()
    }
}
