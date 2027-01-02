package net.sbo.mod.test

import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.serialization.builtins.serializer
import net.sbo.mod.config.Config
import net.sbo.mod.diana.burrows.DianaChainPersistence
import net.sbo.mod.diana.guide.ProfileSaved
import net.sbo.mod.diana.guide.ProfileWrites
import net.sbo.mod.diana.guide.menus.checkDivineGift
import net.sbo.mod.utils.data.DataRecovery
import net.sbo.mod.utils.data.LocalStore
import net.sbo.mod.utils.data.configs.achievements.AchievementsData
import net.sbo.mod.utils.data.configs.diana.DianaTrackerTotalData
import net.sbo.mod.utils.data.configs.sbo.SboData
import net.sbo.mod.utils.data.decodeProfiles
import net.sbo.mod.utils.data.loadAchievementsData
import net.sbo.mod.utils.data.recoverData
import net.sbo.mod.utils.data.stageProfiles
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

class DataRecoveryTest {
    @TempDir
    lateinit var root: Path
    private val recovery = DataRecovery()
    private val gson = Gson()

    @Test
    fun `retains sibling values when Gson would set a required Kotlin property to null`() {
        val file = root.resolve("SboData.json")
        val original = """{"lastProfileId":null,"configName":"kept","hideTrackerLines":[null,"line"]}"""
        file.writeText(original)
        val data = requireNotNull(recovery.read(file) { json, damaged ->
            gson.recoverData(json, SboData::class.java, damaged)
        })
        assertEquals("", data.lastProfileId)
        assertEquals("kept", data.configName)
        assertEquals(setOf("line"), data.hideTrackerLines)
        assertEquals(original, root.resolve("SboData.json.corrupted").readText())
        assertTrue(recovery.writable(file))
    }

    @Test
    fun `bad counters and a malformed sibling profile do not reset the whole tracker`() {
        val file = root.resolve("total.json")
        val original = """{"profiles":{"a":{"items":{"Chimera":5,"coins":"bad"}},"b":{"items":{"Chimera":7}},"c":false}}"""
        file.writeText(original)
        val (active, others) = requireNotNull(recovery.read(file) { json, damaged ->
            gson.decodeProfiles(json, DianaTrackerTotalData::class.java, "a", damaged)
        })
        assertEquals(5, active.items.CHIMERA)
        assertEquals(0L, active.items.COINS)
        assertEquals(7, others.getValue("b").getAsJsonObject("items").get("Chimera").asInt)
        assertEquals(original, root.resolve("total.json.corrupted").readText())
    }

    @Test
    fun `truncated profile file keeps completed inactive profiles`() {
        val file = root.resolve("tracker.json")
        val original = """{"profiles":{"a":{"items":{"coins":42}},"b":{"items":{"coins":"""
        file.writeText(original)
        val (_, others) = requireNotNull(recovery.read(file) { json, damaged ->
            gson.decodeProfiles(json, DianaTrackerTotalData::class.java, "b", damaged)
        })
        assertEquals(42, others.getValue("a").getAsJsonObject("items").get("coins").asInt)
        assertEquals(original, root.resolve("tracker.json.corrupted").readText())
    }

    @Test
    fun `invalid achievement counts keep valid achievements and other fields`() {
        val file = root.resolve("achievements.json")
        file.writeText("""{"totalAchievements":{"1":2,"2":"invalid","3":4},"lastEventYear":530}""")
        val data = requireNotNull(recovery.read(file) { json, damaged ->
            gson.recoverData(json, AchievementsData::class.java, damaged)
        })
        assertEquals(mapOf(1 to 2, 3 to 4), data.totalAchievements)
        assertEquals(530, data.lastEventYear)
        assertEquals(file.readText(), root.resolve("achievements.json.corrupted").readText())
    }

    @Test
    fun `failed profile preparation cannot remove another profile or mutate its counters`() {
        val profiles = mutableMapOf("a" to JsonParser.parseString("""{"count":1}""").asJsonObject)
        assertThrows(IllegalStateException::class.java) {
            stageProfiles(listOf("total"), { profiles }) { staged ->
                staged.getValue("total").remove("a")?.addProperty("count", 99)
                error("Invalid next tracker")
            }
        }
        assertEquals(1, profiles.getValue("a").get("count").asInt)
    }

    @Test
    fun `read failure blocks only that destination even after switching folders`() {
        val path = Files.createDirectory(root.resolve("data.json"))
        assertNull(recovery.read(path) { json, _ -> json })
        assertFalse(recovery.writable(path))
        assertTrue(recovery.writable(root.resolve("alpha/data.json")))
        assertTrue(recovery.writable(root.resolve("other/data.json")))
        assertFalse(root.resolve("data.json.corrupted").exists())
    }

    @Test
    fun `bad active snapshot is preserved but a future version stays protected`() {
        val file = root.resolve("chain.json")
        fun load() = recovery.read(file, allowPartial = false) { tree, _ ->
            DianaChainPersistence.decode(gson, tree, DianaChainPersistence.Snapshot::class.java)
        }
        file.writeText("""{"version":1,"started":{"possibilities":[]},"waypointChains":{"deadlines":{},"steps":[]},"waypoints":[],"arrows":[]}""")
        assertEquals(1, load()?.version)
        assertFalse(root.resolve("chain.json.corrupted").exists())
        file.writeText("{")
        assertNull(load())
        assertEquals("{", root.resolve("chain.json.corrupted").readText())
        assertTrue(recovery.writable(file))
        file.writeText("""{"version":99}""")
        assertNull(load())
        assertFalse(recovery.writable(file))
    }

    @Test
    fun `malformed pending records cannot enter replay or prevent listing the next record`() {
        val valid = """{"version":1,"network":{"account":"a","alpha":false},"progress":{"startedAt":1,"cleared":false,"events":[],"chains":{"deadlines":{},"steps":[]},"waypoints":[],"arrows":[]}}"""
        val records = listOf(valid.replace("\"progress\"", "\"wrong\""), valid.replace("\"events\":[]", "\"events\":[null]"), valid)
        val loaded = records.mapIndexedNotNull { i, text ->
            val file = root.resolve("$i.json")
            file.writeText(text)
            recovery.read(file, allowPartial = false) { tree, _ ->
                DianaChainPersistence.decode(gson, tree, DianaChainPersistence.Record::class.java)
            }
        }
        assertEquals(1, loaded.size)
        assertEquals(records.first(), root.resolve("0.json.corrupted").readText())
        assertFalse(root.resolve("2.json.corrupted").exists())
    }

    @Test
    fun `save without get validates the old serialized payload and keeps other profiles`() {
        val file = root.resolve("equipment.json")
        val original = """{"a":"{","b":"2"}"""
        file.writeText(original)
        val store = LocalStore(file)
        ProfileWrites().use { writes ->
            ProfileSaved("equipment.json", Int.serializer(), "equipment", store, writes) { "a" }.set(3)
        }
        assertEquals(original, root.resolve("equipment.json.corrupted").readText())
        assertEquals(mapOf("a" to "3", "b" to "2"), store.readSnapshot())
    }

    @Test
    fun `regular store update recovers other accounts without losing original bytes`() {
        val file = root.resolve("keys.json")
        val original = """{"one":"keep","two":"""
        file.writeText(original)
        val store = LocalStore(file)
        assertEquals("keep", store["one"])
        store["two"] = "new"
        assertEquals(original, root.resolve("keys.json.corrupted").readText())
        assertEquals("keep", LocalStore(file)["one"])
        assertEquals("new", store["two"])
    }

    @Test
    fun `broken config preserves original and last good backup`() {
        val file = root.resolve("test.jsonc")
        file.writeText("{")
        root.resolve("test.jsonc.bak").writeText("""{"good":true}""")
        Config("test").apply { load(root) }.flush()
        assertEquals("{", root.resolve("test.jsonc.corrupted").readText())
        assertEquals("""{"good":true}""", root.resolve("test.jsonc.bak").readText())
        assertTrue(Config.parse(file.readText()).has(Config.VERSION_KEY))
    }

    @Test
    fun `failed backup keeps the source protected but other destinations writable`() {
        val failed = DataRecovery { throw IOException("simulated backup failure") }
        val file = root.resolve("test.json")
        file.writeText("""{"kept":42,"unfinished":""")
        val data = failed.read(file) { tree, _ -> tree }
        assertEquals(42, data?.get("kept")?.asInt)
        assertFalse(failed.writable(file))
        assertTrue(failed.writable(root.resolve("other.json")))
        assertEquals("""{"kept":42,"unfinished":""", file.readText())
    }

    @Test
    fun `legacy achievement migration keeps all valid unlocks and event metadata`() {
        val file = root.resolve("legacy.json")
        file.writeText("""{"1":true,"unlocked":[2,"bad"],"achievements":{"3":true},"lastEventYear":530}""")
        val data = requireNotNull(recovery.read(file, decode = gson::loadAchievementsData))
        assertEquals(mapOf(1 to 1, 2 to 1, 3 to 1), data.totalAchievements)
        assertEquals(530, data.lastEventYear)
        assertEquals(file.readText(), root.resolve("legacy.json.corrupted").readText())
    }

    @Test
    fun `Divine Gift V is earned from Magic Find separately from saved Divine Gift III`() {
        for (json in listOf("{}", """{"totalAchievements":{"54":2,"55":4},"lastEventYear":530}""", """{"unlocked":[54,55]}""")) {
            val data = gson.loadAchievementsData(JsonParser.parseString(json).asJsonObject) { error("Invalid save") }
            val previous = data.totalAchievements.toMap()
            assertFalse(133 in previous)
            if (json != "{}") assertTrue(previous.getValue(54) > 0)
            val unlock: (Int) -> Unit = { id -> data.totalAchievements[id] = 1 }
            checkDivineGift(false, mapOf("Divine Gift" to 5.0), unlock)
            checkDivineGift(true, mapOf("Divine Gift" to 3.0, "Other" to 5.0), unlock)
            assertEquals(previous, data.totalAchievements)
            checkDivineGift(true, mapOf("Divine Gift · Permanent" to 5.0), unlock)
            val saved = gson.loadAchievementsData(gson.toJsonTree(data).asJsonObject) { error("Invalid save") }
            assertEquals(previous + (133 to 1), saved.totalAchievements)
            assertEquals(data.lastEventYear, saved.lastEventYear)
        }
    }

    @Test
    fun `truncated arrays keep complete effects and discard missing names`() {
        val file = root.resolve("SboData.json")
        file.writeText("""{"effects":[{"name":"kept"},{"duration":2},"unfinished""")
        val data = requireNotNull(recovery.read(file) { tree, damaged ->
            gson.recoverData(tree, SboData::class.java, damaged)
        })
        assertEquals(listOf("kept"), data.effects.map { it.name })
        assertEquals(file.readText(), root.resolve("SboData.json.corrupted").readText())
    }

    @Test
    fun `truncated settings without backup salvage intact values after a comment`() {
        val file = root.resolve("test.jsonc")
        val original = """{/* comment */ "enabled":true,"unfinished":"""
        file.writeText(original)
        val config = object : Config("test") {
            val enabled by boolean(false)
        }
        config.load(root)
        config.flush()
        assertTrue(config.enabled)
        assertEquals(original, root.resolve("test.jsonc.corrupted").readText())
    }

    @Test
    fun `unreadable config blocks saves until a successful reload`() {
        val file = Files.createDirectory(root.resolve("test.jsonc"))
        val config = Config("test")
        config.load(root)
        assertTrue(config.writesBlocked)
        Files.delete(file)
        config.save()
        config.flush()
        assertFalse(file.exists())
        config.reload()
        config.flush()
        assertFalse(config.writesBlocked)
        assertTrue(file.exists())
    }
}
