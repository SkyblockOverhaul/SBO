package net.sbo.mod.utils.data

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import net.sbo.mod.utils.data.configs.achievements.AchievementsData
import net.sbo.mod.utils.data.configs.sbo.SboData
import org.slf4j.LoggerFactory
import java.io.IOException
import java.io.StringReader
import java.nio.charset.CharacterCodingException
import java.nio.file.AccessDeniedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/** Never replace an earlier rescue copy. Keep the live file in place until the replacement commits. */
internal fun preserveOriginal(file: Path, extension: String = "corrupted") {
    var index = 0
    while (true) {
        val suffix = if (index == 0) "" else ".$index"
        val backup = file.resolveSibling("${file.fileName}$suffix.$extension")
        try {
            Files.copy(file, backup)
            LoggerFactory.getLogger("sbo").warn("[sbo] Preserved $file in $backup")
            return
        } catch (_: FileAlreadyExistsException) {
            if (Files.isRegularFile(backup, LinkOption.NOFOLLOW_LINKS) && Files.mismatch(file, backup) == -1L) return
            index++
        }
    }
}

internal class NewerDataVersion(message: String) : IllegalArgumentException(message)

/** Protection follows the physical destination across profile, account and Alpha switches. */
internal class DataRecovery(private val backup: (Path) -> Unit = { preserveOriginal(it) }) {
    private val blocked = ConcurrentHashMap.newKeySet<Path>()
    private val logger = LoggerFactory.getLogger("sbo")

    fun writable(file: Path) = file.toAbsolutePath().normalize() !in blocked

    private fun block(file: Path, error: Exception) {
        blocked.add(file.toAbsolutePath().normalize())
        if (error is AccessDeniedException) FileAccessWarnings.shared.report(file, error)
        else logger.error("[sbo] Leaving $file untouched for this session", error)
    }

    /** The decoder signals damage even when it can salvage part of the file. */
    fun <T : Any> read(file: Path, allowPartial: Boolean = true, decode: (JsonObject, () -> Unit) -> T): T? {
        val text = try {
            retryFileAccess { Files.readString(file) }
        } catch (e: NoSuchFileException) {
            if (!Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) block(file, e)
            return null
        } catch (_: CharacterCodingException) {
            ""
        } catch (e: IOException) {
            block(file, e)
            return null
        }

        var damaged = false
        val value = try {
            val tree = readObject(text) { damaged = true }
            if (damaged && !allowPartial) null else decode(tree) { damaged = true }
        } catch (e: NewerDataVersion) {
            block(file, e)
            return null
        } catch (e: RuntimeException) {
            logger.warn("[sbo] Could not decode $file", e)
            damaged = true
            null
        }
        if (damaged && writable(file)) {
            try {
                retryFileAccess { backup(file) }
            } catch (e: IOException) {
                block(file, e)
            }
        }
        return if (damaged && !allowPartial) null else value
    }
}

/** Retain complete members of a truncated object, including the profiles nested inside it. */
internal fun readObject(text: String, comments: Boolean = false, damaged: () -> Unit): JsonObject {
    val root = JsonObject()
    JsonReader(StringReader(text)).use { reader ->
        reader.strictness = if (comments) Strictness.LENIENT else Strictness.STRICT
        fun readValue(depth: Int, add: (JsonElement) -> Unit) {
            require(depth < 64)
            when (reader.peek()) {
                JsonToken.BEGIN_OBJECT -> {
                    val obj = if (depth == 0) root else JsonObject()
                    add(obj)
                    reader.beginObject()
                    while (reader.hasNext()) {
                        val key = reader.nextName()
                        if (obj.has(key)) damaged()
                        readValue(depth + 1) { obj.add(key, it) }
                    }
                    reader.endObject()
                }
                JsonToken.BEGIN_ARRAY -> {
                    val array = JsonArray()
                    add(array)
                    reader.beginArray()
                    while (reader.hasNext()) readValue(depth + 1) { array.add(it) }
                    reader.endArray()
                }
                else -> add(JsonParser.parseReader(reader))
            }
        }
        try {
            require(reader.peek() == JsonToken.BEGIN_OBJECT)
            readValue(0) {}
            if (reader.peek() != JsonToken.END_DOCUMENT) damaged()
        } catch (_: IOException) {
            damaged()
        } catch (_: RuntimeException) {
            damaged()
        }
    }
    return root
}

/** Gson assigns explicit nulls even to non-null Kotlin fields. Omitting them restores constructor defaults. */
private fun removeNulls(element: JsonElement, damaged: () -> Unit) {
    val values = when (element) {
        is JsonObject -> element.asMap().values
        is JsonArray -> element.asList()
        else -> return
    }
    if (values.removeIf { it.isJsonNull }) damaged()
    values.forEach { removeNulls(it, damaged) }
}

/** Only probe individual fields when the normal, whole-object decode failed. */
internal fun <T : Any> Gson.recoverData(tree: JsonObject, type: Class<T>, damaged: () -> Unit): T {
    removeNulls(tree, damaged)
    fun decode(input: JsonObject): T {
        val value = requireNotNull(fromJson(input, type))
        if (value is SboData) value.effects.forEach { requireNotNull(it.name) }
        // Reject numbers which would fail the next save (e.g. an overflowing Float).
        require(toJsonTree(value).isJsonObject)
        return value
    }
    try {
        return decode(tree)
    } catch (_: RuntimeException) {
        damaged()
    }
    // Probe a failing map/list member in its original context so good counters and events survive.
    fun repair(element: JsonElement, accepts: (JsonElement) -> Boolean): JsonElement? {
        if (accepts(element)) return element
        return when (element) {
            is JsonObject -> JsonObject().apply {
                if (!accepts(this)) return null
                for ((key, value) in element.entrySet()) {
                    repair(value) { accepts(JsonObject().apply { add(key, it) }) }?.let { add(key, it) }
                }
            }
            is JsonArray -> JsonArray().apply {
                if (!accepts(this)) return null
                for (value in element) repair(value) { accepts(JsonArray().apply { add(it) }) }?.let { add(it) }
            }
            else -> null
        }
    }
    val fixed = repair(tree) { runCatching { decode(it.asJsonObject) }.isSuccess } as? JsonObject ?: JsonObject()
    if (fixed === tree) return decode(tree)
    tree.entrySet().clear()
    fixed.entrySet().forEach { tree.add(it.key, it.value) }
    return decode(tree)
}

/** Validate inactive profiles too, before they can be selected or silently dropped by the next save. */
internal fun <T : Any> Gson.decodeProfiles(
    tree: JsonObject, type: Class<T>, current: String, damaged: () -> Unit
): Pair<T, Map<String, JsonObject>> {
    val profiles = tree.get("profiles")
    if (profiles !is JsonObject) {
        if (profiles != null) damaged()
        return recoverData(tree, type, damaged) to emptyMap()
    }
    var active: T? = null
    val others = mutableMapOf<String, JsonObject>()
    for ((id, entry) in profiles.entrySet()) {
        if (entry !is JsonObject) {
            damaged()
            continue
        }
        val value = recoverData(entry, type, damaged)
        if (id == current) active = value else others[id] = entry
    }
    return (active ?: fromJson(JsonObject(), type)) to others
}

/** Prepare all replacements on private maps. A decoder failure leaves every original map intact. */
internal fun <T> stageProfiles(
    files: List<String>,
    profiles: (String) -> MutableMap<String, JsonObject>,
    prepare: (Map<String, MutableMap<String, JsonObject>>) -> T
): T {
    val staged = files.associateWith { file -> profiles(file).mapValuesTo(mutableMapOf()) { it.value.deepCopy() } }
    val result = prepare(staged)
    for ((file, next) in staged) profiles(file).apply { clear(); putAll(next) }
    return result
}

/** Migrate all three legacy unlock formats without discarding other counters or event metadata. */
internal fun Gson.loadAchievementsData(tree: JsonObject, damaged: () -> Unit): AchievementsData {
    val data = recoverData(tree, AchievementsData::class.java, damaged)
    if (tree.has("totalAchievements")) return data
    for ((key, value) in tree.entrySet()) {
        val id = key.toIntOrNull() ?: continue
        if (!value.isJsonPrimitive || !value.asJsonPrimitive.isBoolean) damaged()
        else if (value.asBoolean) data.totalAchievements[id] = 1
    }
    val unlocked = tree.get("unlocked")
    if (unlocked is JsonArray) {
        for (value in unlocked) {
            val id = if (value.isJsonPrimitive) value.asString.toIntOrNull() else null
            if (id == null) damaged() else data.totalAchievements[id] = 1
        }
    } else if (unlocked != null) damaged()
    data.achievements?.forEach { (id, earned) -> if (earned) data.totalAchievements[id] = 1 }
    return data
}
