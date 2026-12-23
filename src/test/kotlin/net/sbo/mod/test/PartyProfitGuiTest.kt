package net.sbo.mod.test

import net.sbo.mod.diana.PartyProfit
import net.sbo.mod.diana.PartySettings
import net.sbo.mod.guis.PartyProfitGui.calculator
import net.sbo.weaveui.core.UiRoot
import net.sbo.weaveui.core.css.Origin
import net.sbo.weaveui.core.css.Stylesheet
import net.sbo.weaveui.core.dom.VComponent
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.layout.FontMetrics
import net.sbo.weaveui.core.layout.TextMeasurer
import net.sbo.weaveui.core.layout.TextStyle
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PartyProfitGuiTest {
    @Test
    fun selectAndFilter() {
        val font = object : TextMeasurer {
            override fun width(text: String, style: TextStyle) = text.length * 5f
            override fun metrics(style: TextStyle) = FontMetrics(7f, 2f, 9f)
        }
        fun css(path: String, origin: Origin = Origin.AUTHOR) =
            Stylesheet.parse(javaClass.getResource(path)!!.readText(), path, origin)
        val root = UiRoot(font, listOf(css("/assets/weaveui/css/ua.css", Origin.USER_AGENT),
            css("/assets/sbo/ui/confirm/confirm.css"), css("/assets/sbo/ui/partyprofit.css")))
        val app = component("TestCalculator") {
            calculator(PartySettings(700.0, 49.5), "test") { PartyProfit(it, 0.3) { 1000L } }
        }
        root.render(VComponent(app, Unit, null))
        fun frame() = root.frame(800f, 600f)
        frame()
        val body = root.document.body
        fun click(selector: String) {
            val r = body.querySelector(selector)!!.getBoundingClientRect()
            val x = r.x + r.width / 2
            val y = r.y + r.height / 2
            root.input.mouseDown(x, y, 0)
            root.input.mouseUp(x, y, 0)
            frame()
        }
        fun selected() = body.querySelector(".pp-selected")!!.querySelectorAll(".pp-cell").map { it.children.single().textContent }
        assertEquals(11, body.querySelectorAll(".pp-input").size)
        assertEquals(7, body.querySelectorAll(".pp-row").size)
        assertTrue(selected().contains("519"))
        click(".pp-results .pp-on")
        assertEquals(3, body.querySelectorAll(".pp-results .pp-on").size)
        assertTrue(!selected().contains("519"))
        click("button.pp-row")
        assertTrue(selected().contains("Solo"))
        root.frame(400f, 300f)
        val panel = body.querySelector(".pp-results")!!.getBoundingClientRect()
        assertTrue(panel.x >= 0 && panel.x + panel.width <= 400)
    }
}
