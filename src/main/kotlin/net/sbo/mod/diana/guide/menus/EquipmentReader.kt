package net.sbo.mod.diana.guide.menus

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.ItemStack
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.diana.guide.GuideApi
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.TickScheduler.sleep
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.TickEvent
import net.sbo.mod.utils.events.impl.guis.GuiOpenEvent

/**
 * Reads the worn equipment (necklace, cloak, belt and bracelet) from "Stats & Equipment" (/stats) and "Your Equipment
 * and Stats" (/equipment). The SBO profile shows equipment only a few minutes later, so an item that was just bought
 * and put on would count as missing until then. The Loadout scan treats these items like the ones in the inventory.
 * They are kept until the game closes. They only count while they are newer than the SBO profile, see [newer].
 * A right click on an equipment piece puts it on with "You equipped a Mythos Necklace!" in chat. That piece is found
 * among the items held shortly before and counts as worn too, see [equipped].
 */
internal object EquipmentReader {
    private const val MENU_ITEMS_DELAY_MS = 500L
    private const val HELD_KEEP_MS = 5000L
    private val TITLES = listOf("Stats & Equipment", "Your Equipment")
    private val EQUIPPED = Regex("^You equipped an? (.+)!$")

    /** The items held in the main hand during the last seconds with the time they were last held. */
    private val held = ArrayList<Pair<ItemStack, Long>>()

    /** Pieces put on by a right click with the time of the chat line. */
    private val equippedAt = ArrayList<Pair<ItemStack, Long>>()

    /** The pieces put on by a right click after the SBO profile was fetched. */
    fun equipped(): List<ItemStack> {
        val dataAt = GuideApi.dataAt ?: 0L
        return equippedAt.filter { it.second > dataAt }.map { it.first }
    }

    fun register() {
        Register.onChatMessage(EQUIPPED, noFormatting = true) { _, match ->
            val name = match.groupValues[1].trim()
            val stack = held.lastOrNull { name(it.first) == name }?.first ?: return@onChatMessage
            equippedAt.removeAll { name(it.first) == name }
            equippedAt += stack to System.currentTimeMillis()
        }
    }

    /** Keeps a copy of the main hand item so the piece is still known after it left the hand. */
    @SboEvent
    fun onTick(event: TickEvent) {
        val now = System.currentTimeMillis()
        held.removeAll { now - it.second > HELD_KEEP_MS }
        val stack = mc.player?.mainHandItem?.takeIf { !it.isEmpty } ?: return
        held.removeAll { ItemStack.matches(it.first, stack) }
        held += stack.copy() to now
    }

    private fun name(stack: ItemStack): String = stack.hoverName.string.removeFormatting().trim()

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
