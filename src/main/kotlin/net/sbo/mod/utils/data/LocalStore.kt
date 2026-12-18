package net.sbo.mod.utils.data

import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonToken
import net.fabricmc.loader.api.FabricLoader
import net.sbo.mod.SBO
import org.slf4j.LoggerFactory
import java.io.IOException
import java.io.StringReader
import java.nio.channels.FileChannel
import java.nio.charset.CharacterCodingException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.FileTime

// Stored in <game dir>/.sbo so shared configs don't include it
class LocalStore internal constructor(private val file: Path) {
    constructor(fileName: String) : this(FabricLoader.getInstance().gameDir.resolve(".sbo").resolve(fileName))
    private val gson = Gson()
    private val mapType = object : TypeToken<MutableMap<String, String>>() {}.type

    private var cache: Map<String, String> = emptyMap()
    private var cachedAt: FileTime? = null

    // Reload if another instance changed it
    @Synchronized
    private fun readAll(): Map<String, String> {
        val modified = runCatching { Files.getLastModifiedTime(file) }.getOrNull()
        if (modified == cachedAt) return cache
        cache = try {
            if (modified != null) gson.fromJson<Map<String, String>>(Files.readString(file), mapType).orEmpty() else emptyMap()
        } catch (e: Exception) {
            SBO.logger.error("Could not read $file", e)
            emptyMap()
        }
        cachedAt = modified
        return cache
    }

    operator fun get(uuid: String): String? = readAll()[uuid]

    // null removes
    @Synchronized
    operator fun set(uuid: String, value: String?) {
        val values = readAll().toMutableMap()
        if (value == null) values.remove(uuid) else values[uuid] = value
        Files.createDirectories(file.parent)
        replace(values)
        cache = values
        cachedAt = runCatching { Files.getLastModifiedTime(file) }.getOrNull()
    }

    // Profile readers can read the old or new atomic snapshot without waiting for the writer.
    internal fun readSnapshot(): Map<String, String> = readSnapshot(beforeRecovery = {})

    private fun readSnapshot(beforeRecovery: () -> Unit): Map<String, String> {
        val text = try {
            Files.readString(file)
        } catch (_: NoSuchFileException) {
            return emptyMap()
        } catch (_: CharacterCodingException) {
            beforeRecovery()
            return emptyMap()
        }
        val values = try {
            gson.fromJson<Map<String, String>>(text, mapType)
        } catch (_: JsonSyntaxException) {
            null
        }
        if (values != null) return values
        beforeRecovery()
        return recoverProfiles(text)
    }

    // Keep complete string entries even if a later value is truncated or has the wrong shape.
    private fun recoverProfiles(text: String): Map<String, String> {
        val recovered = mutableMapOf<String, String>()
        val reader = gson.newJsonReader(StringReader(text))
        try {
            if (reader.peek() != JsonToken.BEGIN_OBJECT) return emptyMap()
            reader.beginObject()
            while (reader.hasNext()) {
                val key = reader.nextName()
                if (reader.peek() == JsonToken.STRING) recovered[key] = reader.nextString()
                else reader.skipValue()
            }
        } catch (_: IOException) {
            // The reader is backed by a string. A syntax error or EOF ends the recoverable prefix.
        }
        return recovered
    }

    // Copy under the writer lock before replacing anything. A failed backup must abort the write.
    private fun backupCorrupted() {
        var index = 0
        while (true) {
            val suffix = if (index == 0) "" else ".$index"
            val backup = file.resolveSibling("${file.fileName}$suffix.corrupted")
            try {
                Files.copy(file, backup)
                LoggerFactory.getLogger("sbo").warn("[sbo] Preserved damaged profile data in $backup")
                return
            } catch (_: FileAlreadyExistsException) {
                index++
            }
        }
    }

    // Coordinate profile updates across game instances. Lock a stable sibling since the data file is replaced.
    internal fun writeProfile(key: String, text: String) {
        Files.createDirectories(file.parent)
        val lock = file.resolveSibling("${file.fileName}.lock")
        FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            channel.lock().use {
                val values = readSnapshot(::backupCorrupted).toMutableMap()
                values[key] = text
                replace(values)
            }
        }
    }

    private fun replace(values: Map<String, String>) {
        val tmp = file.resolveSibling("${file.fileName}.tmp")
        Files.writeString(tmp, gson.toJson(values))
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
