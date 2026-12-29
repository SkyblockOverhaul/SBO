package net.sbo.mod.test

import net.sbo.mod.customizer.CustomizerChat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class CustomizerChatTest {
    @Test
    fun skipsNpcSpeakersButKeepsPlayerMentions() {
        val line = "[NPC] Alex: Welcome, Steve!"
        assertNull(CustomizerChat.senderOf(line.substringBefore(": ")))
        assertNull(CustomizerChat.senderOf(" [NPC] Village Guide"))
        assertEquals("Welcome, Steve!", line.substring(CustomizerChat.nameScanStart(line)))
    }

    @Test
    fun keepsPlayerSendersAndIgnoresNpcTagsInTheMessage() {
        assertEquals("Alex", CustomizerChat.senderOf("[296] [MVP+] Alex")?.value)
        assertEquals("Alex", CustomizerChat.senderOf("[NPCs] Alex")?.value)
        assertEquals("Alex", CustomizerChat.senderOf("Guild > Alex [Officer]")?.value)
        assertEquals("Alex", CustomizerChat.senderOf("Guild > Alex [NPC]")?.value)
        assertEquals(0, CustomizerChat.nameScanStart("Guild > Alex [NPC]: Hello"))
        assertEquals(0, CustomizerChat.nameScanStart("Alex: [NPC] Steve: Hello"))
    }
}
