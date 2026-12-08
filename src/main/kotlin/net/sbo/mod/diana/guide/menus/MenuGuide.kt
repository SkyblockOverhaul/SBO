package net.sbo.mod.diana.guide.menus

import com.mojang.blaze3d.platform.InputConstants
import kotlin.math.PI
import kotlin.math.sin
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.Slot
import net.sbo.guilib.fabric.GuiLib
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.TickEvent
import net.sbo.mod.utils.events.impl.guis.GuiKeyEvent
import net.sbo.mod.utils.events.impl.guis.GuiPostRenderEvent
import net.sbo.mod.utils.game.ItemLookup
import net.sbo.mod.utils.time.TimeUtil

/**
 * A way through Hypixel menus to a page the guide reads.
 *
 * @property name what the way does like "Update Magic Find". It heads the panel next to the menu
 * @property command the command that opens the first menu without the slash
 * @property steps per menu title the name of the item to click next
 * @property target the title of the page at the end
 * @property offToggles buttons on the target page that should be off. They are highlighted while their lore says
 * "Enabled: ON"
 * @property fixes buttons on the target page that are highlighted while their lore is wrong
 * @property nextPage the name of the item that turns to the next page. It is highlighted on every page once nothing
 * else is wrong
 */
internal class MenuPath(
    val name: String,
    val command: String,
    val steps: List<Pair<String, String>>,
    val target: String,
    val offToggles: List<String> = emptyList(),
    val fixes: List<MenuFix> = emptyList(),
    val nextPage: String? = null
)

/**
 * A button on the target page that has to be set first.
 *
 * @property item part of the item name
 * @property wrong true when the cleaned lore lines show the wrong setting
 */
internal class MenuFix(val item: String, val wrong: (List<String>) -> Boolean)

/**
 * Shows the player the way to a menu page. The button in the guide runs the command and then the item to click next is
 * outlined on every page until the target page is open. SBO never clicks for the player. Hypixel builds the pages on
 * the server so they can not be opened directly.
 */
internal object MenuGuide {
    private const val TIMEOUT_MS = 2 * 60 * 1000L
    private const val CHEST_WIDTH = 176
    private const val CHEST_BASE_HEIGHT = 114
    private const val SLOT_SIZE = 18
    private const val OUTLINE = 0xFF55FF55.toInt()
    private const val FILL_RGB = 0x55FF55
    private const val FILL_MIN_ALPHA = 0x30
    private const val FILL_MAX_ALPHA = 0x90
    private const val PULSE_MS = 900.0

    val MAGIC_FIND = MenuPath(
        "Update Magic Find",
        "stats",
        listOf("Stats & Equipment" to "Miscellaneous Stats", "Your Stats Breakdown" to "Magic Find", "Magic Find" to "Flat Bonuses"),
        "Magic Find ➜ Flat Bonuses",
        listOf("Group By Category", "Flatten Stats Menu")
    )

    val TRACKING = MenuPath(
        "Update Tracking",
        "stats",
        listOf("Stats & Equipment" to "Miscellaneous Stats", "Your Stats Breakdown" to "Tracking", "Tracking" to "Flat Bonuses"),
        "Tracking ➜ Flat Bonuses",
        listOf("Group By Category", "Flatten Stats Menu")
    )

    val AUTOPET = MenuPath("Read Autopet", "pets", listOf("Pets" to "Autopet"), "Autopet")

    /** The Mythological Creatures page has the Bestiary Magic Find of every Diana mob, see [BestiaryReader]. */
    val BESTIARY = MenuPath("Read Bestiary", "bestiary", listOf("Bestiary" to "Mythological Creatures"), "Mythological Creatur")

    /** The event tasks list the Carnival perks and the Year of the Witch stews, see [EventTasksReader]. */
    val EVENT_TASKS = MenuPath(
        "Read Event Tasks",
        "sblevel",
        listOf("SkyBlock Leveling" to "Ways to Level Up", "Ways to Level Up" to "Event Tasks"),
        "Tasks ➜ Event"
    )

    /** Advanced Mode on shows every attribute. Then every page is turned once. The Filter is always None on open. */
    val ATTRIBUTES = MenuPath(
        "Update Attributes",
        "attributemenu",
        emptyList(),
        "Attribute Menu",
        fixes = listOf(MenuFix("Advanced Mode") { lore -> lore.none { it.contains("Toggled: ON") } }),
        nextPage = "Next Page"
    )

    private const val FIRST_MENU_WAIT_MS = 5000L
    private const val GO_BACK = "Go Back"
    private const val PAGE_SWITCH_MS = 500L
    private val PAGE = Regex("""\((\d+)/(\d+)\)""")

    private var active: MenuPath? = null
    private var onLeave: (() -> Unit)? = null
    private var closedByKey = false
    private var startedAt = 0L
    private var menuSeen = false
    private var leftAt = 0L

    /** How far the way got. The panel next to the menu shows it, see [MenuGuidePanel]. */
    internal val progress = RouteProgress()

    /**
     * Closes the guide and opens the first menu of [path]. [onLeave] runs once the player closes the menus again, also
     * after the highlight is done. It reopens the guide where it was. It does not run when the first menu never opened.
     */
    fun start(path: MenuPath, onLeave: (() -> Unit)? = null) {
        begin(path, onLeave)
        Chat.command(path.command)
    }

    /** Closes the guide and runs [command] without any highlight. [onLeave] runs like in [start]. */
    fun follow(command: String, onLeave: () -> Unit) {
        begin(null, onLeave)
        Chat.command(command)
    }

    private fun begin(path: MenuPath?, onLeave: (() -> Unit)?) {
        active = path
        this.onLeave = onLeave
        closedByKey = false
        startedAt = TimeUtil.currentTimeMillis()
        menuSeen = false
        leftAt = 0L
        progress.reset()
        GuiLib.close()
    }

    /**
     * The way ends when the player leaves the menus. A sign like the custom amount of the bazaar counts as a menu. Otherwise a later /stats or /pets typed by hand would still be
     * highlighted. Before the first menu arrives the server gets a few seconds to open it. A short moment without a
     * menu between two pages does not end it.
     */
    @SboEvent
    fun onTick(event: TickEvent) {
        if (active == null && onLeave == null) return
        val now = TimeUtil.currentTimeMillis()
        if (mc.gui.screen() is AbstractContainerScreen<*> || mc.gui.screen() is AbstractSignEditScreen) {
            menuSeen = true
            leftAt = 0L
            return
        }
        if (menuSeen && leftAt == 0L) leftAt = now
        val left = menuSeen && (closedByKey || now - leftAt > PAGE_SWITCH_MS)
        val waitedTooLong = !menuSeen && now - startedAt > FIRST_MENU_WAIT_MS
        if (!left && !waitedTooLong) return
        active = null
        closedByKey = false
        val back = onLeave
        onLeave = null
        progress.reset()
        if (left) back?.invoke()
    }

    /** The way that is followed right now. Null without one. */
    internal val current: MenuPath? get() = active

    /**
     * Escape on a menu closes it for sure, so the way ends on the next tick without the wait for a page switch.
     */
    @SboEvent
    fun onKey(event: GuiKeyEvent) {
        if (onLeave == null && active == null) return
        if (event.key == InputConstants.KEY_ESCAPE && event.screen is AbstractContainerScreen<*>) closedByKey = true
    }

    /**
     * The items of a page arrive a moment after it opens. Until they and every fix button are there nothing is decided,
     * otherwise an empty page would look done. The way never ends on the target page, the player can still click
     * somewhere else and needs the way back. It ends when the player leaves the menus.
     * After a wrong click the page is not on the way or lacks the item to click. Then the "Go Back" arrow of the menu is
     * outlined until the way goes on.
     */
    @SboEvent
    fun onRender(event: GuiPostRenderEvent) {
        val path = active ?: return
        if (TimeUtil.currentTimeMillis() - startedAt > TIMEOUT_MS) {
            active = null
            return
        }
        val screen = event.screen as? AbstractContainerScreen<*> ?: return
        val view = view(path, screen) ?: return
        progress.update(path, view)
        view.highlights.forEach { highlight(event, screen, it) }
    }

    /**
     * What the open page means for the way. Null while its items or fix buttons are not there yet, then nothing is
     * decided.
     */
    internal fun view(path: MenuPath, screen: AbstractContainerScreen<*>): PageView? {
        val title = screen.title.string.removeFormatting()
        val own = mc.player?.inventory
        val items = screen.menu.slots.filter { it.container !== own && !it.item.isEmpty }
        if (items.isEmpty()) return null
        fun named(name: String) = items.filter { it.item.hoverName.string.removeFormatting().contains(name) }
        if (title.contains(path.target)) {
            if (path.fixes.any { named(it.item).isEmpty() }) return null
            val on = path.offToggles.flatMap(::named).filter { slot ->
                ItemLookup(slot.item).cleanLoreList.any { it.contains("Enabled: ON") }
            }
            val wrong = path.fixes.flatMap { fix ->
                named(fix.item).filter { slot -> fix.wrong(ItemLookup(slot.item).cleanLoreList.map { it.trim() }) }
            }
            val settled = on.isEmpty() && wrong.isEmpty()
            val next = if (settled) path.nextPage?.let { named(it).firstOrNull() } else null
            val page = PAGE.find(title)
            return PageView(
                step = path.steps.size,
                highlights = on + wrong + listOfNotNull(next),
                onTarget = true,
                settled = settled,
                toFix = (on + wrong).map { it.item.hoverName.string.removeFormatting().trim() },
                page = page?.groupValues?.get(1)?.toIntOrNull(),
                pageCount = page?.groupValues?.get(2)?.toIntOrNull()
            )
        }
        val index = path.steps.indexOfLast { title.contains(it.first) }
        val next = path.steps.getOrNull(index)?.second?.let { named(it).firstOrNull() }
        return PageView(
            step = index.takeIf { it >= 0 && next != null },
            highlights = listOfNotNull(next ?: named(GO_BACK).firstOrNull())
        )
    }

    private fun highlight(event: GuiPostRenderEvent, screen: AbstractContainerScreen<*>, slot: Slot) {
        val rows = (screen.menu as? ChestMenu)?.rowCount ?: return
        val left = (screen.width - CHEST_WIDTH) / 2 + slot.x
        val top = (screen.height - CHEST_BASE_HEIGHT - rows * SLOT_SIZE) / 2 + slot.y
        highlight(event, left - 1, top - 1, left + 17, top + 17)
    }

    /** A translucent fill that pulses over the slot and a 2 pixel frame around it, so it stands out on any menu. */
    private fun highlight(event: GuiPostRenderEvent, x0: Int, y0: Int, x1: Int, y1: Int) {
        val ctx = event.context
        val pulse = (sin(TimeUtil.currentTimeMillis() / PULSE_MS * 2 * PI) + 1) / 2
        val alpha = (FILL_MIN_ALPHA + pulse * (FILL_MAX_ALPHA - FILL_MIN_ALPHA)).toInt()
        ctx.fill(x0 + 1, y0 + 1, x1 - 1, y1 - 1, alpha shl 24 or FILL_RGB)
        ctx.fill(x0 - 1, y0 - 1, x1 + 1, y0 + 1, OUTLINE)
        ctx.fill(x0 - 1, y1 - 1, x1 + 1, y1 + 1, OUTLINE)
        ctx.fill(x0 - 1, y0 - 1, x0 + 1, y1 + 1, OUTLINE)
        ctx.fill(x1 - 1, y0 - 1, x1 + 1, y1 + 1, OUTLINE)
    }
}
