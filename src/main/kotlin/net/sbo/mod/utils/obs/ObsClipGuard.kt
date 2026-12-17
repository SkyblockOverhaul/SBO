package net.sbo.mod.utils.obs

import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

/**
 * Clip Controls in Chat only rename and delete what is surely an OBS clip on this PC: OBS on localhost, a video file
 * (not a folder or link) right in the recording folder of OBS, and for deleting still the file SBO clipped.
 * Anything else is left alone.
 */
internal object ObsClipGuard {
    private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "mov", "flv", "ts")
    private val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "[::1]", "::1")

    data class Fingerprint(val size: Long, val modifiedMillis: Long)

    /** Whether [address] is an OBS on this PC. Another PC's paths don't point at this PC's files. */
    fun isLocal(address: String): Boolean {
        val host = runCatching { URI.create(address.trim()).host }.getOrNull() ?: return false
        return host.lowercase() in LOCAL_HOSTS
    }

    /** Why SBO must not touch [clip], null if it is a clip in [recordDirectory] (the recording folder OBS named). */
    fun problem(clip: Path, recordDirectory: String?): String? {
        if (recordDirectory.isNullOrBlank()) return "OBS did not name its recording folder"
        if (!Files.isRegularFile(clip, LinkOption.NOFOLLOW_LINKS)) return "$clip is no regular file"
        if (!isVideo(clip)) return "$clip is no video"
        val folder = clip.toAbsolutePath().parent ?: return "$clip has no folder"
        val sameFolder = runCatching { Files.isSameFile(folder, Path.of(recordDirectory)) }.getOrDefault(false)
        return if (sameFolder) null else "$clip is not in the OBS recording folder $recordDirectory"
    }

    fun isVideo(clip: Path): Boolean = clip.fileName?.toString()?.substringAfterLast('.', "")?.lowercase() in VIDEO_EXTENSIONS

    fun fingerprint(clip: Path): Fingerprint? = runCatching {
        val attributes = Files.readAttributes(clip, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        if (attributes.isRegularFile) Fingerprint(attributes.size(), attributes.lastModifiedTime().toMillis()) else null
    }.getOrNull()
}
