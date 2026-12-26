package net.sbo.mod.test

import com.google.gson.Gson
import net.sbo.mod.diana.DianaMobDetect
import net.sbo.mod.diana.DianaRates
import net.sbo.mod.diana.DropMessages
import net.sbo.mod.diana.LootshareDisplay
import net.sbo.mod.diana.RareMob
import net.sbo.mod.diana.burrows.ChainTracker
import net.sbo.mod.diana.guide.menus.KnownPet
import net.sbo.mod.diana.tracker.ArchfiendHelmet
import net.sbo.mod.diana.tracker.Counters
import net.sbo.mod.diana.tracker.RareDrops
import net.sbo.mod.diana.tracker.RareMobs
import net.sbo.mod.diana.tracker.Tracker
import net.sbo.mod.diana.tracker.WaitingDrops
import net.sbo.mod.overlays.DianaLoot
import net.sbo.mod.utils.OnDemandData
import net.sbo.mod.utils.data.AhItemsAllResponse
import net.sbo.mod.utils.data.TrackerLock
import net.sbo.mod.utils.data.configs.diana.ArchfiendHelmetData
import net.sbo.mod.utils.data.configs.diana.DianaStatsData
import net.sbo.mod.utils.data.configs.diana.DianaTrackerSessionData
import net.sbo.mod.utils.data.configs.diana.HelmetCounts
import net.sbo.mod.utils.game.ItemPrices
import net.sbo.mod.utils.http.HttpRequestHandle
import net.sbo.mod.utils.http.HttpResponse
import net.sbo.mod.utils.http.ResponseBody
import net.sbo.mod.utils.math.SboVec
import net.sbo.mod.utils.waypoint.Waypoint
import net.sbo.mod.utils.waypoint.WaypointManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.ResourceLock
import java.util.concurrent.TimeUnit

class DianaTrackingTest {
    @Test
    fun braidedCounterPersistsAndExcludesTheWinningBurrowFromTheNextCount() {
        val gson = Gson()
        val stats = gson.fromJson("{}", DianaStatsData::class.java)
        assertEquals(0, stats.burrowsSinceBraided)
        Counters.countBurrow(stats, 1, braidedAlreadyTracked = false)
        val loaded = gson.fromJson(gson.toJson(stats), DianaStatsData::class.java)
        assertEquals(2, Counters.countBraided(loaded, burrowAlreadyTracked = false))
        Counters.countBurrow(loaded, 1, braidedAlreadyTracked = true)
        assertEquals(0, loaded.burrowsSinceBraided)
        Counters.countBurrow(loaded, 1, braidedAlreadyTracked = false)
        assertEquals(1, Counters.countBraided(loaded, burrowAlreadyTracked = true))
        assertEquals(0, loaded.burrowsSinceBraided)
    }

    private fun dropMessage(tracker: DianaTrackerSessionData, stats: DianaStatsData, itemId: String, lootshare: Boolean = false): String {
        val drop = RareDrops.rareDrops.single { it.itemId == itemId }
        return DropMessages.formatDropMessage(drop, "#{amount} {percentage} in {since}{lstext}", 400, lootshare, "1m", tracker, stats)
    }

    @Test
    fun brainFoodIncludesTheCurrentDropBeforeSinceResets() {
        val tracker = DianaTrackerSessionData()
        val stats = DianaStatsData(sphinxSinceFood = 25)
        tracker.mobs.SPHINX = 25
        Counters.add(tracker, "BRAIN_FOOD", 1)
        assertEquals("#1 4.00% in 25", dropMessage(tracker, stats, "BRAIN_FOOD"))

        tracker.mobs.SPHINX = 100
        stats.sphinxSinceFood = 17
        Counters.add(tracker, "BRAIN_FOOD", 2)
        val message = dropMessage(tracker, stats, "BRAIN_FOOD")
        stats.sphinxSinceFood = 0
        assertEquals("#3 3.00% in 17", message)
    }

    @Test
    fun lootshareAddsToTheTotalWithoutInflatingThePersonalRate() {
        val tracker = DianaTrackerSessionData()
        val stats = DianaStatsData(sphinxSinceFood = 12, sphinxSinceLsFood = 8)
        Counters.add(tracker, "BRAIN_FOOD_LS", 1)
        assertEquals("#1 0.00% in 8 (LS)", dropMessage(tracker, stats, "BRAIN_FOOD", lootshare = true))
        tracker.mobs.SPHINX = 40
        Counters.add(tracker, "BRAIN_FOOD", 1)
        assertEquals("#2 2.50% in 12", dropMessage(tracker, stats, "BRAIN_FOOD"))
        Counters.add(tracker, "BRAIN_FOOD_LS", 2)
        assertEquals("#4 2.50% in 8 (LS)", dropMessage(tracker, stats, "BRAIN_FOOD", lootshare = true))
    }

    @Test
    fun stingerUsesItsOwnSinceCountersForBothKindsOfDrop() {
        val tracker = DianaTrackerSessionData()
        val stats = DianaStatsData(mantiSinceCore = 1, mantiSinceLsCore = 2, mantiSinceStinger = 19, mantiSinceLsStinger = 7)
        tracker.mobs.MANTICORE = 80
        Counters.add(tracker, "FATEFUL_STINGER", 1)
        assertEquals("#1 1.25% in 19", dropMessage(tracker, stats, "FATEFUL_STINGER"))
        Counters.add(tracker, "FATEFUL_STINGER_LS", 1)
        assertEquals("#2 1.25% in 7 (LS)", dropMessage(tracker, stats, "FATEFUL_STINGER", lootshare = true))
    }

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
            if (pet == null) RareMobs.countMob(stats) else RareMobs.countMob(stats, pet)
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
    @ResourceLock("Diana waypoint chains")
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

    @Test
    fun dyeOnlyCountsForThePlayerItNames() {
        fun player(message: String) = ArchfiendHelmet.dyeDrop.matcher(message).also { assertTrue(it.find()) }.group(1)
        val alice = player("WOW! [MVP+] Alice found a Celeste Dye!")
        assertTrue(ArchfiendHelmet.isDyeOf(alice, "Alice"))
        assertTrue(ArchfiendHelmet.isDyeOf(alice, "alice"))
        assertTrue(ArchfiendHelmet.isDyeOf(player("WOW! Alice found a Celeste Dye!"), "Alice"))
        assertFalse(ArchfiendHelmet.isDyeOf(player("WOW! [MVP+] Malice found a Celeste Dye!"), "Alice"))
        assertFalse(ArchfiendHelmet.isDyeOf(player("WOW! [VIP] Bob found a Celeste Dye!"), "Alice"))
        assertFalse(ArchfiendHelmet.isDyeOf(alice, null))
        assertFalse(ArchfiendHelmet.isDyeOf(alice, " "))
    }

    @Test
    fun dyeMessageCanHaveMoreBehindTheDye() {
        fun dye(message: String) = ArchfiendHelmet.dyeDrop.matcher(message).takeIf { it.find() }?.group(2)
        assertEquals("Mythological Dye", dye("WOW! [MVP+] Alice found a Mythological Dye!"))
        assertEquals("Mythological Dye", dye("RARE WOW! Alice lootshared a Mythological Dye #12!"))
        assertEquals("Mythological Dye", dye("WOW! Alice found a Mythological Dye"))
        assertEquals("Aquamarine Dye", dye("WOW! Alice found an Aquamarine Dye! #2"))
        assertNull(dye("Guild > Alice: WOW! Alice found a Mythological Dye!"))
        assertNull(dye("WOW! Alice found a Dyed Cape!"))
    }

    @Test
    fun helmetCountsItemsAndStartsANewYear() {
        val data = ArchfiendHelmetData()
        data.count("A", 3, doubled = true, year = 530, now = 1)
        data.count("A", 1, doubled = false, year = 530, now = 2)
        assertEquals(HelmetCounts(mutableMapOf("A" to 3), mutableMapOf("A" to 1)), data.total)
        assertEquals(data.total, data.year)
        assertEquals(data.total, data.session)
        // The next election: only the year starts over
        data.count("B", 2, doubled = true, year = 531, now = 3)
        assertEquals(HelmetCounts(mutableMapOf("B" to 2)), data.year)
        assertEquals(HelmetCounts(), data.yearOf(532))
        assertEquals(mapOf("A" to 3, "B" to 2), data.total.doubled)
        assertEquals(data.total, data.session)
        assertEquals(3, data.lastTrackedAt)
        // The time was ahead before
        data.count("B", 1, doubled = true, year = 530, now = 2)
        assertEquals(mapOf("B" to 3), data.year.doubled)
        assertEquals(530, data.electionYear)
    }

    @Test
    fun savingWhileTheHelmetCountsIsSafe() {
        val gson = Gson()
        val data = ArchfiendHelmetData()
        @Suppress("NoThreadConstructor")
        val counting = Thread {
            repeat(2_000) { TrackerLock.change { data.count(item = "Item $it", amount = 1, doubled = true, year = 530, now = 1) } }
        }
        counting.start()
        do {
            val tree = TrackerLock.toJson(gson, data).asJsonObject
            assertEquals(tree.get("total"), tree.get("session"))
        } while (counting.isAlive)
        assertEquals(data, gson.fromJson(gson.toJson(data), ArchfiendHelmetData::class.java))
        assertEquals(ArchfiendHelmetData(), gson.fromJson("{}", ArchfiendHelmetData::class.java))
    }

    @Test
    fun shardAndDyeIdsOfTheApi() {
        val ids = setOf("SHARD_SPHINX", "SHARD_CINDER_BAT", "PRISMARINE_SHARD", "DYE_NECRON")
        assertEquals("SHARD_SPHINX", ItemPrices.shardOrDyeId("SPHINX_SHARD", ids))
        assertEquals("SHARD_CINDER_BAT", ItemPrices.shardOrDyeId("CINDERBAT_SHARD", ids))
        assertEquals("PRISMARINE_SHARD", ItemPrices.shardOrDyeId("PRISMARINE_SHARD", ids))
        assertEquals("DYE_NECRON", ItemPrices.shardOrDyeId("NECRON_DYE", ids))
        assertEquals("SHARD_NEW", ItemPrices.shardOrDyeId("NEW_SHARD", ids))
    }

    @Test
    fun helmetItemIds() {
        assertEquals("CHIMERA", ArchfiendHelmet.itemId("Enchanted Book (Chimera I)"))
        assertEquals("LOOTING_7", ArchfiendHelmet.itemId("Enchanted Book (Looting VII)"))
        assertEquals("ENCHANTMENT_ULTIMATE_WISE_5", ArchfiendHelmet.itemId("Enchanted Book (Ultimate Wise V)"))
        assertEquals("ENCHANTMENT_SMITE_9", ArchfiendHelmet.itemId("Enchanted Book (Smite IX)"))
        assertEquals("ENCHANTED_GOLD", ArchfiendHelmet.itemId("Enchanted Gold Ingot"))
        assertEquals("SPHINX_SHARD", ArchfiendHelmet.itemId("Sphinx Shard"))
        assertEquals("Chimera I", ArchfiendHelmet.displayName("Enchanted Book (Chimera I)"))
    }

    @Test
    fun ahErrorAnswerIsNoEmptyPriceList() {
        fun answer(body: String): String {
            var result = "nothing"
            HttpRequestHandle().toJson<AhItemsAllResponse>(true) { result = "${it.items.size} items" }.error { result = "error" }
                .complete(HttpResponse(200, "OK", ResponseBody(body.byteInputStream())))
            return result
        }
        assertEquals("error", answer("""{"success":false,"error":{"code":"INVALID_KEY","message":"no"},"Success":false}"""))
        assertEquals("0 items", answer("""{"items":{}}"""))
    }

    @Test
    fun helmetPricesAreOnlyLoadedWhileNeeded() {
        val answers = mutableListOf<(String) -> Unit>()
        val data = OnDemandData<String>(refreshNanos = 30, retryNanos = 5, graceNanos = 30) { answers += it }
        data.update(false, 0)
        assertEquals(0, answers.size)

        // No answer: again after the retry time, and the old answer is too late then
        data.update(true, 1)
        data.update(true, 5)
        assertEquals(1, answers.size)
        data.update(true, 6)
        answers[0]("late")
        assertNull(data.value)
        answers[1]("first")
        assertEquals("first", data.value)

        // Taken off and on again within the grace period
        data.update(false, 20)
        data.update(true, 30)
        assertEquals(2, answers.size)
        data.update(true, 36)
        assertEquals(3, answers.size)

        // Let go, an answer on its way does not bring it back
        data.update(false, 65)
        assertEquals("first", data.value)
        data.update(false, 66)
        assertNull(data.value)
        answers[2]("late")
        assertNull(data.value)
        data.update(true, 67)
        assertEquals(4, answers.size)
    }

    @Test
    fun waitingHelmetDropStaysOnItsProfile() {
        var profile = "p1"
        val results = mutableListOf<String>()
        val waiting = WaitingDrops { profile }
        fun add(name: String) = waiting.add(name) { results += "$name x$it" }

        // Same profile: the helmet's message or the timeout ends it, only once
        val first = add("Mythological Dye")
        assertTrue(waiting.isCurrent(waiting.finish(2) { it.endsWith(" Dye") }!!))
        waiting.timeOut(first)
        val second = add("Minos Relic")
        waiting.timeOut(second)
        assertNull(waiting.finish(2) { "Relic" in it })
        assertEquals(listOf("Mythological Dye x2", "Minos Relic x1"), results)
        results.clear()

        // Another profile by then: neither of them counts
        val late = add("Celeste Dye")
        val lateToo = add("Daedalus Stick")
        profile = "p2"
        assertFalse(waiting.isCurrent(waiting.finish(2) { it.endsWith(" Dye") }!!))
        waiting.timeOut(late)
        waiting.timeOut(lateToo)
        assertEquals(emptyList<String>(), results)

        // A drop of this profile goes before one that is left from the other
        add("Jade Dye")
        profile = "p3"
        add("Carmine Dye")
        assertEquals("Carmine Dye", waiting.finish(0) { it.endsWith(" Dye") }?.name)
        assertEquals(listOf("Carmine Dye x0"), results)
    }
}
