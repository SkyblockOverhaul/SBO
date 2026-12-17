package net.sbo.mod.test

import com.google.gson.JsonParser
import net.sbo.mod.utils.obs.ObsClipGuard
import net.sbo.mod.utils.obs.ObsWebSocket
import net.sbo.mod.utils.obs.clipName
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
}
