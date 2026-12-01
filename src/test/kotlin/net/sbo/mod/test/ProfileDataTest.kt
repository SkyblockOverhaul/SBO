package net.sbo.mod.test

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.sbo.mod.utils.data.ProfileData
import net.sbo.mod.utils.data.cloud.CloudProfiles
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ProfileDataTest {
    private val main = "1".repeat(32)
    private val alt = "2".repeat(32)

    private fun json(text: String): JsonObject = JsonParser.parseString(text).asJsonObject

    private fun tracker(burrows: Int, chimeras: Int, year: Int = 528, time: Long = 1000, resets: Int = 0, edited: Boolean = false) = json(
        """{"year":$year,"items":{"Total Burrows":$burrows,"Chimera":$chimeras,"time":$time,"CoA Time":-1},"mobs":{"Minos Inquisitor":$chimeras},"edited":$edited,"resetCount":$resets,"lastTrackedAt":$year}""",
    )

    private fun profiles(tree: JsonObject) = tree.getAsJsonObject("profiles").keySet()

    @Test
    fun `profiles stay apart and older SBO versions read them added up`() {
        val saved = ProfileData.joinTree(main, tracker(100, 2, time = 1000), mapOf(alt to tracker(50, 1, time = 500, edited = true)))

        assertEquals(setOf(main, alt), profiles(saved))
        val old = ProfileData.oldFormat(ProfileData.TOTAL, saved)
        val items = old.getAsJsonObject("items")
        assertEquals(150, items.get("Total Burrows").asInt)
        assertEquals(3, items.get("Chimera").asInt)
        assertEquals(1500, items.get("time").asLong)
        // -1 means "not set", it stays when no profile has a value
        assertEquals(-1, items.get("CoA Time").asInt)
        assertEquals(3, old.getAsJsonObject("mobs").get("Minos Inquisitor").asInt)
        assertTrue(old.get("edited").asBoolean)

        val (mine, others) = ProfileData.splitTree(saved, alt)
        assertEquals(50, mine.getAsJsonObject("items").get("Total Burrows").asInt)
        assertEquals(setOf(main), others.keys)
        // A profile the file does not have yet starts empty, also after the Crown of Avarice noted its coins there
        val new = ProfileData.splitTree(saved, "3".repeat(32)).first
        assertTrue(ProfileData.isEmpty(ProfileData.TOTAL, new))
        new.add("items", json("""{"COA Start Coins":263502374}"""))
        assertTrue(ProfileData.isEmpty(ProfileData.TOTAL, new))
    }

    @Test
    fun `the BPH report adds up this event over all profiles, also while one is still on the last event`() {
        val totals = ProfileData.eventTotals(
            528, tracker(100, 2, year = 528, time = 1000, resets = 1), currentPlaytimeMs = 5000,
            others = listOf(tracker(40, 0, year = 528, time = 2000, resets = 2, edited = true), tracker(999, 9, year = 527, time = 9999, resets = 7)),
        )
        assertEquals(140, totals.burrows)
        // The running timer of the current profile, the saved time of the others
        assertEquals(7000, totals.playtimeMs)
        assertEquals(3, totals.resetCount)
        assertTrue(totals.edited)

        // The player is on a profile that has not started this event yet
        val elsewhere = ProfileData.eventTotals(528, tracker(5, 0, year = 527), 0, listOf(tracker(40, 0, year = 528, time = 2000)))
        assertEquals(40, elsewhere.burrows)
        assertEquals(2000, elsewhere.playtimeMs)
    }

    @Test
    fun `the drop counters move out of SBO Data into dianaStats json`() {
        // SBO 0.8 had no profiles: the counters wait for the first profile like the trackers do
        val stats = ProfileData.statsFromSboData(json("""{"mobsSinceInq":12,"b2bInq":true,"currentCoaUuid":"coa","pfOnboardingSeen":true}"""))!!
        assertEquals(setOf(ProfileData.UNASSIGNED), profiles(stats))
        val counters = ProfileData.splitTree(stats, ProfileData.UNASSIGNED).first
        assertEquals(12, counters.get("mobsSinceInq").asInt)
        assertTrue(counters.get("b2bInq").asBoolean)
        assertEquals("coa", counters.get("currentCoaUuid").asString)
        assertFalse(counters.has("pfOnboardingSeen"))
        assertEquals(null, ProfileData.statsFromSboData(json("""{"pfOnboardingSeen":true}""")))
        assertTrue(ProfileData.isEmpty(ProfileData.STATS, json("""{"mobsSinceInq":0,"b2bInq":false,"currentCoaUuid":"","b2bStreakCounter":{}}""")))
    }

    @Test
    fun `cloud sync compares the current profile and keeps every other profile`() {
        val pcTotal = ProfileData.joinTree(main, tracker(100, 2), mapOf(alt to tracker(10, 0)))
        val cloudTotal = ProfileData.joinTree(main, tracker(120, 2), mapOf(alt to tracker(30, 1), "3".repeat(32) to tracker(5, 0)))
        val pc = mapOf(ProfileData.TOTAL to pcTotal.toString())
        val cloud = mapOf(ProfileData.TOTAL to cloudTotal.toString())

        val view = CloudProfiles.view(cloud, main, pc)
        assertEquals(tracker(120, 2), json(view.getValue(ProfileData.TOTAL)))

        // Whatever CloudDiff merged for the current profile, the other profiles come back
        val merged = CloudProfiles.rejoin(mapOf(ProfileData.TOTAL to tracker(125, 2).toString()), pc, cloud, main)
        val tree = json(merged.getValue(ProfileData.TOTAL))
        assertEquals(setOf(main, alt, "3".repeat(32)), profiles(tree))
        assertEquals(125, ProfileData.splitTree(tree, main).first.getAsJsonObject("items").get("Total Burrows").asInt)
        // Both had the alt profile: the side that counted more
        assertEquals(30, ProfileData.splitTree(tree, alt).first.getAsJsonObject("items").get("Total Burrows").asInt)
    }

    @Test
    fun `a cloud save of an older SBO is compared with this PC's profile, not with all profiles added up`() {
        val pc = mapOf(ProfileData.TOTAL to ProfileData.joinTree(main, tracker(100, 2), mapOf(alt to tracker(10, 0))).toString())
        val old = mapOf(ProfileData.TOTAL to tracker(110, 2).toString())
        assertEquals(tracker(100, 2), json(CloudProfiles.view(old, main, pc).getValue(ProfileData.TOTAL)))
    }
}
