package net.sbo.mod.utils.data

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import net.fabricmc.loader.api.FabricLoader
import net.sbo.mod.SBO
import java.nio.channels.FileChannel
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
    internal fun readSnapshot(): Map<String, String> = try {
        requireNotNull(gson.fromJson<Map<String, String>>(Files.readString(file), mapType))
    } catch (_: NoSuchFileException) {
        emptyMap()
    }

    // Coordinate profile updates across game instances. Lock a stable sibling since the data file is replaced.
    internal fun writeProfile(key: String, text: String) {
        Files.createDirectories(file.parent)
        val lock = file.resolveSibling("${file.fileName}.lock")
        FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            channel.lock().use {
                val values = readSnapshot().toMutableMap()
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
