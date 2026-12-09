package net.sbo.mod.diana.guide.menus

import kotlinx.serialization.Serializable
import kotlinx.serialization.serializer
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.ItemStack
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.diana.guide.GearScan
import net.sbo.mod.diana.guide.GuideApi
import net.sbo.mod.diana.guide.ProfileSaved
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.TickEvent
import net.sbo.mod.utils.game.ItemLookup
import net.sbo.mod.utils.game.hasSameItemAndComponents
import net.sbo.mod.utils.time.TimeUtil

/** A worn equipment piece with what the Loadout needs from it. */
@Serializable
internal data class WornPiece(
    val id: String,
    val lore: List<String> = emptyList(),
    val enchants: Map<String, Int> = emptyMap(),
    val reforge: String? = null,
    val recomb: Boolean = false,
    val scroll: String? = null,
    val name: String = ""
)

/** A piece put on by a right click at [at]. */
@Serializable
internal data class EquipRead(val piece: WornPiece, val at: Long)

/**
 * What the equipment menus and the equip chat lines showed on one profile.
 *
 * @property menu every piece of the last equipment menu read. Null before the first read
 * @property menuAt when [menu] was read
 * @property equips the pieces put on by a right click, one per item id
 */
@Serializable
internal data class WornState(
    val menu: List<WornPiece>? = null,
    val menuAt: Long? = null,
    val equips: List<EquipRead> = emptyList()
)

/**
 * The newest known state of one equipment slot.
 *
 * @property piece the worn piece. Null when the newest source shows the slot without a guide piece
 * @property stack the item of the piece when it was seen in this session
 */
internal class WornSlot(val piece: WornPiece?, val stack: ItemStack?)

/**
 * Reads the worn equipment (necklace, cloak, belt and bracelet) from "Stats & Equipment" (/stats) and "Your Equipment
 * and Stats" (/equipment). The menu is read again every few ticks while it is open and once more when it closes, so
 * taking a piece off counts at once.
 * A right click on an equipment piece puts it on with "You equipped a Mythos Necklace!" in chat. That piece is found
 * among the items held shortly before.
 * Both are saved per profile in .sbo so they still count after a restart. For every slot the newest of menu read,
 * right click and SBO profile wins, see [worn].
 */
internal object EquipmentReader {
    private const val READ_EVERY_TICKS = 2
    private const val HELD_KEEP_MS = 5000L
    private const val MAX_EQUIPS = 20
    private val TITLES = listOf("Stats & Equipment", "Your Equipment")
    private val EQUIPPED = Regex("^You equipped an? (.+)!$")

    private val saved = ProfileSaved("equipment.json", serializer<WornState>(), "the worn equipment")

    /** The items held in the main hand during the last seconds with the time they were last held. */
    private val held = ArrayList<Pair<ItemStack, Long>>()

    /** The items of the pieces seen in this session by item id, for the icon and tooltip. */
    private val stacks = HashMap<String, ItemStack>()

    private var ticks = 0
    private var readScreen: AbstractContainerScreen<*>? = null
    private var openScreen: AbstractContainerScreen<*>? = null

    /**
     * The newest state of the slot with the item [ids]. Null when the SBO profile is newer than every menu read and
     * right click, then the profile counts.
     */
    fun worn(ids: Collection<String>): WornSlot? {
        val state = saved.get() ?: return null
        val profileAt = GuideApi.dataAt ?: 0L
        val equip = state.equips.lastOrNull { it.piece.id in ids }?.takeIf { it.at > profileAt }
        val menuAt = state.menuAt?.takeIf { it > profileAt && state.menu != null }
        if (equip == null && menuAt == null) return null
        val piece = if (equip != null && (menuAt == null || equip.at > menuAt)) equip.piece
        else state.menu?.firstOrNull { it.id in ids }
        return WornSlot(piece, piece?.let { stacks[it.id] })
    }

    fun register() {
        Register.onChatMessage(EQUIPPED, noFormatting = true) { _, match ->
            val name = match.groupValues[1].trim()
            val stack = held.lastOrNull { name(it.first) == name }?.first ?: return@onChatMessage
            val piece = piece(stack) ?: return@onChatMessage
            val state = saved.get() ?: WornState()
            val equips = state.equips.filter { it.piece.id != piece.id } + EquipRead(piece, TimeUtil.currentTimeMillis())
            saved.set(state.copy(equips = equips.takeLast(MAX_EQUIPS)))
        }
    }

    /**
     * Keeps a copy of the main hand item so the piece is still known after it left the hand. Reads an open equipment
     * menu every few ticks. When the menu closes its items are read one last time, a piece taken off right before the
     * close still counts.
     */
    @SboEvent
    fun onTick(event: TickEvent) {
        val now = TimeUtil.currentTimeMillis()
        held.removeIf { now - it.second > HELD_KEEP_MS }
        mc.player?.mainHandItem?.takeIf { !it.isEmpty }?.let { stack ->
            val index = held.indexOfLast { (previous, _) ->
                previous.count == stack.count && previous.hasSameItemAndComponents(stack)
            }
            val snapshot = if (index >= 0) held.removeAt(index).first else stack.copy()
            held += snapshot to now
        }
        val screen = mc.gui.screen() as? AbstractContainerScreen<*>
        val title = screen?.title?.string?.removeFormatting()
        if (screen == null || title == null || TITLES.none { title.startsWith(it) }) {
            openScreen?.let(::read)
            openScreen = null
            readScreen = null
            ticks = 0
            return
        }
        if (openScreen !== screen) openScreen?.let(::read)
        openScreen = screen
        if (++ticks % READ_EVERY_TICKS == 0) read(screen)
    }

    /** Saves the pieces of the menu. While the same menu stays open only a change is saved. */
    private fun read(screen: AbstractContainerScreen<*>) {
        val own = mc.player?.inventory
        val items = screen.menu.slots.filter { it.container !== own && !it.item.isEmpty }.map { it.item }
        if (items.isEmpty()) return
        val state = saved.get() ?: WornState()
        val ids = items.mapNotNull { ItemLookup(it).sbId.takeIf(String::isNotEmpty) }
        if (readScreen === screen && state.menu?.map { it.id } == ids) return
        readScreen = screen
        val pieces = items.mapNotNull(::piece)
        saved.set(state.copy(menu = pieces, menuAt = TimeUtil.currentTimeMillis()))
    }

    private fun piece(stack: ItemStack): WornPiece? {
        val lookup = ItemLookup(stack)
        val id = lookup.sbId.takeIf { it.isNotEmpty() } ?: return null
        stacks[id] = stack.copy()
        val upgrades = GearScan.upgrades(lookup)
        return WornPiece(id, lookup.cleanLoreList, lookup.enchantments, upgrades.reforge, upgrades.recomb, upgrades.scroll, upgrades.name)
    }

    private fun name(stack: ItemStack): String = stack.hoverName.string.removeFormatting().trim()
}
