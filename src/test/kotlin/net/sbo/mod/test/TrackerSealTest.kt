package net.sbo.mod.test

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.sbo.mod.utils.data.TrackerSeal
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TrackerSealTest {
    private val accountA = "a".repeat(32)
    private val accountB = "b".repeat(32)

    private fun sealed(tree: JsonObject, fileName: String, uuid: String? = accountA) = TrackerSeal.sealed(tree, fileName, uuid)
    private fun original(tree: JsonObject, fileName: String, uuid: String = accountA, ownsLegacy: Boolean = false) =
        TrackerSeal.original(tree, fileName, uuid) { ownsLegacy }

    private fun tracker(burrows: Int, time: Long, edited: Boolean = false): JsonObject =
        JsonParser.parseString("""{"year":512,"items":{"Total Burrows":$burrows,"time":$time,"Chimera":3},"edited":$edited,"resetCount":2}""").asJsonObject

    // What a load sees: the file parsed again, with `seal` from the save
    private fun reread(tree: JsonObject): JsonObject = JsonParser.parseString(tree.toString()).asJsonObject

    @Test
    fun `a saved tracker gives back what was sealed`() {
        val saved = reread(sealed(tracker(1200, 3_600_000), "dianaTrackerMayor.json"))
        val original = original(saved, "dianaTrackerMayor.json")!!
        assertEquals(tracker(1200, 3_600_000), original)
        assertFalse(TrackerSeal.changed(saved, original))
        // The alpha copy of the same tracker is fine as well
        assertNotNull(original(saved, "alpha/dianaTrackerMayor.json"))
    }

    @Test
    fun `changed values are found and can be undone`() {
        val seal = sealed(tracker(1200, 3_600_000), "dianaTrackerMayor.json").get("seal")
        val chimeras = tracker(1200, 3_600_000).apply { getAsJsonObject("items").addProperty("Chimera", 9) }
        for (changed in listOf(tracker(5000, 3_600_000), tracker(1200, 1_800_000), tracker(1200, 3_600_000, edited = true), chimeras)) {
            changed.add("seal", seal)
            val original = original(reread(changed), "dianaTrackerMayor.json")!!
            assertTrue(TrackerSeal.changed(reread(changed), original))
            assertEquals(tracker(1200, 3_600_000), original)
        }
    }

    @Test
    fun `a changed seal or the seal of another tracker gives nothing back`() {
        val saved = sealed(tracker(1200, 3_600_000), "dianaTrackerMayor.json")
        assertNull(original(saved, "dianaTrackerTotal.json"))
        val seal = saved.get("seal").asString
        val flipped = (if (seal[20] == 'A') 'B' else 'A').toString()
        saved.addProperty("seal", seal.replaceRange(20, 21, flipped))
        assertNull(original(saved, "dianaTrackerMayor.json"))
        saved.addProperty("seal", "not a seal")
        assertNull(original(saved, "dianaTrackerMayor.json"))
    }

    @Test
    fun `a tracker copied into the folder of another account counts as changed`() {
        val saved = reread(sealed(tracker(1200, 3_600_000), "dianaTrackerMayor.json", accountA))
        assertNotNull(original(saved, "dianaTrackerMayor.json", accountA))
        assertNull(original(saved, "dianaTrackerMayor.json", accountB))
        // Even for the account that got the old files, a seal of another account is no old seal
        assertNull(original(saved, "dianaTrackerMayor.json", accountB, ownsLegacy = true))
    }

    @Test
    fun `a seal from before the account folders only counts for the account that got the old files`() {
        // Like SBO 0.8 saved it: sealed with the file name alone
        val legacy = reread(sealed(tracker(1200, 3_600_000), "dianaTrackerMayor.json", uuid = null))
        val owner = original(legacy, "dianaTrackerMayor.json", accountA, ownsLegacy = true)
        assertNotNull(owner)
        assertFalse(TrackerSeal.changed(legacy, owner!!))
        assertNotNull(original(legacy, "alpha/dianaTrackerMayor.json", accountA, ownsLegacy = true))
        assertNull(original(legacy, "dianaTrackerMayor.json", accountB, ownsLegacy = false))
        assertNull(original(legacy, "dianaTrackerTotal.json", accountA, ownsLegacy = true))
    }

    @Test
    fun `a file without a seal is not sealed`() {
        assertFalse(TrackerSeal.isSealed(tracker(1200, 3_600_000)))
        assertTrue(TrackerSeal.isSealed(sealed(tracker(1200, 3_600_000), "dianaTrackerMayor.json")))
    }
}
