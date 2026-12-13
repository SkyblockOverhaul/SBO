package net.sbo.mod.test

import net.sbo.mod.diana.DianaMobDetect
import net.sbo.mod.diana.DianaRates
import net.sbo.mod.diana.LootshareDisplay
import net.sbo.mod.diana.RareMob
import net.sbo.mod.diana.burrows.ChainTracker
import net.sbo.mod.diana.guide.menus.KnownPet
import net.sbo.mod.diana.tracker.RareMobs
import net.sbo.mod.diana.tracker.Tracker
import net.sbo.mod.overlays.DianaLoot
import net.sbo.mod.utils.data.configs.diana.DianaStatsData
import net.sbo.mod.utils.data.configs.diana.DianaTrackerSessionData
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.waypoint.Waypoint
import net.sbo.mod.utils.waypoint.WaypointManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit

class DianaTrackingTest {
    @Test
    fun rareMobCountersFilterSpawnsWithALowGriffin() {
        val stats = DianaStatsData(
            mobsSinceInq = 1, mobsSinceSphinx = 1, mobsSinceManti = 1, mobsSinceKing = 1,
            b2bInq = true, b2bSphinx = true, b2bManti = true, b2bKing = true,
            champsSinceRelic = 5, kingSinceWool = 3,
        )
        val before = stats.copy()
        for (tier in listOf("COMMON", "UNCOMMON", "RARE", "EPIC")) {
            RareMobs.countMob(stats, KnownPet("GRIFFIN", tier))
        }
        assertEquals(before, stats)

        RareMobs.countMob(stats, KnownPet("GRIFFIN", "LEGENDARY"))
        val afterLegendary = before.copy(mobsSinceInq = 2, mobsSinceSphinx = 2, b2bInq = false, b2bSphinx = false)
        assertEquals(afterLegendary, stats)

        RareMobs.countMob(stats, KnownPet("GRIFFIN", "MYTHIC"))
        assertEquals(
            afterLegendary.copy(mobsSinceInq = 3, mobsSinceSphinx = 3, mobsSinceManti = 2, mobsSinceKing = 2, b2bManti = false, b2bKing = false),
            stats,
        )
    }

    @Test
    fun rareMobCountersCountEverySpawnWhenPetIsUnknownOrNoGriffin() {
        for (pet in listOf(null, KnownPet("GOLDEN_DRAGON", "LEGENDARY"), KnownPet("TIGER", "MYTHIC"))) {
            val stats = DianaStatsData(
                mobsSinceInq = 1, mobsSinceSphinx = 1, mobsSinceManti = 1, mobsSinceKing = 1,
                b2bInq = true, b2bSphinx = true, b2bManti = true, b2bKing = true,
                champsSinceRelic = 5, kingSinceWool = 3,
            )
            val before = stats.copy()
            RareMobs.countMob(stats, pet)
            assertEquals(
                before.copy(
                    mobsSinceInq = 2, mobsSinceSphinx = 2, mobsSinceManti = 2, mobsSinceKing = 2,
                    b2bInq = false, b2bSphinx = false, b2bManti = false, b2bKing = false,
                ),
                stats,
            )
        }
    }

    @Test
    fun confirmedRareSpawnCountsTowardItsStreakEvenWithALowGriffin() {
        val stats = DianaStatsData(b2bKing = true)
        val before = stats.copy()
        RareMobs.countMob(stats, KnownPet("GRIFFIN", "EPIC"), spawnedMob = "King Minos")
        assertEquals(before.copy(mobsSinceKing = 1), stats)
    }

    @Test
    fun waypointHealthCheckOnlyMatchesZeroNumerators() {
        assertTrue(WaypointManager.hasZeroHealth("Manticore 0/100❤"))
        assertTrue(WaypointManager.hasZeroHealth("Manticore 0.0M / 100M ❤"))
        assertFalse(WaypointManager.hasZeroHealth("Manticore 20/100❤"))
        assertFalse(WaypointManager.hasZeroHealth("Manticore 1,000/10,000❤"))
        assertFalse(WaypointManager.hasZeroHealth("Sphinx Question 1/3"))
    }

    @Test
    fun ownSpawnRejectsPreviouslyConfirmedStands() {
        val start = TimeUnit.SECONDS.toNanos(10)
        val halfSecond = TimeUnit.MILLISECONDS.toNanos(500)
        val spawn = DianaMobDetect.OwnSpawn(RareMob.INQ, SboVec.ZERO, start)

        assertFalse(spawn.canMatch(start - halfSecond, start - 1, start + 1))
        assertTrue(spawn.canMatch(start - halfSecond, start + 1, start + 1))
        assertTrue(spawn.canMatch(start + 1, start + 1, start + 1))
        assertFalse(spawn.canMatch(start - TimeUnit.SECONDS.toNanos(2), start + 1, start + 1))

        val delayed = start + TimeUnit.SECONDS.toNanos(12)
        val sphinx = DianaMobDetect.OwnSpawn(RareMob.SPHINX, SboVec.ZERO, start)
        assertTrue(sphinx.canMatch(delayed, delayed, delayed))
        assertFalse(spawn.canMatch(delayed, delayed, delayed))
    }

    @Test
    fun sphinxOwnershipCanResolveAfterWaypointScanResumes() {
        val start = TimeUnit.SECONDS.toNanos(10)
        val sphinx = DianaMobDetect.OwnSpawn(RareMob.SPHINX, SboVec.ZERO, start)
        val endOfScanHold = start + TimeUnit.SECONDS.toNanos(5)
        val combatStand = start + TimeUnit.SECONDS.toNanos(12)

        assertTrue(sphinx.shouldHoldScan(endOfScanHold))
        assertFalse(sphinx.shouldHoldScan(endOfScanHold + 1))
        assertTrue(sphinx.canMatch(combatStand, combatStand, combatStand))
        assertFalse(sphinx.canMatch(combatStand, combatStand, start + TimeUnit.MINUTES.toNanos(2) + 1))
    }

    @Test
    fun cocoonOwnershipOnlyMatchesNewStandsAndWaitsForHatch() {
        val caught = TimeUnit.SECONDS.toNanos(10)
        val hatch = caught + TimeUnit.SECONDS.toNanos(12)
        val cocoon = DianaMobDetect.OwnSpawn(RareMob.INQ, SboVec.ZERO, caught, fromCocoon = true)

        assertFalse(cocoon.canMatch(caught - 1, caught + 1, caught + 1))
        assertFalse(cocoon.shouldHoldScan(hatch))
        assertTrue(cocoon.canMatch(hatch, hatch, hatch))
        assertFalse(cocoon.canMatch(hatch, hatch, caught + DianaMobDetect.COCOON_HATCH_WINDOW_NS + 1))
    }

    @Test
    fun cocoonShareRequiresTheMatchingServerEchoAndParty() {
        val pos = SboVec(100.0, 70.0, -20.0)
        val partyShare = DianaMobDetect.RareMobShare(pos, partySession = 7)
        assertFalse(partyShare.wasSharedWith(7))
        partyShare.confirm(SboVec.ZERO, fromParty = true, currentPartySession = 7)
        partyShare.confirm(pos, fromParty = false, currentPartySession = 7)
        partyShare.confirm(pos, fromParty = true, currentPartySession = 8)
        assertFalse(partyShare.wasSharedWith(7))
        partyShare.confirm(pos, fromParty = true, currentPartySession = 7)
        assertTrue(partyShare.wasSharedWith(7))
        assertFalse(partyShare.wasSharedWith(8))

        val publicShare = DianaMobDetect.RareMobShare(pos, partySession = null)
        publicShare.confirm(pos, fromParty = false, currentPartySession = 7)
        assertTrue(publicShare.wasSharedWith(8))
    }

    @Test
    fun acceptsFormattedServerDropsAndRejectsPlayerMessages() {
        for (item in listOf("Crown of Greed", "Hilt of Revelations")) {
            val line = "§6§lRARE DROP! §6$item §b(+251 Magic Find)"
            val match = Tracker.rareDropMessage.matcher(line)
            assertTrue(match.matches())
            assertTrue(match.group(1).contains(item))
            assertEquals(251, DianaRates.getMagicFind(match.group(1)))
            assertFalse(Tracker.rareDropMessage.matcher("§9Party > Alice: $line").find())
            assertFalse(Tracker.rareDropMessage.matcher("RARE DROP! $item").find())
        }
    }

    @Test
    fun sphinxNeedsACombatHealthTag() {
        assertNull(LootshareDisplay.maxHealthFromName("Sphinx", RareMob.SPHINX))
        assertNull(LootshareDisplay.maxHealthFromName("Sphinx Question 1/3", RareMob.SPHINX))
        assertNull(LootshareDisplay.maxHealthFromName("King Minos 5M/10M❤", RareMob.SPHINX))
        assertNull(LootshareDisplay.maxHealthFromName("Sphinx 0/0❤", RareMob.SPHINX))
        assertEquals(125_000_000.0, LootshareDisplay.maxHealthFromName("§2Empyrean Sphinx §a20M§f/§a125M§c❤", RareMob.SPHINX))
        assertEquals(9_500_000.0, LootshareDisplay.maxHealthFromName("Sphinx 10 / 9,500,000 ❤", RareMob.SPHINX))
    }

    @Test
    fun startCannotTakeAChainEndFromANearbyTreasure() {
        val start = Waypoint("Start", 5.0, 75.0, 0.0, "burrow")
        val treasure = Waypoint("Treasure", 8.0, 75.0, 0.0, "burrow")
        try {
            WaypointManager.addWaypoint(start, playSound = false)
            ChainTracker.onBurrowDug(3, 4, null)
            ChainTracker.onSpadeGuess(start.pos)
            assertFalse(ChainTracker.isChainEnd(start))
            WaypointManager.addWaypoint(treasure, playSound = false)
            assertTrue(ChainTracker.isChainEnd(treasure))
            assertFalse(ChainTracker.isChainEnd(start))
        } finally {
            ChainTracker.clear()
            WaypointManager.removeWaypoint(start)
            WaypointManager.removeWaypoint(treasure)
        }
    }

    @Test
    fun hourlyProfitUsesTheSameTotalAndPeriod() {
        val tracker = DianaTrackerSessionData()
        assertEquals(0.0, DianaLoot.profitPerHour(tracker, 900))
        tracker.items.TIME = 5_400_000
        assertEquals(600.0, DianaLoot.profitPerHour(tracker, 900))
    }
}
