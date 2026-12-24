package net.sbo.mod.test

import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket.Entry
import net.minecraft.world.level.GameType
import net.sbo.mod.utils.hubcache.HubIslandFilter
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class HubIslandFilterTest {
    private val area = UUID(0, 1)
    private val other = UUID(0, 2)
    private val filter = HubIslandFilter()

    private fun entry(id: UUID, text: String?) =
        Entry(id, null, false, 0, GameType.SURVIVAL, text?.let { Component.literal(it) }, true, 0, null)

    private fun confirm() = filter.update(listOf(entry(area, " Area: Hub ")))

    @Test
    fun requiresBothLocationAndFreshConfirmation() {
        filter.settingChanged(true)
        confirm()
        assertFalse(filter.active)
        filter.locationChanged(true)
        assertTrue(filter.active)
        filter.reset()
        filter.locationChanged(false)
        filter.locationChanged(true)
        assertFalse(filter.active)
        confirm()
        assertTrue(filter.active)
        filter.locationChanged(false)
        assertFalse(filter.active)
    }

    @Test
    fun revokedConfirmationCannotBeRestoredBySettingsOrStaleLocation() {
        filter.locationChanged(true)
        confirm()
        assertFalse(filter.active)
        filter.settingChanged(true)
        assertTrue(filter.active)
        filter.settingChanged(false)
        assertFalse(filter.active)
        filter.settingChanged(true)
        filter.update(listOf(entry(other, "Coins: 10")))
        filter.remove(listOf(other))
        assertTrue(filter.active)
        filter.remove(listOf(area))
        assertFalse(filter.active)
        filter.settingChanged(false)
        filter.settingChanged(true)
        assertFalse(filter.active)
        confirm()
        filter.update(listOf(entry(area, null)))
        assertFalse(filter.active)
    }

    @Test
    fun conflictingAreaDisablesFilteringBeforeTabRebuild() {
        filter.settingChanged(true)
        filter.locationChanged(true)
        confirm()
        filter.update(listOf(entry(other, "Area: The Park")))
        assertFalse(filter.active)
        val mixed = listOf(entry(area, "Area: Hub"), entry(other, "Area: The Park"))
        filter.update(mixed)
        assertFalse(filter.active)
        filter.update(mixed.reversed())
        assertFalse(filter.active)
    }
}
