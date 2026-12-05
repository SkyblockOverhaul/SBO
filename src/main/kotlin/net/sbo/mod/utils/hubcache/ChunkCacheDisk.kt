package net.sbo.mod.utils.hubcache

import net.minecraft.SharedConstants
import net.minecraft.nbt.NbtAccounter
import net.minecraft.nbt.NbtIo
import net.minecraft.world.level.chunk.PalettedContainerFactory
import net.sbo.mod.SBOKotlin
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.utils.data.SboFolder
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Reads and writes the chunk cache of one area to `config/sbo/chunk-cache/<server>/<area>.dat`.
 *
 * All file work runs on one low priority thread, so the client thread never waits for the disk and no two tasks
 * touch the same snapshot at once. Chunks are streamed one at a time. Only one chunk is ever held as NBT, never the
 * whole file.
 *
 * File: gzip stream of magic, format, game version, then per chunk `true`, packed pos and the NBT of
 * [ChunkSnapshot.toTag], ended by `false`. Files of another game version are ignored and replaced on the next save.
 */
object ChunkCacheDisk {
    private const val MAGIC = 0x53424F43
    private const val FORMAT = 1
    private const val BUFFER = 1 shl 16
    /** Far above a real chunk, only guards against broken files. */
    private const val MAX_CHUNK_BYTES = 16L shl 20
    private const val CLOSE_WAIT_SECONDS = 10L

    private val NAME_UNSAFE = Regex("[^a-z0-9._-]")

    private var executor: ExecutorService? = null

    /**
     * File of [area] on [server]. Both are lowercased and made safe for a file name.
     *
     * @param server Server address without port, see [serverKey].
     * @param area Lowercase tab list area.
     */
    fun file(server: String, area: String): Path =
        SboFolder.chunkCache.resolve(safeName(server)).resolve(safeName(area) + ".dat")

    /** Address of the current server without port and without `mc.` or `www.`. Null in singleplayer. */
    fun serverKey(): String? {
        val ip = mc.currentServer?.ip ?: return null
        return ip.substringBefore(':').trim().lowercase().removePrefix("mc.").removePrefix("www.").ifEmpty { null }
    }

    /**
     * Reads [file] in the background and hands the chunks to [onLoaded] on the client thread. A missing or unreadable
     * file gives an empty map. Chunks that no longer decode are left out.
     */
    fun load(file: Path, factory: PalettedContainerFactory, onLoaded: (Map<Long, ChunkSnapshot>) -> Unit) {
        submit {
            val chunks = read(file, factory)
            mc.execute { onLoaded(chunks) }
        }
    }

    /**
     * Writes [chunks] to [file] in the background. The map is read while the task runs, so it must not be one that
     * still changes in bulk. A temp file is moved over the old one at the end, a crash keeps the old file.
     */
    fun save(file: Path, factory: PalettedContainerFactory, chunks: Map<Long, ChunkSnapshot>) {
        submit { write(file, factory, chunks) }
    }

    /** Lets queued saves finish, waits at most [CLOSE_WAIT_SECONDS]. Called when the game closes. */
    fun shutdown() {
        val current = executor ?: return
        executor = null
        current.shutdown()
        try {
            if (!current.awaitTermination(CLOSE_WAIT_SECONDS, TimeUnit.SECONDS)) {
                SBOKotlin.logger.warn("[HubChunkCache] Saving the chunk cache took too long, it was not finished")
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun submit(task: () -> Unit) {
        val current = executor ?: Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "SBO Chunk Cache IO").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        }.also { executor = it }
        try {
            current.execute {
                try {
                    task()
                } catch (e: Exception) {
                    SBOKotlin.logger.warn("[HubChunkCache] Chunk cache file task failed", e)
                }
            }
        } catch (_: RejectedExecutionException) {
            SBOKotlin.logger.debug("[HubChunkCache] Chunk cache file task skipped, the game is closing")
        }
    }

    private fun read(file: Path, factory: PalettedContainerFactory): Map<Long, ChunkSnapshot> {
        if (!Files.isRegularFile(file)) return emptyMap()
        val chunks = HashMap<Long, ChunkSnapshot>()
        var skipped = 0
        try {
            Files.newInputStream(file).use { raw ->
                GZIPInputStream(raw, BUFFER).use { gzip ->
                    val input = DataInputStream(BufferedInputStream(gzip, BUFFER))
                    if (input.readInt() != MAGIC || input.readInt() != FORMAT || input.readUTF() != gameVersion()) return emptyMap()
                    while (input.readBoolean()) {
                        val key = input.readLong()
                        val tag = NbtIo.read(input, NbtAccounter.create(MAX_CHUNK_BYTES))
                        val snapshot = ChunkSnapshot.fromTag(tag, factory)
                        if (snapshot != null) chunks[key] = snapshot else skipped++
                    }
                }
            }
        } catch (_: EOFException) {
            SBOKotlin.logger.warn("[HubChunkCache] {} ends early, kept the {} chunks before", file, chunks.size)
        } catch (e: Exception) {
            SBOKotlin.logger.warn("[HubChunkCache] Could not read {}, kept the {} chunks before", file, chunks.size, e)
        }
        SBOKotlin.logger.info("[HubChunkCache] Loaded {} chunks from {}, skipped {}", chunks.size, file.fileName, skipped)
        return chunks
    }

    private fun write(file: Path, factory: PalettedContainerFactory, chunks: Map<Long, ChunkSnapshot>) {
        Files.createDirectories(file.parent)
        val temp = file.resolveSibling(file.fileName.toString() + ".tmp")
        var written = 0
        try {
            Files.newOutputStream(temp).use { raw ->
                FastGzip(raw).use { gzip ->
                    val out = DataOutputStream(BufferedOutputStream(gzip, BUFFER))
                    out.writeInt(MAGIC)
                    out.writeInt(FORMAT)
                    out.writeUTF(gameVersion())
                    for ((key, snapshot) in chunks) {
                        val tag = try {
                            snapshot.toTag(factory)
                        } catch (e: RuntimeException) {
                            SBOKotlin.logger.debug("[HubChunkCache] Skipped a chunk that could not be saved", e)
                            continue
                        }
                        out.writeBoolean(true)
                        out.writeLong(key)
                        NbtIo.write(tag, out)
                        written++
                    }
                    out.writeBoolean(false)
                    out.flush()
                }
            }
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING)
            }
            SBOKotlin.logger.info("[HubChunkCache] Saved {} chunks to {}", written, file.fileName)
        } catch (e: Exception) {
            Files.deleteIfExists(temp)
            throw e
        }
    }

    private fun gameVersion(): String = SharedConstants.getCurrentVersion().name()

    private fun safeName(name: String): String {
        val safe = name.lowercase().replace(NAME_UNSAFE, "_")
        return if (safe.isEmpty() || safe.all { it == '.' }) "_" else safe
    }

    /** Fastest gzip level. The files are rewritten whole, speed matters more than a few MB. */
    private class FastGzip(out: OutputStream) : GZIPOutputStream(out, BUFFER) {
        init {
            def.setLevel(Deflater.BEST_SPEED)
        }
    }
}
