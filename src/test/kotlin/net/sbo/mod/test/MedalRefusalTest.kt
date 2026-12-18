package net.sbo.mod.test

import net.sbo.mod.utils.medal.medalRefusal
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// The answers are the ones Medal 2650.738 gave
class MedalRefusalTest {
    @Test
    fun `a processed event is a clip`() {
        assertNull(medalRefusal(200, """{"success":true,"eventName":"[YEAR 0] SBO API test 1","message":"Event received and processed.","actionsCompleted":["SaveClip"]}"""))
    }

    @Test
    fun `HTTP 200 with an error code is no clip`() {
        val refusal = medalRefusal(200, """{"errorCode":"INACTIVE_GAME","message":"Event received but not processed. CategoryId does not match the active game."}""")
        assertNotNull(refusal)
        assertTrue(refusal!!.contains("Minecraft"))
        assertEquals("Something else.", medalRefusal(200, """{"success":false,"errorCode":"OTHER","message":"Something else."}"""))
    }

    @Test
    fun `JSON nulls count as missing`() {
        assertNull(medalRefusal(200, """{"success":true,"errorCode":null,"message":null}"""))
        assertEquals("Medal refused it.", medalRefusal(200, """{"success":false,"errorCode":null,"message":null}"""))
    }

    @Test
    fun `another status is no clip, an old Medal without a body is one`() {
        assertNotNull(medalRefusal(500, ""))
        assertNull(medalRefusal(200, ""))
    }
}
