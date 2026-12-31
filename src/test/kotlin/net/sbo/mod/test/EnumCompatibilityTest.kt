package net.sbo.mod.test

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import net.sbo.mod.diana.DianaDropChances
import net.sbo.mod.diana.GriffinRarity
import net.sbo.mod.guis.events.ChartPoint
import net.sbo.mod.guis.events.ChartView
import net.sbo.mod.guis.events.EventSort
import net.sbo.mod.guis.events.EventTab
import net.sbo.mod.guis.events.metricValue
import net.sbo.mod.partyfinder.JoinStatus
import net.sbo.mod.partyfinder.ReqMatcher
import net.sbo.mod.partyfinder.api.ReqDef
import net.sbo.mod.partyfinder.api.RequirementType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class EnumCompatibilityTest {
    @Test
    fun eventIdsAndFallbacks() {
        assertEquals(listOf("year", "profit", "profitPerHour", "chimeras"), EventSort.entries.map { it.id })
        assertEquals(listOf("value", "split", "lines", "luck"), ChartView.entries.map { it.id })
        assertEquals(listOf("overview", "drops", "mobs", "rates"), EventTab.entries.map { it.id })
        assertEquals(EventSort.YEAR, EventSort.fromId("unknown"))
        assertEquals(ChartView.VALUE, ChartView.fromId("unknown"))
        val point = ChartPoint(1, 42L, null, 3, false, emptyList(), null)
        assertEquals(listOf(42.0, 42.0, null, 3.0), EventSort.entries.map { point.metricValue(it) })
    }

    @Test
    fun partyFinderPreservesUnknownRequirementsAndJoinFallback() {
        val def = Json.decodeFromString(ReqDef.serializer(), """{"stat":"future","type":"newType"}""")
        assertEquals("newType", def.type)
        assertNull(def.requirementType)
        assertFalse(ReqMatcher.meets(def.requirementType, JsonPrimitive(2), JsonPrimitive(1)))
        assertEquals(RequirementType.ANY_OF, RequirementType.fromId("anyOf"))
        assertEquals(JoinStatus.UNKNOWN, JoinStatus.fromId("future"))
        assertEquals(JoinStatus.LEADER_OFFLINE, JoinStatus.fromId("leader_offline"))
        assertEquals(JoinStatus.SENT, JoinStatus.fromId("sent"))
    }

    @Test
    fun commandOrderAndLootshareRates() {
        assertNull(GriffinRarity.parse("rare"))
        assertEquals(GriffinRarity.EPIC, GriffinRarity.parse(" EPIC "))
        val labels = listOf("Chimera", "Stick", "Relic", "Food", "Looting 7", "Wool", "Core", "Stinger")
        val expected = listOf(
            listOf(0.3, 0.05),
            listOf(2.0, 0.35, 0.1, 0.5, 0.25),
            listOf(2.5, 0.4, 0.15, 1.0, 0.5, 0.75, 0.75, 1.5)
        )
        GriffinRarity.entries.forEachIndexed { i, rarity ->
            val normal = DianaDropChances.getChance(250, rarity)
            val ls = DianaDropChances.getChance(250, rarity, true)
            assertEquals(if (i == 0) labels.subList(1, 3) else labels.take(expected[i].size), normal.keys.map { it.label })
            assertEquals(expected[i].map { it / 100.0 * 3.5 }, normal.values.toList())
            assertEquals(expected[i].map { it / 100.0 * 0.7 }, ls.values.toList())
        }
    }
}
