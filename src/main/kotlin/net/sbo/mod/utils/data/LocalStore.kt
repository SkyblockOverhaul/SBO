package net.sbo.mod.utils.data

import com.google.gson.Gson
import com.google.gson.JsonPrimitive
import net.fabricmc.loader.api.FabricLoader
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.charset.CharacterCodingException
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.FileTime

// Stored in <game dir>/.sbo so shared configs don't include it
class LocalStore internal constructor(
    private val file: Path,
    private val warnings: FileAccessWarnings = FileAccessWarnings.shared,
    private val readText: (Path) -> String = Files::readString,
) {
    constructor(fileName: String) : this(FabricLoader.getInstance().gameDir.resolve(".sbo").resolve(fileName))
    private val gson = Gson()
    private val logger = LoggerFactory.getLogger("sbo")
    private var cache: Map<String, String> = emptyMap()
    private var cachedAt: FileTime? = null
    private var readDenied = false

    // Validate the previous payload under the lock, even if the caller never read it.
    internal var validatePayload: ((String) -> Any?)? = null

    internal fun reportAccessDenied(error: AccessDeniedException) = warnings.report(file, error)

    @Synchronized
    operator fun get(uuid: String): String? {
        try {
            // API requests read the key on the render thread. After a denial, probe once until access returns.
            if (readDenied) refreshCache() else retryFileAccess { refreshCache() }
            readDenied = false
        } catch (_: NoSuchFileException) {
            readDenied = false
            cachedAt = null
            return null
        } catch (e: AccessDeniedException) {
            readDenied = true
            reportAccessDenied(e)
        } catch (e: IOException) {
            logger.error("Could not read $file", e)
        }
        return cache[uuid]
    }

    private fun refreshCache() {
        val modified = Files.getLastModifiedTime(file)
        if (modified == cachedAt) return
        cache = readSnapshot {}
        cachedAt = modified
    }

    operator fun set(uuid: String, value: String?) {
        update(uuid, value)
    }

    internal fun update(key: String, value: String?): Boolean = try {
        retryFileAccess { write(key, value) }
        true
    } catch (e: AccessDeniedException) {
        reportAccessDenied(e)
        false
    } catch (e: Exception) {
        logger.error("Could not update $file", e)
        false
    }

    // Snapshot readers never modify the file or wait for the writer.
    internal fun readSnapshot(): Map<String, String> = retryFileAccess { readSnapshot {} }

    private fun readSnapshot(damaged: () -> Unit): Map<String, String> {
        val text = try {
            readText(file)
        } catch (e: NoSuchFileException) {
            if (!Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) throw e
            return emptyMap()
        } catch (_: CharacterCodingException) {
            damaged()
            return emptyMap()
        }
        return buildMap {
            for ((key, value) in readObject(text, damaged = damaged).entrySet()) {
                if (value is JsonPrimitive && value.isString) put(key, value.asString)
                else damaged()
            }
        }
    }

    // Let ProfileWrites retain a failed update for retry.
    internal fun writeProfile(key: String, text: String) = write(key, text)

    @Synchronized
    private fun write(key: String, text: String?) {
        Files.createDirectories(file.parent)
        // Lock a stable sibling since the data file is replaced.
        val lock = file.resolveSibling("${file.fileName}.lock")
        FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            channel.lock().use {
                var damaged = false
                val values = readSnapshot { damaged = true }.toMutableMap()
                values[key]?.let { old ->
                    if (runCatching { validatePayload?.invoke(old) }.isFailure) damaged = true
                }
                if (damaged) preserveOriginal(file)
                if (text == null) values.remove(key) else values[key] = text
                val tmp = file.resolveSibling("${file.fileName}.tmp")
                Files.writeString(tmp, gson.toJson(values))
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                cache = values
                cachedAt = runCatching { Files.getLastModifiedTime(file) }.getOrNull()
            }
        }
    }
}
