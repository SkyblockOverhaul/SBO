package net.sbo.mod.general

import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.Style
import net.minecraft.util.Util
import net.sbo.mod.SBO.mc
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.http.Http
import net.sbo.mod.utils.http.HttpRequestHandle
import java.io.IOException
import java.io.UncheckedIOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPInputStream
import kotlin.Pair
import kotlin.text.MatchResult
import kotlin.use

object LogsCopier {
    internal const val MAX_LOG_BYTES = 10 * 1024 * 1024
    private const val MAX_LOG_LINES = 25_000
    private const val TOO_LARGE = "§c[SBO] Log exceeds the mclo.gs limit of 10 MiB or 25,000 lines."
    private const val UPLOAD_FAILED = "§c[SBO] Could not upload the log to mclo.gs. Please try again later."

    private val filePattern = Regex("""(\d{4}-\d{2}-\d{2})-(\d+)\.log\.gz""")
    private val timePattern = Regex("""\[(\d{2}:\d{2}):\d{2}]""")
    private val formatter = DateTimeFormatter.ofPattern("HH:mm")

    internal fun getLogFiles(logsDir: Path = FabricLoader.getInstance().gameDir.resolve("logs")): Map<String, Path> {
        return buildMap {
            put("latest", logsDir.resolve("latest.log"))

            if (!Files.isDirectory(logsDir)) return@buildMap

            val archives = try {
                Files.list(logsDir).use { files ->
                    files.iterator().asSequence()
                        .mapNotNull { file -> filePattern.matchEntire(file.fileName.toString())?.let { file to it } }
                        .sortedWith(
                            compareByDescending<Pair<Path, MatchResult>> {
                                it.second.groupValues[1]
                            }.thenByDescending {
                                it.second.groupValues[2].toIntOrNull() ?: 0
                            }
                        )
                        .take(5)
                        .toList()
                }
            } catch (_: IOException) {
                return@buildMap
            } catch (_: UncheckedIOException) {
                return@buildMap
            }

            archives.forEach { (file, match) ->
                val date = match.groupValues[1]

                val time = try {
                    val prefix = readBytes(file, 64 * 1024).decodeToString()
                    timePattern.find(prefix)?.groupValues?.get(1)
                } catch (_: IOException) {
                    null
                } ?: try {
                    Files.getLastModifiedTime(file).toInstant().atZone(ZoneId.systemDefault()).format(formatter)
                } catch (_: IOException) {
                    return@forEach
                }

                val base = "$date-$time"
                var name = base
                var index = 2

                while (containsKey(name)) {
                    name = "$base-${index++}"
                }

                put(name, file)
            }
        }
    }

    private fun readBytes(file: Path, limit: Int): ByteArray = Files.newInputStream(file).use { input ->
        // Read the logs if it's in a .gz
        if (file.toString().endsWith(".gz")) {
            GZIPInputStream(input).use { it.readNBytes(limit) }
        } else { // Read it normally if it's the latest log
            input.readNBytes(limit)
        }
    }

    fun uploadLogs(name: String) {
        val logsDir = FabricLoader.getInstance().gameDir.resolve("logs")
        Util.nonCriticalIoPool().execute {
            upload(
                logsDir, name,
                post = { Http.sendPostRequest("https://api.mclo.gs/1/log", it) },
                success = { url -> mc.execute { copyLink(url) } },
                failure = { message -> mc.execute { Chat.chat(message) } }
            )
        }
    }

    internal fun upload(
        logsDir: Path,
        name: String,
        post: (String) -> HttpRequestHandle,
        success: (URI) -> Unit,
        failure: (String) -> Unit
    ) {
        val file = if (name == "latest") logsDir.resolve("latest.log") else getLogFiles(logsDir)[name]
        if (file == null || !Files.isRegularFile(file)) {
            return failure("§c[SBO] Log file not found: $name")
        }
        val logs = try {
            val bytes = readBytes(file, MAX_LOG_BYTES + 1)
            if (bytes.size > MAX_LOG_BYTES) return failure(TOO_LARGE)
            bytes.decodeToString(throwOnInvalidSequence = true)
        } catch (_: IOException) {
            return failure("§c[SBO] Could not read $name. The log may be unavailable or damaged.")
        }
        if (logs.isBlank()) return failure("§c[SBO] The selected log is empty.")
        val lineLimit = if (logs.endsWith('\n') || logs.endsWith('\r')) MAX_LOG_LINES + 1 else MAX_LOG_LINES
        if (logs.lineSequence().drop(lineLimit).any()) return failure(TOO_LARGE)

        val body = buildJsonObject {
            put("content", logs)
            put("source", "SBO")
        }

        // Copy the logs link to clipboard after getting it from mclo.gs' api
        val request = try {
            post(body.toString())
        } catch (_: IOException) {
            return failure(UPLOAD_FAILED)
        }
        request.toJsonObject { data ->
            val url = data["url"]?.jsonPrimitive?.content?.let(URI::create)
            if (data["success"]?.jsonPrimitive?.booleanOrNull == true && url != null &&
                url.scheme == "https" && url.host == "mclo.gs" && url.path.length > 1
            ) success(url) else failure(UPLOAD_FAILED)
        }.error { failure(UPLOAD_FAILED) }
    }

    private fun copyLink(url: URI) {
        mc.keyboardHandler.clipboard = url.toString()
        val hoverText = Component.literal("Click to open the logs").withStyle(ChatFormatting.YELLOW)
        val hoverEvent = HoverEvent.ShowText(hoverText)
        val clickEvent = ClickEvent.OpenUrl(url)
        val component = Component.literal("§a[SBO] We copied the link to the logs to your clipboard! (§b$url§a), you can paste it in #mod-support if you need help with something")
            .setStyle(
                Style.EMPTY
                    .withClickEvent(clickEvent)
                    .withHoverEvent(hoverEvent)
            )
        Chat.chat(component)
    }
}
