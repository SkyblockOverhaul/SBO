package net.sbo.mod.test

import net.sbo.mod.utils.overlay.WeaveUIOverlay
import net.sbo.mod.utils.overlay.HUD_HAS_SPADE
import net.sbo.mod.utils.overlay.HUD_IN_HUB
import net.sbo.mod.utils.overlay.Overlay
import net.sbo.mod.utils.overlay.OverlayTextLine
import net.sbo.mod.utils.overlay.mustHaveSpade
import net.sbo.mod.utils.overlay.onlyInHub
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HudConditionsTest {
    @Test
    fun editorBypassesRuntimeRequirementsButRespectsConfigAndTrackerLook() {
        var enabled = true
        var legacyLook = true
        var hasCrown = true
        val legacy = Overlay("Crown", 0f, 0f, allowedScreens = emptyList())
            .setCondition { enabled && legacyLook }
            .onlyInHub()
            .mustHaveSpade()
            .setExtraCondition { hasCrown }
        val modern = WeaveUIOverlay("Crown", 0f, 0f, allowedScreens = emptyList())
            .setCondition { enabled && !legacyLook }
            .onlyInHub()
            .mustHaveSpade()
            .setExtraCondition { hasCrown }

        for (unmetRequirements in listOf(0, HUD_IN_HUB, HUD_HAS_SPADE, HUD_IN_HUB or HUD_HAS_SPADE)) {
            for (editing in listOf(false, true)) {
                legacy.updateConditions(unmetRequirements, editing)
                modern.updateConditions(unmetRequirements, editing)
                assertEquals(unmetRequirements == 0 || editing, legacy.checkCondition(editing))
                assertFalse(modern.checkCondition(editing))
            }
        }

        legacyLook = false
        hasCrown = false
        legacy.updateConditions(0, editing = true)
        modern.updateConditions(0, editing = false)
        assertFalse(legacy.checkCondition(false))
        assertFalse(modern.checkCondition(false))
        modern.updateConditions(0, editing = true)
        assertTrue(modern.checkCondition(true))
        // Opening chat before the next condition refresh must drop the editor bypass immediately.
        assertFalse(modern.checkCondition(false))

        enabled = false
        modern.updateConditions(0, editing = true)
        assertFalse(modern.checkCondition(true))
    }

    @Test
    fun lineConditionsRefreshOnInsertionAndBeforeTheOverlayBecomesVisible() {
        var configChecks = 0
        var lineChecks = 0
        var showLine = false
        val overlay = Overlay("Lines", 0f, 0f, allowedScreens = emptyList())
            .setCondition {
                configChecks++
                true
            }
            .onlyInHub()
        val line = OverlayTextLine("Conditional").setCondition {
            lineChecks++
            showLine
        }

        overlay.addLine(line)
        assertFalse(line.checkCondition())
        assertEquals(1, lineChecks)

        showLine = true
        overlay.updateConditions(HUD_IN_HUB, editing = false)
        assertFalse(overlay.checkCondition(false))
        assertEquals(1, lineChecks)
        assertEquals(1, configChecks)

        overlay.updateConditions(HUD_HAS_SPADE, editing = false)
        assertTrue(overlay.checkCondition(false))
        assertTrue(line.checkCondition())
        assertEquals(2, lineChecks)
        assertEquals(2, configChecks)

        showLine = false
        overlay.setLines(listOf(line))
        assertFalse(line.checkCondition())
        showLine = true
        overlay.updateConditions(HUD_IN_HUB, editing = true)
        assertTrue(overlay.checkCondition(true))
        assertTrue(line.checkCondition())
    }
}
