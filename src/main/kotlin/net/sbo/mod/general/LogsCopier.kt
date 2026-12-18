package net.sbo.mod.general

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.Style
import net.sbo.mod.SBO.mc
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.http.Http
import net.sbo.mod.utils.http.Http.getString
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
    fun getLogFiles(): Map<String, Path> {
        val logsDir = FabricLoader.getInstance().gameDir.resolve("logs")
        val filePattern = Regex("""(\d{4}-\d{2}-\d{2})-(\d+)\.log\.gz""")
        val timePattern = Regex("""\[(\d{2}:\d{2}):\d{2}]""")
        val formatter = DateTimeFormatter.ofPattern("HH:mm")

        return buildMap {
            put("latest", logsDir.resolve("latest.log"))

            if (!Files.isDirectory(logsDir)) return@buildMap

            val archives = Files.list(logsDir).use { files ->
                files.toList()
                    .mapNotNull { file ->
                        val match = filePattern.matchEntire(file.fileName.toString())
                            ?: return@mapNotNull null

                        file to match
                    }
                    .sortedWith(
                        compareByDescending<Pair<Path, MatchResult>> {
                            it.second.groupValues[1]
                        }.thenByDescending {
                            it.second.groupValues[2].toInt()
                        }
                    )
                    .take(5)
            }

            archives.forEach { (file, match) ->
                val date = match.groupValues[1]

                val time = runCatching {
                    GZIPInputStream(Files.newInputStream(file))
                        .bufferedReader()
                        .useLines { lines ->
                            lines.firstNotNullOfOrNull {
                                timePattern.find(it)?.groupValues?.get(1)
                            }
                        }
                }.getOrNull() ?: Files.getLastModifiedTime(file)
                    .toInstant()
                    .atZone(ZoneId.systemDefault())
                    .format(formatter)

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

    fun uploadLogs(name: String): Int {
        val logsFile = getLogFiles()[name]

        if (logsFile == null || !Files.isRegularFile(logsFile)) {
            Chat.chat("§c[SBO] Log file not found: $name")
            return 0
        }

        // Read the logs if it's in a .gz
        val logs = if (logsFile.toString().endsWith(".gz")) {
            GZIPInputStream(Files.newInputStream(logsFile))
                .bufferedReader()
                .use { it.readText() }
        } else { // Read it normally if it's the latest log
            Files.readString(logsFile)
        }

        val body = buildJsonObject {
            put("content", logs)
            put("source", "SBO")
        }

        // Copy the logs link to clipboard after getting it from mclo.gs' api
        val res = Http.sendPostRequest("https://api.mclo.gs/1/log", body.toString())
        res.result { response ->
            val data = response.body?.string() ?: return@result
            val url = Json.parseToJsonElement(data).jsonObject.getString("url")
                ?: return@result

            mc.execute {
                mc.keyboardHandler.clipboard = url

                val hoverText = Component.literal("Click to open the logs").withStyle(ChatFormatting.YELLOW)

                val hoverEvent = HoverEvent.ShowText(hoverText)
                val clickEvent = ClickEvent.OpenUrl(URI(url))
                val component = Component.literal("§a[SBO] We copied the link to the logs to your clipboard! (§b$url§a), you can paste it in #mod-support if you need help with something")
                    .setStyle(
                        Style.EMPTY
                            .withClickEvent(clickEvent)
                            .withHoverEvent(hoverEvent)
                    )
                Chat.chat(component)
            }

        }

        return 1
    }
}
