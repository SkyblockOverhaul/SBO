package net.sbo.mod.test

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.sbo.mod.general.LogsCopier
import net.sbo.mod.utils.http.HttpRequestHandle
import net.sbo.mod.utils.http.HttpResponse
import net.sbo.mod.utils.http.ResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPOutputStream
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText

class LogsCopierTest {
    @TempDir
    lateinit var dir: Path

    private val latest get() = dir.resolve("latest.log")
    private val archive get() = dir.resolve("2026-12-19-1.log.gz")

    private fun archiveName(): String = LogsCopier.getLogFiles(dir).entries.single { it.value == archive }.key

    private fun writeArchive(text: String) {
        Files.newOutputStream(archive).use { raw ->
            GZIPOutputStream(raw).use { it.write(text.toByteArray()) }
        }
    }

    private fun rejectBeforePosting(name: String): String {
        val failures = mutableListOf<String>()
        LogsCopier.upload(dir, name, { error("Unexpected upload") }, { error("Unexpected link") }, failures::add)
        return failures.single()
    }

    @Test
    fun rejectsOversizedPlainAndHighlyCompressedLogsBeforePosting() {
        val chunk = ByteArray(8192) { 65 }
        for (file in listOf(latest, archive)) {
            Files.newOutputStream(file).use { raw ->
                val out = if (file == archive) GZIPOutputStream(raw) else raw
                out.use {
                    repeat(LogsCopier.MAX_LOG_BYTES / chunk.size) { out.write(chunk) }
                    out.write(65)
                }
            }
            val name = if (file == archive) archiveName() else "latest"
            assertTrue(rejectBeforePosting(name).contains("10 MiB"))
        }
        latest.writeText("a\n".repeat(25_001))
        assertTrue(rejectBeforePosting("latest").contains("25,000"))
    }

    @Test
    fun listsTruncatedArchiveButRejectsItWhenSelected() {
        writeArchive("[13:45:00] hello")
        val bytes = archive.readBytes()
        archive.writeBytes(bytes.copyOf(bytes.size - 4))
        assertTrue(rejectBeforePosting(archiveName()).contains("Could not read"))
        archive.writeText("not gzip")
        assertTrue(rejectBeforePosting(archiveName()).contains("Could not read"))
        assertTrue(rejectBeforePosting("latest").contains("not found"))
    }

    @Test
    fun sendsSelectedContentAndReturnsTheValidatedLink() {
        val logs = """[13:45:00] quoted "hello" ★""" + "\n"
        writeArchive(logs)
        latest.writeText("newer logs")
        assertEquals("2026-12-19-13:45", archiveName())
        for ((name, content) in mapOf("latest" to "newer logs", archiveName() to logs)) {
            val handle = HttpRequestHandle()
            val links = mutableListOf<String>()
            LogsCopier.upload(dir, name, { body ->
                val json = Json.parseToJsonElement(body).jsonObject
                assertEquals(content, json["content"]?.jsonPrimitive?.content)
                assertEquals("SBO", json["source"]?.jsonPrimitive?.content)
                handle
            }, { links.add(it.toString()) }, { error(it) })
            assertTrue(links.isEmpty())
            handle.complete(response("""{"success":true,"url":"https://mclo.gs/abc123"}"""))
            assertEquals(listOf("https://mclo.gs/abc123"), links)
        }
    }

    @Test
    fun httpErrorsInvalidLinksAndNetworkFailuresNeverReturnAClipboardValue() {
        latest.writeText("log")
        for (answer in listOf(
            response("""{"success":false}"""),
            response("""{"success":true,"url":"https://example.org/other"}"""),
            response("""{"success":true,"url":"not a URL"}"""),
            response("invalid"),
            response("unavailable", 503),
            null
        )) {
            val handle = HttpRequestHandle()
            if (answer != null) handle.complete(answer) else handle.fail(IOException("offline"))
            val errors = mutableListOf<String>()
            LogsCopier.upload(dir, "latest", { handle }, { error("Unexpected link") }, errors::add)
            assertTrue(errors.single().contains("Could not upload"))
        }
    }

    private fun response(body: String, status: Int = 200) =
        HttpResponse(status, "test", ResponseBody(body.byteInputStream()))
}
