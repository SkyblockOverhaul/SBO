package net.sbo.mod.utils.data

import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

// A scanner or indexer can briefly lock a file on Windows. Try five times before reporting it.
internal inline fun <T> retryFileAccess(
    retryOn: Class<out IOException> = AccessDeniedException::class.java,
    operation: () -> T,
): T {
    for (attempt in 1..4) {
        try {
            return operation()
        } catch (e: IOException) {
            if (!retryOn.isInstance(e)) throw e
            try {
                Thread.sleep(50L * attempt)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw e
            }
        }
    }
    return operation()
}

// Reads and saves can fail on worker threads or before the player has joined a world.
internal class FileAccessWarnings(
    private val log: (Path, AccessDeniedException) -> Unit = { file, error ->
        LoggerFactory.getLogger("sbo").warn("[SBO] Access denied for $file", error)
    },
) {
    companion object {
        val shared = FileAccessWarnings()
    }

    private val reportedFolders = ConcurrentHashMap.newKeySet<Path>()
    private val pending = ConcurrentLinkedQueue<Path>()

    fun report(file: Path, error: AccessDeniedException) {
        val path = file.toAbsolutePath().normalize()
        if (!reportedFolders.add(path.parent)) return
        log(path, error)
        pending.add(path)
    }

    fun nextMessage(gameDir: Path): String? {
        val file = pending.poll() ?: return null
        val root = gameDir.toAbsolutePath().normalize()
        val name = if (file.startsWith(root)) root.relativize(file) else file.fileName
        val effect = when (file.fileName.toString()) {
            "sbo-auth.json" -> "Sign-in and Cloud Sync may fail."
            else -> "Some data may not load or save."
        }
        return "§6[SBO] §cCan't access §f$name§c. $effect " +
            "§eIn your Minecraft instance folder, give your user account read and write access to this file and its folder, then restart Minecraft."
    }
}
