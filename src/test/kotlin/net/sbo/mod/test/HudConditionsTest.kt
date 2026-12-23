package net.sbo.mod.test

import net.sbo.mod.utils.overlay.CHAT_SCREEN_FILTER
import net.sbo.mod.utils.overlay.CRAFTING_PLAYER_INVENTORY_FILTER
import net.sbo.mod.utils.overlay.ScreenOverlayCache
import net.sbo.mod.utils.overlay.WeaveUIOverlay
import net.sbo.mod.utils.overlay.HUD_HAS_SPADE
import net.sbo.mod.utils.overlay.HUD_IN_HUB
import net.sbo.mod.utils.overlay.HudElement
import net.sbo.mod.utils.overlay.refreshOverlayConditions
import net.sbo.mod.utils.overlay.Overlay
import net.sbo.mod.utils.overlay.OverlayTextLine
import net.sbo.mod.utils.overlay.mustHaveSpade
import net.sbo.mod.utils.overlay.onlyInHub
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HudConditionsTest {
    @Test
    fun screenCacheKeepsDynamicCandidatesAndDropsDisabledOverlaysOnRefresh() {
        val cache = ScreenOverlayCache()
        val standard = Overlay("Chat", 0f, 0f)
        val inventory = Overlay("Inventory", 0f, 0f, allowedScreens = listOf(CRAFTING_PLAYER_INVENTORY_FILTER))
        val custom = Overlay("Custom", 0f, 0f, allowedScreens = listOf({ false }))
        val gameplay = listOf(custom, inventory, standard)
        assertEquals(listOf(custom, standard), cache.candidatesFor(CHAT_SCREEN_FILTER, gameplay))
        assertTrue(cache.hasCustomFilters)
        assertEquals(listOf(custom, inventory), cache.candidatesFor(CRAFTING_PLAYER_INVENTORY_FILTER, gameplay))
        assertEquals(listOf(custom, standard), cache.candidatesFor(CHAT_SCREEN_FILTER, gameplay))
        assertEquals(listOf(custom), cache.candidatesFor(null, gameplay))
        cache.invalidate()
        assertTrue(cache.candidatesFor(null, listOf(inventory)).isEmpty())
        assertFalse(cache.hasCustomFilters)

        val builtIns = listOf(standard, inventory)
        val shown = cache.candidatesFor(CHAT_SCREEN_FILTER, builtIns)
        assertFalse(cache.hasCustomFilters)
        assertSame(shown, cache.candidatesFor(CHAT_SCREEN_FILTER, builtIns))
        assertEquals(listOf(standard), shown)
    }

    @Test
    fun gameplayListKeepsRegistrationOrderAndExcludesEditorOnlyPreviews() {
        var legacyLook = true
        val legacy = Overlay("Legacy", 0f, 0f).setCondition { legacyLook }
        val hub = Overlay("Hub", 0f, 0f).onlyInHub()
        val modern = WeaveUIOverlay("Modern", 0f, 0f).setCondition { !legacyLook }
        val overlays = listOf(legacy, hub, modern)
        val gameplay = arrayListOf<HudElement>()

        refreshOverlayConditions(overlays, gameplay, 0, editing = false)
        assertEquals(listOf(legacy, hub), gameplay)

        legacyLook = false
        refreshOverlayConditions(overlays, gameplay, HUD_IN_HUB, editing = true)
        assertTrue(hub.checkCondition(editing = true))
        assertEquals(listOf(modern), gameplay)

        refreshOverlayConditions(overlays, gameplay, 0, editing = false)
        assertEquals(listOf(hub, modern), gameplay)
    }

    @Test
    fun gameplayHoverRespectsDynamicScreenFilters() {
        val standard = Overlay("Standard", 0f, 0f)
        assertFalse(standard.allowsUnfilteredHover(null))

        var enabled = false
        val custom = Overlay("Custom", 0f, 0f, allowedScreens = listOf({ it == null && enabled }))
        assertFalse(custom.allowsUnfilteredHover(null))
        enabled = true
        assertTrue(custom.allowsUnfilteredHover(null))
    }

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
