package net.sbo.mod.diana.guide.menus

import kotlinx.serialization.Serializable
import kotlinx.serialization.serializer
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.diana.guide.ProfileSaved
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.events.TickScheduler.sleep
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.guis.GuiOpenEvent
import net.sbo.mod.utils.game.ItemLookup
import net.sbo.mod.utils.time.TimeUtil

/**
 * One task line of the event tasks.
 *
 * @property level the reached level of a perk like 3 in "Diana's Favor (3/3)". Null for a task without levels
 * @property max the highest level of the perk
 */
@Serializable
internal data class TaskRead(val done: Boolean, val level: Int? = null, val max: Int? = null)

@Serializable
internal data class EventTasksState(val tasks: Map<String, TaskRead> = emptyMap(), val readAt: Long? = null)

/**
 * Reads the event tasks of SkyBlock Leveling (/sblevel, Ways to Level Up and then Event Tasks). Every event item lists
 * its tasks as "✔ Name" or "✖ Name". Perk shops add the level like "✔ Diana's Favor (3/3)". That shows the Carnival
 * perks and the Year of the Witch stews, which give Magic Find that /stats does not show.
 *
 * Every read is added to the tasks before. An item with many tasks hides some behind "And 6 more...". Those stay
 * unknown. The read is saved per profile in .sbo/event-tasks.json.
 */
internal object EventTasksReader {
    private const val MENU_ITEMS_DELAY_MS = 500L
    private const val MENU_TITLE = "Tasks"
    private const val MENU_PART = "Event"
    private val LINE = Regex("""^([✔✓✖✗])\s*(.+?)(?:\s+\((\d+)/(\d+)\))?$""")
    private val DONE = setOf('✔', '✓')

    private val saved = ProfileSaved("event-tasks.json", serializer<EventTasksState>(), "event tasks")

    val readAt: Long? get() = saved.get()?.readAt

    /** The task whose name contains [name]. Null when the event tasks were not read or the task was hidden. */
    fun find(name: String): TaskRead? =
        saved.get()?.tasks?.entries?.firstOrNull { it.key.contains(name, ignoreCase = true) }?.value

    /** The items arrive a moment after the menu opens. */
    @SboEvent
    fun onMenuOpen(event: GuiOpenEvent) {
        val screen = event.screen as? AbstractContainerScreen<*> ?: return
        val title = screen.title.string.removeFormatting()
        if (!title.startsWith(MENU_TITLE) || !title.contains(MENU_PART)) return
        sleep(MENU_ITEMS_DELAY_MS) { read(screen) }
    }

    private fun read(screen: AbstractContainerScreen<*>) {
        val own = mc.player?.inventory
        val lines = screen.menu.slots.filter { it.container !== own && !it.item.isEmpty }
            .flatMap { ItemLookup(it.item).cleanLoreList.map(String::trim) }
        val found = lines.mapNotNull { line ->
            val match = LINE.find(line) ?: return@mapNotNull null
            match.groupValues[2].trim() to TaskRead(
                done = match.groupValues[1][0] in DONE,
                level = match.groupValues[3].toIntOrNull(),
                max = match.groupValues[4].toIntOrNull()
            )
        }.toMap()
        if (found.isEmpty()) return
        val before = saved.get() ?: EventTasksState()
        saved.set(before.copy(tasks = before.tasks + found, readAt = TimeUtil.currentTimeMillis()))
    }
}
