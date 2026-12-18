package net.sbo.mod.utils.obs

import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

/**
 * Clip Controls in Chat only rename and delete what is surely an OBS clip on this PC: OBS on localhost, a video file
 * (not a folder or link) right in the recording folder of OBS, saved by SBO's own request alone, and for deleting
 * still the file SBO clipped. Anything else is left alone.
 */
internal object ObsClipGuard {
    private const val SAVED_EVENT = "ReplayBufferSaved"

    private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "mov", "flv", "ts")
    private val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "[::1]", "::1")

    data class Fingerprint(val size: Long, val modifiedMillis: Long)

    data class NewClip(val path: Path?, val problem: String?)

    /**
     * The clip of the save SBO just asked for in [session] (subscribed to [ObsWebSocket.OUTPUT_EVENTS]). OBS doesn't
     * tie a saved file to the request, so SBO only trusts the one save it saw: a second one within [settleMs] (or one
     * that was on its way already, like a hotkey save around a drop) leaves both files alone.
     */
    fun newClip(session: ObsWebSocket.Session, waitMs: Long, settleMs: Long): NewClip {
        val saved = session.event(SAVED_EVENT, waitMs) ?: return NewClip(null, "OBS did not name the new clip in time")
        if (session.event(SAVED_EVENT, settleMs) != null) return NewClip(null, "OBS saved another clip at the same time")
        val path = saved.get("savedReplayPath")?.takeUnless { it.isJsonNull }?.asString ?: return NewClip(null, "OBS did not name the new clip")
        return runCatching { NewClip(Path.of(path), null) }.getOrElse { NewClip(null, "OBS named no valid path") }
    }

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
