package net.sbo.mod.test

import net.sbo.mod.customizer.data.CustomizerEffect
import net.sbo.mod.customizer.data.CustomizerPart
import net.sbo.mod.customizer.render.CustomizerRecolor
import net.sbo.mod.customizer.data.PartColor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CustomizerColoredTest {
    private val pulse = PartColor("000000", "ffffff", effect = CustomizerEffect.PULSE)

    @Test
    fun animatedPulseMergesRunsButIsolatesFormattingAndSurrogates() {
        val line = CustomizerRecolor.colored("AB§aCD🐈EF§", pulse, CustomizerPart.STAT, animate = true)
        assertEquals(listOf("AB", "§", "aCD", "\uD83D", "\uDC08", "EF", "§"), line.siblings.map { it.string })
    }

    @Test
    fun pausedPulseKeepsGradientBoundaries() {
        val line = CustomizerRecolor.colored("AB", pulse, CustomizerPart.STAT, animate = false)
        assertEquals(listOf(0, 0xffffff), line.siblings.map { it.style.color?.value })
    }
}
