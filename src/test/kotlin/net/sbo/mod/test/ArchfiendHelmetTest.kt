package net.sbo.mod.test

import net.sbo.mod.diana.tracker.ArchfiendHelmet
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ArchfiendHelmetTest {
    private fun read(line: String): List<String?> {
        val match = ArchfiendHelmet.message.matcher(line)
        assertTrue(match.find(), line)
        return listOf(match.group(1), match.group(2), match.group(3))
    }

    @Test
    fun readsTheServerMessages() {
        assertEquals(listOf("DOUBLED", "Cretan Bull Shard", "2"), read("JACKPOT! You just DOUBLED a Cretan Bull Shard x2!"))
        assertEquals(listOf("DELETED", "Enchanted Gold Ingot", "10"), read("WOMP WOMP! You just DELETED a Enchanted Gold Ingot x10!"))
        assertEquals(listOf("DOUBLED", "Enchanted Book (Chimera I)", null), read("JACKPOT! You just DOUBLED a Enchanted Book (Chimera I)!"))
        assertEquals(
            listOf("DELETED", "Hilt of Revelations", null),
            read("WOMP WOMP! Your High Class Archfiend Helmet just DELETED a Hilt of Revelations!"),
        )
    }

    @Test
    fun ignoresPlayerMessages() {
        assertFalse(ArchfiendHelmet.message.matcher("Party > Alice: JACKPOT! You just DOUBLED a Fifth Master Star!").find())
    }

    @Test
    fun findsThePriceIds() {
        assertEquals("CHIMERA", ArchfiendHelmet.itemId("Enchanted Book (Chimera I)"))
        assertEquals("LOOTING_7", ArchfiendHelmet.itemId("Enchanted Book (Looting VII)"))
        assertEquals("ENCHANTED_GOLD", ArchfiendHelmet.itemId("Enchanted Gold Ingot"))
        assertEquals("KING_MINOS_SHARD", ArchfiendHelmet.itemId("King Minos Shard"))
        assertEquals("WASHED_UP_SOUVENIR", ArchfiendHelmet.itemId("Washed-up Souvenir"))
    }
}
