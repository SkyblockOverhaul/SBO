package net.sbo.mod.test

import net.sbo.mod.customizer.CustomizerChat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class CustomizerChatTest {
    @Test
    fun findsSenderBeforeGuildRank() {
        val prefix = "Guild > ♧ [MVP+] WindyOMG [Seeker]"
        val sender = CustomizerChat.senderOf(prefix)
        assertEquals("WindyOMG", sender?.value)
        assertEquals(prefix.indexOf("WindyOMG"), sender?.range?.first)
    }

    @Test
    fun distinguishesSenderFromChannelAndRank() {
        val prefix = "Guild > Guild [Guild Master]"
        assertEquals(8, CustomizerChat.senderOf(prefix)?.range?.first)
        assertNull(CustomizerChat.senderOf("Guild > [MVP+]"))
    }

    @Test
    fun keepsExistingSenderRulesWithoutGuildRank() {
        assertEquals("Steve", CustomizerChat.senderOf("Guild > Steve")?.value)
        assertEquals("Alex", CustomizerChat.senderOf("Party > [VIP] Alex")?.value)
        assertNull(CustomizerChat.senderOf("Notice [Seeker]"))
    }
}
