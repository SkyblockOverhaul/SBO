package net.sbo.mod.test

import net.sbo.mod.customizer.gui.supporters.BlacklistPanel
import net.sbo.mod.customizer.gui.supporters.BlacklistProps
import net.sbo.mod.utils.data.configs.sbo.CustomizerScope
import net.sbo.weaveui.core.UiRoot
import net.sbo.weaveui.core.css.Origin
import net.sbo.weaveui.core.css.Stylesheet
import net.sbo.weaveui.core.dom.VComponent
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.layout.FontMetrics
import net.sbo.weaveui.core.layout.TextMeasurer
import net.sbo.weaveui.core.layout.TextStyle
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BlacklistLayoutTest {
    @Test
    fun addAndSavedRowsShareColumns() {
        val font = object : TextMeasurer {
            override fun width(text: String, style: TextStyle) = text.length * 6f
            override fun metrics(style: TextStyle) = FontMetrics(7f, 2f, 9f)
        }
        fun css(path: String, origin: Origin) = Stylesheet.parse(javaClass.getResource(path)!!.readText(), path, origin)
        val sheets = listOf(css("/assets/weaveui/css/ua.css", Origin.USER_AGENT), css("/assets/sbo/ui/customizer/customizer.css", Origin.AUTHOR))
        val entries = mapOf("Shards" to CustomizerScope.SENDER_ONLY, "LongUsername1234" to CustomizerScope.OUTSIDE_CHAT)
        for (width in listOf(300, 328, 360)) {
            val root = UiRoot(font, sheets)
            val panel = component("Panel") {
                div(style = "width: ${width}px") { BlacklistPanel(BlacklistProps(entries, null, {}, {})) }
            }
            root.render(VComponent(panel, Unit, null))
            root.frame(1000f, 1000f)
            val body = root.document.body
            for (column in listOf(".cz-blacklist-scope", ".cz-bl-action")) {
                val boxes = body.querySelectorAll(column).map { it.getBoundingClientRect() }
                assertEquals(entries.size + 1, boxes.size)
                assertEquals(1, boxes.map { it.x to it.right }.distinct().size, "$width $column $boxes")
            }
            val input = body.querySelector(".cz-blacklist-input")!!.getBoundingClientRect()
            assertEquals(width.toFloat(), body.querySelector(".cz-bl-row")!!.getBoundingClientRect().width)
            val labels = body.querySelectorAll(".cz-label")
            assertEquals(entries.size, labels.size)
            for (label in labels) {
                val box = label.getBoundingClientRect()
                assertEquals(input.x, box.x)
                assertEquals(input.right, box.right)
            }
        }
    }
}
