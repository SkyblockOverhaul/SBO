package net.sbo.mod.test

import net.sbo.mod.diana.tracker.ArchfiendHelmet
import net.sbo.mod.utils.data.HypixelItem
import net.sbo.mod.utils.game.ItemPrices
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
    fun readsDyeDrops() {
        fun dye(line: String): Pair<String, String>? =
            ArchfiendHelmet.dyeDrop.matcher(line).takeIf { it.find() }?.let { it.group(1) to it.group(2) }

        assertEquals("[MVP+] Alice" to "Celeste Dye", dye("WOW! [MVP+] Alice found a Celeste Dye!"))
        assertEquals("[MVP+] Alice" to "Mythological Dye", dye("WOW! [MVP+] Alice found a Mythological Dye!"))
        assertEquals("Alice" to "Aurora Dye", dye("WOW! Alice found an Aurora Dye!"))
        assertEquals("[VIP+] Alice" to "Wild Strawberry Dye", dye("SUPER WOW! [VIP+] Alice lootshared a Wild Strawberry Dye!"))
        assertEquals(null, dye("Guild > [MVP+] Alice: WOW! [MVP+] Alice found a Celeste Dye!"))
    }

    @Test
    fun findsThePriceIds() {
        assertEquals("CHIMERA", ArchfiendHelmet.itemId("Enchanted Book (Chimera I)"))
        assertEquals("LOOTING_7", ArchfiendHelmet.itemId("Enchanted Book (Looting VII)"))
        assertEquals("ENCHANTED_GOLD", ArchfiendHelmet.itemId("Enchanted Gold Ingot"))
        assertEquals("KING_MINOS_SHARD", ArchfiendHelmet.itemId("King Minos Shard"))
        assertEquals("WASHED_UP_SOUVENIR", ArchfiendHelmet.itemId("Washed-up Souvenir"))
        assertEquals("MYTHOLOGICAL_DYE", ArchfiendHelmet.itemId("Mythological Dye"))
    }

    @Test
    fun findsBookIdsOfAnyEnchant() {
        assertEquals("ENCHANTMENT_ULTIMATE_WISE_5", ArchfiendHelmet.itemId("Enchanted Book (Ultimate Wise V)"))
        assertEquals("ENCHANTMENT_PROTECTION_7", ArchfiendHelmet.itemId("Enchanted Book (Protection VII)"))
        assertEquals("ENCHANTMENT_SHARPNESS_4", ArchfiendHelmet.itemId("Enchanted Book (Sharpness IV)"))
        assertEquals("ENCHANTMENT_LOOTING_9", ArchfiendHelmet.itemId("Enchanted Book (Looting IX)"))
    }

    @Test
    fun findsShardAndDyeIdsOfTheApi() {
        val bazaar = setOf("SHARD_KING_MINOS", "SHARD_CINDER_BAT", "SHARD_ENDSTONE_PROTECTOR", "PRISMARINE_SHARD")
        assertEquals("SHARD_KING_MINOS", ItemPrices.shardOrDyeId("KING_MINOS_SHARD", bazaar))
        assertEquals("SHARD_CINDER_BAT", ItemPrices.shardOrDyeId("CINDERBAT_SHARD", bazaar))
        assertEquals("SHARD_ENDSTONE_PROTECTOR", ItemPrices.shardOrDyeId("END_STONE_PROTECTOR_SHARD", bazaar))
        assertEquals("PRISMARINE_SHARD", ItemPrices.shardOrDyeId("PRISMARINE_SHARD", bazaar))

        val ah = setOf("DYE_MYTHOLOGICAL", "TENTACLE_DYE")
        assertEquals("DYE_MYTHOLOGICAL", ItemPrices.shardOrDyeId("MYTHOLOGICAL_DYE", ah))
        assertEquals("TENTACLE_DYE", ItemPrices.shardOrDyeId("TENTACLE_DYE", ah))

        // Before the prices loaded
        assertEquals("SHARD_KING_MINOS", ItemPrices.shardOrDyeId("KING_MINOS_SHARD", emptySet()))
    }

    @Test
    fun prefersTheNormalItemOverItsStarredOne() {
        val ids = ItemPrices.mapIdsByName(listOf(
            HypixelItem("STARRED_DAEDALUS_AXE", "Daedalus Blade"),
            HypixelItem("DAEDALUS_AXE", "Daedalus Blade"),
            HypixelItem("MIDAS_STAFF", "Midas Staff"),
            HypixelItem("STARRED_MIDAS_STAFF", "Midas Staff"),
            HypixelItem("STARRED_ONLY", "§6Only Starred"),
        ))
        assertEquals("DAEDALUS_AXE", ids["daedalus blade"])
        assertEquals("MIDAS_STAFF", ids["midas staff"])
        assertEquals("STARRED_ONLY", ids["only starred"])
    }

    @Test
    fun guessesUnknownItemsBeforeTheItemListLoads() {
        assertEquals("FIFTH_MASTER_STAR", ArchfiendHelmet.itemId("Fifth Master Star"))
    }
}
