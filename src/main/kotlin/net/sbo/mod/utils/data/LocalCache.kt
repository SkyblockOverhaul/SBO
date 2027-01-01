package net.sbo.mod.utils.data

import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import net.fabricmc.loader.api.FabricLoader
import net.sbo.mod.SBO
import net.sbo.mod.utils.time.TimeUtil

/**
 * The last answer of an API on disk, for the next start or for when the API can not answer. One typed value per file
 * in `<game dir>/.sbo` like [LocalStore], so it is not shared or synced with the configs. Nothing stays in memory.
 *
 * [maxAgeMillis]: a value saved longer ago than this is not read, null when it never gets too old. The age comes from
 * the time the file was last written.
 */
class LocalCache<T>(
    fileName: String,
    private val serializer: KSerializer<T>,
    private val maxAgeMillis: Long? = null,
) {
    /** Lazy, so an object that holds a cache can load before Fabric does, like in the unit tests. */
    private val file: Path by lazy { FabricLoader.getInstance().gameDir.resolve(".sbo").resolve(fileName) }

    /** Written to a temporary file first, so a crash never leaves half a file. */
    @Synchronized
    fun save(value: T) {
        runCatching {
            val text = json.encodeToString(serializer, value)
            retryFileAccess {
                Files.createDirectories(file.parent)
                val tmp = file.resolveSibling("${file.fileName}.tmp")
                Files.writeString(tmp, text)
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }
        }.onFailure {
            if (it is AccessDeniedException) FileAccessWarnings.shared.report(file, it)
            else SBO.logger.warn("Could not save $file", it)
        }
    }

    /** The saved value. Null when there is none, it is too old or the file can not be read. */
    @Synchronized
    fun read(): T? = runCatching {
        val text = retryFileAccess {
            if (Files.notExists(file) || isTooOld()) return null
            Files.readString(file)
        }
        json.decodeFromString(serializer, text)
    }.getOrElse {
        if (it is AccessDeniedException) FileAccessWarnings.shared.report(file, it)
        else SBO.logger.warn("Could not read $file", it)
        null
    }

    private fun isTooOld(): Boolean {
        val maxAge = maxAgeMillis ?: return false
        return TimeUtil.currentTimeMillis() - Files.getLastModifiedTime(file).toMillis() > maxAge
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** A cache of [T] in `.sbo/[fileName]`. */
        inline operator fun <reified T> invoke(fileName: String, maxAgeMillis: Long? = null): LocalCache<T> =
            LocalCache(fileName, serializer<T>(), maxAgeMillis)
    }
}
