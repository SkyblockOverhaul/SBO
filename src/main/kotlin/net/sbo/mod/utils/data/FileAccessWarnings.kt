package net.sbo.mod.utils.data

import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

// Reads and saves can fail on worker threads or before the player has joined a world.
internal class FileAccessWarnings {
    companion object {
        val shared = FileAccessWarnings()
    }

    private val reportedFolders = ConcurrentHashMap.newKeySet<Path>()
    private val pending = ConcurrentLinkedQueue<Path>()

    fun report(file: Path) {
        val path = file.toAbsolutePath().normalize()
        if (reportedFolders.add(path.parent)) pending.add(path)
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
