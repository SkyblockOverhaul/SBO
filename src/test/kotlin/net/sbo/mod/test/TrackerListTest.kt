package net.sbo.mod.test

import net.minecraft.ChatFormatting
import net.sbo.weaveui.core.UiRoot
import net.sbo.weaveui.core.css.Origin
import net.sbo.weaveui.core.css.Stylesheet
import net.sbo.weaveui.core.dom.Element
import net.sbo.weaveui.core.dom.VComponent
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.layout.FontMetrics
import net.sbo.weaveui.core.layout.TextMeasurer
import net.sbo.weaveui.core.layout.TextStyle
import net.sbo.mod.diana.achievements.AchievementManager
import net.sbo.mod.overlays.ArchfiendTracker
import net.sbo.mod.overlays.ScrollList
import net.sbo.mod.overlays.trackerGrid
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.utils.TextUtil.removeFormatting
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TrackerListTest {
    @Test
    fun scrollingStaysInsideTheList() {
        val items = (1..31).toList()
        val scroll = ScrollList()
        assertEquals((1..10).toList(), scroll.window(items, 10, "a").shown)
        assertEquals("1-10 of 31", scroll.window(items, 10, "a").position)
        scroll.scroll(1.0, 10)
        assertEquals("1-10 of 31", scroll.window(items, 10, "a").position)
        scroll.scroll(-1.0, 10)
        assertEquals("4-13 of 31", scroll.window(items, 10, "a").position)
        // The last page is full too
        scroll.scroll(-50.0, 10)
        assertEquals((22..31).toList(), scroll.window(items, 10, "a").shown)
        // And one step back moves right away
        scroll.scroll(1.0, 10)
        assertEquals("19-28 of 31", scroll.window(items, 10, "a").position)
        // Less items than the limit, another sort
        assertNull(scroll.window(items.take(8), 10, "a").position)
        scroll.window(items, 10, "a")
        scroll.scroll(-2.0, 10)
        assertEquals("1-10 of 31", scroll.window(items, 10, "b").position)
        // Part steps of a touchpad add up
        repeat(4) { scroll.scroll(-0.25, 10) }
        assertEquals("4-13 of 31", scroll.window(items, 10, "b").position)
        // Never skips an item
        val single = ScrollList()
        single.window(items, 1, "a")
        single.scroll(-1.0, 1)
        assertEquals(listOf(2), single.window(items, 1, "a").shown)
    }

    @Test
    fun wheelOnlyStopsHereWhenTheListIsTooLong() {
        fun list(size: Int) = ScrollList().apply { window(items = (1..size).toList(), limit = 10, order = "a") }
        for (size in listOf(0, 10)) {
            assertFalse(list(size).scroll(-1.0, 10), "$size items")
            assertFalse(list(size).scroll(0.25, 10), "$size items")
        }
        // Also at the end of the list, and for the parts of a step that move nothing yet
        val scroll = list(11)
        repeat(4) { assertTrue(scroll.scroll(-0.25, 10)) }
        assertEquals("2-11 of 11", scroll.window((1..11).toList(), 10, "a").position)
        assertTrue(scroll.scroll(-1.0, 10))
        // A wheel turned over a list that fits is not caught up on once it is too long
        val grows = list(10)
        repeat(8) { grows.scroll(-1.0, 10) }
        assertEquals("1-10 of 11", grows.window((1..11).toList(), 10, "a").position)
    }

    // Like the Minecraft font: most characters are 6px wide, some are narrow
    private val font = object : TextMeasurer {
        override fun width(text: String, style: TextStyle): Float = text.sumOf { measure(it) }.toFloat()
        override fun metrics(style: TextStyle) = FontMetrics(7f, 2f, 9f)
    }
    private fun measure(char: Char): Int = if (char in " .,:il") 3 else 6
    private fun measure(text: String): Int = text.sumOf(::measure)

    private fun css(path: String, origin: Origin) =
        Stylesheet.parse(javaClass.getResource(path)!!.readText(), path, origin)

    private fun layout(content: NodeBuilder.() -> Unit): Element {
        val root = UiRoot(font, listOf(css("/assets/weaveui/css/ua.css", Origin.USER_AGENT), css("/assets/sbo/ui/tracker/tracker.css", Origin.AUTHOR)))
        val hud = component("Hud") { div(className = "weaveui-hud") { div(className = "tracker archfiend") { content() } } }
        root.render(VComponent(hud, Unit, null))
        root.frame(1000f, 1000f)
        return root.document.body
    }

    private fun item(name: String, doubled: Int, deleted: Int, price: Long) =
        ArchfiendTracker.Item("archfiend:$name", false, name, ChatFormatting.GOLD, doubled, deleted, price)

    private val items = listOf(
        item("Looting VII", 0, 1, 27_300_000), item("Chimera I", 3, 6, 23_100_000),
        item("Daedalus Stick", 2, 0, 500_000), item("Hilt of Revelations", 44, 43, 163_000),
        item("Enchanted Ancient Claw", 105, 106, 121_000), item("Enchanted Gold Ingot", 1397, 1360, 12_400),
        item("Poisonous Potato", 6, 11, 12),
    )

    @Test
    fun columnsLineUp() {
        for ((coins, compact) in listOf(true to false, false to false, true to true, false to true)) {
            val rows = items.map { ArchfiendTracker.row(it, coins, compact) }
            val body = layout {
                trackerGrid(rows)
                trackerGrid(ArchfiendTracker.totals(ArchfiendTracker.Sum(1749, 1716, 127_900_000, 272_100_000)))
            }
            val box = body.querySelector(".tracker")!!.getBoundingClientRect()
            val grids = body.querySelectorAll(".tracker-grid")
            grids.forEach { grid ->
                val cells = grid.querySelectorAll(".tracker-cell").map { it.getBoundingClientRect() }
                val columns = grid.querySelectorAll(".first").let { cells.size / it.size }
                for (column in 0 until columns) {
                    val edges = cells.filterIndexed { i, _ -> i % columns == column }.map { if (column == 0) it.x else it.right }
                    assertEquals(1, edges.distinct().size, "column $column: $edges")
                }
                // The numbers of the items and the totals end at the same place, the right side of the box
                assertEquals(box.right - 6f, cells.last().right)
                assertEquals(listOf(9f), cells.map { it.height }.distinct())
            }
        }
    }

    @Test
    fun scrollingKeepsTheSize() {
        val rows = items.map { ArchfiendTracker.row(it, true) }
        val widest = ArchfiendTracker.widest(rows, ::measure)
        val sizes = (0..5).map { first ->
            layout { trackerGrid(rows.drop(first).take(2), widest) }.querySelector(".tracker")!!.getBoundingClientRect()
        }
        assertEquals(1, sizes.map { it.width to it.height }.distinct().size, "$sizes")
        val all = layout { trackerGrid(rows) }.querySelector(".tracker")!!.getBoundingClientRect()
        assertEquals(all.width, sizes.first().width)
        assertTrue(sizes.first().height < all.height)
    }

    @Test
    fun compactShowsWhatIsLeft() {
        fun cells(doubled: Int, deleted: Int, coins: Boolean = true) =
            ArchfiendTracker.row(item("Chimera I", doubled, deleted, 23_000_000), coins, compact = true).cells.drop(1).map { it.text to it.className }
        assertEquals(listOf("+1" to "tracker-value gain-count", "+23.0m" to "tracker-coins"), cells(8, 7))
        assertEquals(listOf("-1" to "tracker-value loss-count", "-23.0m" to "tracker-coins loss"), cells(6, 7))
        assertEquals(listOf("0" to "tracker-extra", "" to "tracker-coins"), cells(3, 3))
        assertEquals(listOf("+1" to "tracker-value gain-count"), cells(8, 7, coins = false))

        val details = ArchfiendTracker.details(item("Chimera I", 8, 7, 23_000_000)).removeFormatting().split("\n")
        assertEquals(listOf("Chimera I", "Doubled: 8x (+184.0m)", "Deleted: 7x (-161.0m)", "Profit: +23.0m", "Current price: 23.0m"), details)
    }

    @Test
    fun helmetAchievementsUseNetValueAcrossAllDrops() {
        fun achievement(gained: Long, lost: Long): Int? {
            val items = listOf(item("A", 1, 0, gained), item("B", 0, 1, lost).copy(hidden = true))
            return AchievementManager.archfiendAchievement(ArchfiendTracker.Sum.of(items).profit)
        }

        assertNull(achievement(2_000_000_000, 2_000_000_000))
        assertNull(achievement(1_500_000_000, 500_000_001))
        assertNull(achievement(500_000_001, 1_500_000_000))
        assertEquals(137, achievement(1_500_000_000, 500_000_000))
        assertEquals(138, achievement(500_000_000, 1_500_000_000))
        assertEquals(137, achievement(4_000_000_000, 2_000_000_000))
        assertEquals(138, achievement(2_000_000_000, 4_000_000_000))
    }

    @Test
    fun totalsAndOrderCountItems() {
        val items = listOf(item("A", 3, 1, 10), item("B", 1, 5, 20))
        val sum = ArchfiendTracker.Sum.of(items)
        assertEquals(ArchfiendTracker.Sum(4, 6, 50, 110), sum)
        assertEquals(-60, sum.profit)
        fun order(sort: Trackers.ArchfiendSort, compact: Boolean = false) = items.sortedWith(ArchfiendTracker.order(sort, compact)).joinToString("") { it.name }
        assertEquals("BA", order(Trackers.ArchfiendSort.PRICE_DESC))
        assertEquals("BA", order(Trackers.ArchfiendSort.AMOUNT_DESC))
        assertEquals("AB", order(Trackers.ArchfiendSort.AMOUNT_DESC, compact = true))
        assertEquals("AB", order(Trackers.ArchfiendSort.DOUBLED))
    }
}
