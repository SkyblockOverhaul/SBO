package net.sbo.mod.test

import com.google.gson.JsonParser
import net.sbo.mod.utils.obs.ObsClipGuard
import net.sbo.mod.utils.obs.ObsWebSocket
import net.sbo.mod.utils.obs.clipName
import net.sbo.mod.utils.obs.sameReplayBufferRun
import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.LinkedBlockingQueue
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ObsWebSocketTest {
    @Test
    fun `authentication matches the example of the protocol docs`() {
        val auth = ObsWebSocket.authentication(
            "supersecretpassword",
            "lM1GncleQOaCu9lT1yeUZhFYnqhsLLP1G5lAGo3ixaI=",
            "+IxH4CnCiqpX1rM9scsNynZzbOe4KhDeYcTNS3PDaeY=",
        )
        assertEquals("1Ct943GAT+6YQUUX47Ia/ncufilbe6+oD6lY+5kaCu4=", auth)
    }

    @Test
    fun `identify has the authentication only when OBS asked for it`() {
        val withAuth = JsonParser.parseString(ObsWebSocket.identify("abc")).asJsonObject
        assertEquals(1, withAuth.get("op").asInt)
        assertEquals("abc", withAuth.getAsJsonObject("d").get("authentication").asString)
        assertEquals(0, withAuth.getAsJsonObject("d").get("eventSubscriptions").asInt)
        val without = JsonParser.parseString(ObsWebSocket.identify(null)).asJsonObject
        assertFalse(without.getAsJsonObject("d").has("authentication"))
    }

    @Test
    fun `a request and its response`() {
        val request = JsonParser.parseString(ObsWebSocket.request("SaveReplayBuffer", "sbo-0")).asJsonObject
        assertEquals(6, request.get("op").asInt)
        assertEquals("SaveReplayBuffer", request.getAsJsonObject("d").get("requestType").asString)

        val ok = ObsWebSocket.parseResponse(JsonParser.parseString(
            """{"requestType":"GetReplayBufferStatus","requestId":"sbo-0","requestStatus":{"result":true,"code":100},"responseData":{"outputActive":true}}"""
        ).asJsonObject)
        assertTrue(ok.ok)
        assertTrue(ok.data!!.get("outputActive").asBoolean)

        val notRunning = ObsWebSocket.parseResponse(JsonParser.parseString(
            """{"requestType":"SaveReplayBuffer","requestId":"sbo-1","requestStatus":{"result":false,"code":501,"comment":"Replay buffer is not active."}}"""
        ).asJsonObject)
        assertEquals(ObsWebSocket.OUTPUT_NOT_RUNNING, notRunning.code)
        assertNull(notRunning.data)
    }

    @Test
    fun `a request with data`() {
        val data = com.google.gson.JsonObject().apply { addProperty("parameterCategory", "AdvOut") }
        val request = JsonParser.parseString(ObsWebSocket.request("GetProfileParameter", "sbo-1", data)).asJsonObject.getAsJsonObject("d")
        assertEquals("AdvOut", request.getAsJsonObject("requestData").get("parameterCategory").asString)
        assertFalse(JsonParser.parseString(ObsWebSocket.request("SaveReplayBuffer", "sbo-2")).asJsonObject.getAsJsonObject("d").has("requestData"))
    }

    @Test
    fun `the replay buffer is off for both codes OBS uses`() {
        assertTrue(ObsWebSocket.Response(ObsWebSocket.OUTPUT_DISABLED, null, null).replayBufferOff)
        assertTrue(ObsWebSocket.Response(ObsWebSocket.INVALID_RESOURCE_STATE, null, null).replayBufferOff)
        assertFalse(ObsWebSocket.Response(ObsWebSocket.OUTPUT_NOT_RUNNING, null, null).replayBufferOff)
    }

    @Test
    fun `clip names have no color codes or characters a file name can't have`() {
        val time = LocalDateTime.of(2026, 12, 16, 20, 12, 31)
        assertEquals("Daedalus Stick Drop #3 2026-12-16 20-12-31", clipName("§6Daedalus Stick Drop #3", time))
        assertEquals("Back-to-Back Stick 2026-12-16 20-12-31", clipName("Back-to-Back: Stick?", time))
        assertEquals("Clip 2026-12-16 20-12-31", clipName("§a<>", time))
    }

    @Test
    fun `clip controls only for OBS on this PC`() {
        assertTrue(ObsClipGuard.isLocal("ws://localhost:4455"))
        assertTrue(ObsClipGuard.isLocal(" ws://127.0.0.1:4455 "))
        assertTrue(ObsClipGuard.isLocal("ws://[::1]:4455"))
        assertFalse(ObsClipGuard.isLocal("ws://192.168.1.20:4455"))
        assertFalse(ObsClipGuard.isLocal("ws://localhost.example.com:4455"))
        assertFalse(ObsClipGuard.isLocal("not an address"))
    }

    @Test
    fun `only a video file right in the recording folder is a clip`(@TempDir dir: Path) {
        val recordings = Files.createDirectory(dir.resolve("Videos"))
        val clip = Files.writeString(recordings.resolve("Replay 2026-12-16 20-12-31.MP4"), "video")
        assertNull(ObsClipGuard.problem(clip, recordings.toString()))
        assertNull(ObsClipGuard.problem(clip, recordings.toString() + File.separator))

        assertNotNull(ObsClipGuard.problem(clip, null))
        assertNotNull(ObsClipGuard.problem(Files.writeString(recordings.resolve("notes.txt"), "text"), recordings.toString()))
        assertNotNull(ObsClipGuard.problem(Files.createDirectory(recordings.resolve("folder.mp4")), recordings.toString()))
        assertNotNull(ObsClipGuard.problem(recordings.resolve("gone.mp4"), recordings.toString()))
        val elsewhere = Files.writeString(dir.resolve("other.mp4"), "video")
        assertNotNull(ObsClipGuard.problem(elsewhere, recordings.toString()))
        val nested = Files.writeString(Files.createDirectory(recordings.resolve("sub")).resolve("deep.mp4"), "video")
        assertNotNull(ObsClipGuard.problem(nested, recordings.toString()))
    }

    @Test
    fun `a changed or missing clip has another fingerprint`(@TempDir dir: Path) {
        val clip = Files.writeString(dir.resolve("clip.mp4"), "video")
        val fingerprint = ObsClipGuard.fingerprint(clip)
        assertNotNull(fingerprint)
        assertEquals(fingerprint, ObsClipGuard.fingerprint(clip))
        Files.writeString(clip, "another video")
        assertNotEquals(fingerprint, ObsClipGuard.fingerprint(clip))
        assertNull(ObsClipGuard.fingerprint(dir))
        Files.delete(clip)
        assertNull(ObsClipGuard.fingerprint(clip))
    }

    // A session on a socket that sends nothing anywhere: [messages] are what OBS "sent"
    private fun session(vararg messages: String): ObsWebSocket.Session {
        val queue = LinkedBlockingQueue<Any>(messages.toList())
        val socket = object : WebSocket {
            override fun sendText(data: CharSequence, last: Boolean): CompletableFuture<WebSocket> = CompletableFuture.completedFuture(this)
            override fun sendBinary(data: ByteBuffer, last: Boolean): CompletableFuture<WebSocket> = CompletableFuture.completedFuture(this)
            override fun sendPing(message: ByteBuffer): CompletableFuture<WebSocket> = CompletableFuture.completedFuture(this)
            override fun sendPong(message: ByteBuffer): CompletableFuture<WebSocket> = CompletableFuture.completedFuture(this)
            override fun sendClose(statusCode: Int, reason: String): CompletableFuture<WebSocket> = CompletableFuture.completedFuture(this)
            override fun request(n: Long) {}
            override fun getSubprotocol(): String = ""
            override fun isOutputClosed(): Boolean = false
            override fun isInputClosed(): Boolean = false
            override fun abort() {}
        }
        return ObsWebSocket.Session(socket, queue)
    }

    private fun saved(path: String) = """{"op":5,"d":{"eventType":"ReplayBufferSaved","eventIntent":64,"eventData":{"savedReplayPath":"${path.replace("\\", "\\\\")}"}}}"""
    private val saveOk = """{"op":7,"d":{"requestType":"SaveReplayBuffer","requestId":"sbo-0","requestStatus":{"result":true,"code":100}}}"""
    private val otherEvent = """{"op":5,"d":{"eventType":"StreamStateChanged","eventIntent":64,"eventData":{"outputActive":true}}}"""

    @Test
    fun `an address that is no WebSocket address is reported as such`() {
        for (address in listOf("localhost:4455", "http://localhost:4455", "ws://local host:4455")) {
            val e = org.junit.jupiter.api.assertThrows<ObsWebSocket.ObsException>(address) { ObsWebSocket.session(address, null) { } }
            assertEquals(ObsWebSocket.Reason.BAD_ADDRESS, e.reason, address)
        }
    }

    @Test
    fun `identify subscribes to the events asked for`() {
        val identify = JsonParser.parseString(ObsWebSocket.identify(null, ObsWebSocket.OUTPUT_EVENTS)).asJsonObject
        assertEquals(64, identify.getAsJsonObject("d").get("eventSubscriptions").asInt)
    }

    @Test
    fun `the one save SBO saw is its clip`() {
        val session = session(saveOk, otherEvent, saved("C:/Videos/Replay 1.mp4"))
        assertTrue(session.request("SaveReplayBuffer").ok)
        val clip = ObsClipGuard.newClip(session, 200, 50)
        assertNull(clip.problem)
        assertEquals(Path.of("C:/Videos/Replay 1.mp4"), clip.path)
    }

    @Test
    fun `a hotkey save around SBO's save leaves both files alone`() {
        // The hotkey save finished while SBO waited for its response, then SBO's save
        val before = session(saved("C:/Videos/Replay 1.mp4"), saveOk, saved("C:/Videos/Replay 2.mp4"))
        assertTrue(before.request("SaveReplayBuffer").ok)
        assertNull(ObsClipGuard.newClip(before, 200, 50).path)
        // SBO's save, then a hotkey save right after
        val after = session(saveOk, saved("C:/Videos/Replay 1.mp4"), saved("C:/Videos/Replay 2.mp4"))
        assertTrue(after.request("SaveReplayBuffer").ok)
        val clip = ObsClipGuard.newClip(after, 200, 50)
        assertNull(clip.path)
        assertNotNull(clip.problem)
    }

    @Test
    fun `no save event means no clip`() {
        val session = session(saveOk, otherEvent)
        assertTrue(session.request("SaveReplayBuffer").ok)
        assertNotNull(ObsClipGuard.newClip(session, 50, 50).problem)
    }

    @Test
    fun `a replay buffer started again later is not the one SBO started`() {
        val hour = 3_600_000L
        assertTrue(sameReplayBufferRun(hour - 500, hour))
        assertTrue(sameReplayBufferRun(hour - 5 * 60_000, hour)) // skipped frames
        assertTrue(sameReplayBufferRun(30_000, 70_000)) // a slow start
        assertFalse(sameReplayBufferRun(hour / 2, hour))
        assertFalse(sameReplayBufferRun(10 * 60_000, 30 * 60_000))
    }
}
