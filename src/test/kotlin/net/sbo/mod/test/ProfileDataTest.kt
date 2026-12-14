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

    private fun tracker(burrows: Int, chimeras: Int, year: Int = 528, time: Long = 1000) = json(
        """{"year":$year,"items":{"Total Burrows":$burrows,"Chimera":$chimeras,"time":$time,"CoA Time":-1},"mobs":{"Minos Inquisitor":$chimeras},"lastTrackedAt":$year}""",
    )

    private fun profiles(tree: JsonObject) = tree.getAsJsonObject("profiles").keySet()

    @Test
    fun `profiles stay apart and older SBO versions read them added up`() {
        val saved = ProfileData.joinTree(main, tracker(100, 2, time = 1000), mapOf(alt to tracker(50, 1, time = 500)))

        assertEquals(setOf(main, alt), profiles(saved))
        val old = ProfileData.oldFormat(ProfileData.TOTAL, saved)
        val items = old.getAsJsonObject("items")
        assertEquals(150, items.get("Total Burrows").asInt)
        assertEquals(3, items.get("Chimera").asInt)
        assertEquals(1500, items.get("time").asLong)
        // -1 means "not set", it stays when no profile has a value
        assertEquals(-1, items.get("CoA Time").asInt)
        assertEquals(3, old.getAsJsonObject("mobs").get("Minos Inquisitor").asInt)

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

    @Test
    fun `old data is added to a profile that tracked on its own`() {
        val total = ProfileData.merge(ProfileData.TOTAL, tracker(10, 1, time = 300), tracker(100, 2, time = 1000))
        assertEquals(110, total.getAsJsonObject("items").get("Total Burrows").asInt)
        assertEquals(1300, total.getAsJsonObject("items").get("time").asLong)
        assertEquals(3, total.getAsJsonObject("mobs").get("Minos Inquisitor").asInt)

        // The mayor tracker of an older event does not count into this one
        assertEquals(tracker(10, 1, year = 529), ProfileData.merge(ProfileData.MAYOR, tracker(10, 1, year = 529), tracker(100, 2)))
        assertEquals(tracker(10, 1), ProfileData.merge(ProfileData.SESSION, tracker(10, 1), tracker(100, 2)))

        val events = ProfileData.merge(ProfileData.PAST_EVENTS, json("""{"events":[{"year":529}]}"""), json("""{"events":[{"year":527},{"year":528}]}"""))
        assertEquals(listOf(527, 528, 529), events.getAsJsonArray("events").map { it.asJsonObject.get("year").asInt })

        val stats = ProfileData.merge(
            ProfileData.STATS,
            json("""{"mobsSinceInq":3,"highestChimMagicFind":200,"lastInqDate":50,"b2bInq":false,"currentCoaUuid":""}"""),
            json("""{"mobsSinceInq":40,"highestChimMagicFind":350,"lastInqDate":20,"b2bInq":true,"currentCoaUuid":"coa"}"""),
        )
        assertEquals(json("""{"mobsSinceInq":3,"highestChimMagicFind":350,"lastInqDate":50,"b2bInq":true,"currentCoaUuid":"coa"}"""), stats)
    }

    @Test
    fun `the archfiend helmet is no diana data and adds up by item`() {
        fun counts(doubled: String) = """{"doubled":$doubled,"deleted":{}}"""
        fun helmet(total: String, ofYear: String, year: Int, session: String, at: Int) =
            json("""{"total":${counts(total)},"year":${counts(ofYear)},"electionYear":$year,"session":${counts(session)},"lastTrackedAt":$at}""")
        val own = helmet("""{"A":3}""", """{"A":1}""", 531, "{}", 9)
        val old = helmet("""{"A":1,"B":2}""", """{"B":2}""", 530, """{"B":1}""", 5)
        val merged = ProfileData.merge(ProfileData.HELMET, own, old)
        assertEquals(json("""{"doubled":{"A":4,"B":2},"deleted":{}}"""), merged.get("total"))
        assertEquals(own.get("year"), merged.get("year"))
        assertEquals(json("""{"doubled":{"B":1},"deleted":{}}"""), merged.get("session"))
        assertEquals(531, merged.get("electionYear").asInt)
        assertEquals(9, merged.get("lastTrackedAt").asInt)

        assertFalse(ProfileData.countsAsOwnData(ProfileData.HELMET))
        assertFalse(ProfileData.isEmpty(ProfileData.HELMET, own))
        assertTrue(ProfileData.isEmpty(ProfileData.HELMET, helmet("{}", "{}", 531, "{}", 9)))
        assertTrue(ProfileData.isEmpty(ProfileData.HELMET, JsonObject()))
    }
}
