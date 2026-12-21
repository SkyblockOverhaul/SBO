package net.sbo.mod.guis.addons

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.fabricmc.loader.api.FabricLoader
import net.fabricmc.loader.api.metadata.ModOrigin
import net.minecraft.SharedConstants
import net.sbo.mod.SBO
import net.sbo.mod.config.ModVersion
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.http.Http
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.jvm.optionals.getOrNull

/** Modrinth release info needed for one-click addon installation and SHA-512 verification. */
internal data class AddonRelease(
    val versionId: String,
    val versionNumber: String,
    val fileName: String,
    val downloadUrl: String,
    val sha512: String,
    val sizeBytes: Long,
)

/** Action completed on disk that takes effect after restarting Minecraft. */
internal enum class PendingAddonAction { INSTALLED, UPDATED, REMOVED }

/** Current remote availability for one addon on the active Minecraft version. */
internal enum class RemoteState { LOADING, READY, COMING_SOON, ERROR }

/** Combined local and remote status shown by one card in AddonsGui. */
internal data class AddonState(
    val installedVersion: String?,
    val installedJar: Path?,
    val remoteState: RemoteState,
    val latest: AddonRelease?,
    val remoteError: String?,
    val updateAvailable: Boolean,
    val downloading: Boolean,
    val progress: Float,
    val pending: PendingAddonAction?,
    val lastError: String?,
) {
    val installed: Boolean get() = installedVersion != null
}

/**
 * Checks official addon releases on Modrinth and installs verified JARs directly into the Fabric mods folder.
 * Downloads run off-thread with SHA-512 checks and atomic file replacement.
 */
internal object AddonInstaller {
    private const val MAX_JAR_BYTES = 50L * 1024L * 1024L
    private const val BUFFER_SIZE = 32 * 1024
    private const val TIMEOUT_SECONDS = 30L
    private const val ALLOWED_DOWNLOAD_HOST = "cdn.modrinth.com"
    private val SAFE_JAR_NAME = Regex("""^[A-Za-z0-9][A-Za-z0-9._+-]{0,120}\.jar$""")
    private val VERSION_REGEX = Regex("""(\d+\.\d+\.\d+|\d+\.\d+)""")

    private val downloadExecutor = Executors.newSingleThreadExecutor { runnable ->
        Executors.defaultThreadFactory().newThread(runnable).apply {
            name = "SBO-Addon-Download"
            isDaemon = true
        }
    }

    private val downloadClient: HttpClient = HttpClient.newBuilder()
        .executor(downloadExecutor)
        .connectTimeout(Duration.ofSeconds(TIMEOUT_SECONDS))
        .followRedirects(HttpClient.Redirect.NEVER)
        .build()

    private val userAgent: String by lazy {
        "SBO-Kotlin-Mod/${SBO.version}+${SharedConstants.getCurrentVersion().name()}"
    }

    val modsDir: Path by lazy { FabricLoader.getInstance().gameDir.resolve("mods") }

    private val states = ConcurrentHashMap<String, AddonState>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private var fetchedOnce = false

    fun addListener(listener: () -> Unit): () -> Unit {
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    private fun notifyListeners() {
        for (listener in listeners) listener()
    }

    fun hasPendingRestart(): Boolean = states.values.any { it.pending != null }

    fun installedCount(): Int = AddonCatalog.OFFICIAL.count { installedVersion(it.id) != null }

    fun stateOf(spec: AddonSpec): AddonState = states.computeIfAbsent(spec.id) {
        AddonState(
            installedVersion = installedVersion(spec.id),
            installedJar = installedJar(spec.id),
            remoteState = RemoteState.LOADING,
            latest = null,
            remoteError = null,
            updateAvailable = false,
            downloading = false,
            progress = 0f,
            pending = null,
            lastError = null,
        )
    }

    /** Deletes superseded addon JARs that were locked by Windows during a previous session. */
    fun cleanupPendingJars() {
        val pending = DataManager.sboData.pendingAddonCleanup
        if (pending.isEmpty()) return
        val dir = modsDir
        val remaining = mutableListOf<String>()
        var changed = false
        for (name in pending) {
            if (!SAFE_JAR_NAME.matches(name)) {
                changed = true
                continue
            }
            val target = dir.resolve(name).normalize()
            if (target.parent != dir.normalize()) {
                changed = true
                continue
            }
            if (!Files.exists(target)) {
                changed = true
                continue
            }
            val deleted = runCatching { Files.deleteIfExists(target) }.getOrDefault(false)
            if (deleted) changed = true else remaining.add(name)
        }
        if (changed) {
            pending.clear()
            pending.addAll(remaining)
            DataManager.sboData.save()
        }
    }

    /** Loads Modrinth metadata for every official addon on the running Minecraft version. */
    fun refreshAll(force: Boolean = false) {
        if (fetchedOnce && !force) return
        fetchedOnce = true
        for (spec in AddonCatalog.OFFICIAL) fetchOne(spec)
    }

    private fun fetchOne(spec: AddonSpec) {
        update(spec) {
            it.copy(
                installedVersion = installedVersion(spec.id),
                installedJar = installedJar(spec.id),
                remoteState = RemoteState.LOADING,
                remoteError = null,
            )
        }
        val loaders = URLEncoder.encode("""["fabric"]""", StandardCharsets.UTF_8)
        val mc = URLEncoder.encode("""["${SBO.mcVersion}"]""", StandardCharsets.UTF_8)
        val url = "https://api.modrinth.com/v2/project/${spec.modrinthSlug}/version?loaders=$loaders&game_versions=$mc"
        Http.sendGetRequest(url).toJson<List<ModrinthAddonVersion>>(ignoreUnknownKeys = true) { versions ->
            val release = versions.firstNotNullOfOrNull(::toRelease)
            update(spec) { current ->
                if (release == null) {
                    current.copy(remoteState = RemoteState.COMING_SOON, latest = null, updateAvailable = false, remoteError = null)
                } else {
                    val newer = current.installedVersion != null && compareVersions(current.installedVersion, release.versionNumber) < 0
                    current.copy(remoteState = RemoteState.READY, latest = release, updateAvailable = newer, remoteError = null)
                }
            }
        }.error { err ->
            val message = err.message.orEmpty()
            val notFound = "404" in message || "Not Found" in message
            update(spec) { current ->
                if (notFound) {
                    current.copy(remoteState = RemoteState.COMING_SOON, latest = null, updateAvailable = false, remoteError = null)
                } else {
                    current.copy(remoteState = RemoteState.ERROR, remoteError = "Could not reach Modrinth.")
                }
            }
        }
    }

    /** Downloads and verifies the latest Modrinth JAR into mods/ on a background thread. */
    fun install(spec: AddonSpec, onDone: (Boolean, String) -> Unit) {
        val current = stateOf(spec)
        val release = current.latest
        if (current.downloading || release == null) return
        if (!SAFE_JAR_NAME.matches(release.fileName)) {
            onDone(false, "Refused unsafe filename from Modrinth.")
            return
        }
        val uri = runCatching { URI.create(release.downloadUrl) }.getOrNull()
        if (uri == null || !uri.scheme.equals("https", true) || !uri.host.equals(ALLOWED_DOWNLOAD_HOST, true)) {
            onDone(false, "Refused download host outside Modrinth CDN.")
            return
        }
        val wasInstalled = current.installed
        val oldJar = current.installedJar
        update(spec) { it.copy(downloading = true, progress = 0f, lastError = null) }
        CompletableFuture.runAsync({
            try {
                Files.createDirectories(modsDir)
                val dest = modsDir.resolve(release.fileName).normalize()
                if (dest.parent != modsDir.normalize()) throw IOException("Invalid target path.")
                val part = modsDir.resolve(".${release.fileName}.part")
                downloadVerified(uri, part, release.sha512, release.sizeBytes) { ratio ->
                    update(spec) { it.copy(progress = ratio) }
                }
                moveAtomic(part, dest)
                if (oldJar != null && oldJar.normalize() != dest) {
                    scheduleCleanup(oldJar)
                }
                val action = if (wasInstalled) PendingAddonAction.UPDATED else PendingAddonAction.INSTALLED
                update(spec) {
                    it.copy(
                        downloading = false,
                        progress = 1f,
                        updateAvailable = false,
                        pending = action,
                        lastError = null,
                    )
                }
                val verb = if (wasInstalled) "updated to" else "installed"
                onDone(true, "${spec.name} ${release.versionNumber} $verb. Restart Minecraft to load it.")
            } catch (e: Exception) {
                SBO.logger.error("Failed to install addon ${spec.id}", e)
                val reason = e.message?.takeIf { it.isNotBlank() } ?: "Download failed."
                update(spec) { it.copy(downloading = false, progress = 0f, lastError = reason) }
                onDone(false, reason)
            }
        }, downloadExecutor)
    }

    /** Attempts to remove the addon JAR from mods/. Reports locked JARs cleanly on Windows. */
    fun remove(spec: AddonSpec, onDone: (Boolean, String) -> Unit) {
        val jar = installedJar(spec.id)
        if (jar == null || !Files.exists(jar)) {
            onDone(false, "Could not locate the ${spec.name} JAR in mods/.")
            return
        }
        val deleted = runCatching { Files.deleteIfExists(jar) }.getOrDefault(false)
        if (deleted) {
            update(spec) { it.copy(pending = PendingAddonAction.REMOVED, lastError = null) }
            onDone(true, "Removed ${jar.fileName}. Restart Minecraft to apply.")
            return
        }
        val name = jar.fileName.toString()
        if (SAFE_JAR_NAME.matches(name) && DataManager.sboData.pendingAddonCleanup.add(name)) {
            DataManager.sboData.save()
        }
        onDone(false, "Windows locks loaded JARs while Minecraft runs. Close Minecraft and delete $name from mods/.")
    }

    private fun scheduleCleanup(oldJar: Path) {
        val deleted = runCatching { Files.deleteIfExists(oldJar) }.getOrDefault(false)
        if (deleted) return
        val name = oldJar.fileName.toString()
        if (SAFE_JAR_NAME.matches(name) && DataManager.sboData.pendingAddonCleanup.add(name)) {
            DataManager.sboData.save()
        }
    }

    private fun downloadVerified(
        uri: URI,
        part: Path,
        expectedSha512: String,
        expectedSize: Long,
        onProgress: (Float) -> Unit,
    ) {
        val request = HttpRequest.newBuilder(uri)
            .GET()
            .timeout(Duration.ofSeconds(TIMEOUT_SECONDS))
            .header("User-Agent", userAgent)
            .build()
        val response = downloadClient.send(request, HttpResponse.BodyHandlers.ofInputStream())
        if (response.statusCode() !in 200..299) {
            response.body().use { }
            throw IOException("Modrinth returned HTTP ${response.statusCode()}.")
        }
        val total = response.headers().firstValueAsLong("Content-Length").orElse(expectedSize)
        val digest = MessageDigest.getInstance("SHA-512")
        try {
            response.body().use { rawIn ->
                copyVerified(rawIn, part, total, digest, onProgress)
            }
            verifySha512(digest, expectedSha512)
        } catch (e: Exception) {
            deleteQuietly(part)
            throw e
        }
    }

    private fun verifySha512(digest: MessageDigest, expectedSha512: String) {
        val actualSha512 = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
        if (!actualSha512.equals(expectedSha512, ignoreCase = true)) {
            throw IOException("SHA-512 checksum mismatch.")
        }
    }

    private fun copyVerified(
        rawIn: InputStream,
        part: Path,
        total: Long,
        digest: MessageDigest,
        onProgress: (Float) -> Unit,
    ) {
        var copied = 0L
        var lastReported = -1
        BufferedInputStream(rawIn, BUFFER_SIZE).use { input ->
            Files.newOutputStream(part).use { rawOut ->
                BufferedOutputStream(rawOut, BUFFER_SIZE).use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        copied += read
                        if (copied > MAX_JAR_BYTES) throw IOException("File exceeds ${MAX_JAR_BYTES / 1024 / 1024} MB limit.")
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        if (total > 0L) {
                            val pct = (copied * 100L / total).toInt().coerceIn(0, 100)
                            if (pct != lastReported) {
                                lastReported = pct
                                onProgress(pct / 100f)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun deleteQuietly(path: Path) {
        try {
            Files.deleteIfExists(path)
        } catch (_: Exception) {
            return
        }
    }

    private fun moveAtomic(source: Path, target: Path) {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun update(spec: AddonSpec, transform: (AddonState) -> AddonState) {
        states.compute(spec.id) { _, existing ->
            val base = existing ?: stateOf(spec)
            transform(base)
        }
        notifyListeners()
    }

    private fun installedVersion(modId: String): String? =
        FabricLoader.getInstance().getModContainer(modId).getOrNull()?.metadata?.version?.friendlyString

    private fun installedJar(modId: String): Path? {
        val origin = FabricLoader.getInstance().getModContainer(modId).getOrNull()?.origin ?: return null
        if (origin.kind != ModOrigin.Kind.PATH) return null
        val root = modsDir.normalize()
        return origin.paths.firstOrNull { path ->
            val normalized = path.normalize()
            normalized.parent == root && normalized.fileName.toString().endsWith(".jar", true)
        }
    }

    private fun toRelease(version: ModrinthAddonVersion): AddonRelease? {
        val file = version.files.firstOrNull { it.primary } ?: version.files.firstOrNull() ?: return null
        val sha512 = file.hashes["sha512"]?.takeIf { it.isNotBlank() } ?: return null
        return AddonRelease(
            versionId = version.id,
            versionNumber = version.versionNumber,
            fileName = file.filename,
            downloadUrl = file.url,
            sha512 = sha512,
            sizeBytes = file.size,
        )
    }

    private fun compareVersions(local: String, published: String): Int {
        val cleaned = published.removeSuffix("-${SBO.mcVersion}").removeSuffix("+${SBO.mcVersion}")
        val a = ModVersion.parse(local)
        val b = ModVersion.parse(cleaned)
        if (a != null && b != null) return a.compareTo(b)
        val pa = (VERSION_REGEX.find(local)?.value ?: local).split('.').map { it.toIntOrNull() ?: 0 }
        val pb = (VERSION_REGEX.find(cleaned)?.value ?: cleaned).split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val diff = pa.getOrElse(i) { 0 } - pb.getOrElse(i) { 0 }
            if (diff != 0) return diff
        }
        return 0
    }

    @Serializable
    private data class ModrinthAddonVersion(
        val id: String,
        @SerialName("version_number")
        val versionNumber: String,
        val files: List<ModrinthFile> = emptyList(),
    )

    @Serializable
    private data class ModrinthFile(
        val url: String,
        val filename: String,
        val primary: Boolean = false,
        val size: Long = 0L,
        val hashes: Map<String, String> = emptyMap(),
    )
}
