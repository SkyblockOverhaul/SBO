package net.sbo.mod.test

import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.sbo.mod.utils.data.ProfileLookup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ProfileLookupTest {
    private val second = 1_000_000_000L
    private val lookup = ProfileLookup().apply { location("hub1", 0) }
    private val uuid = "abcde123-4444-5555-6666-123456789abc"
    private val key = uuid.replace("-", "")
    private val response = "Profile ID: $uuid"
    private val buttons = listOf("DASHES", "NO DASHES").map { "§e§lCLICK THIS TO SUGGEST IT IN CHAT §7§l[$it]" }

    @Test
    fun `gray announcement preserves the pending yellow reply and its buttons`() {
        lookup.outgoing(true, 0)
        val announcement = Component.empty()
            .append(Component.literal("Profile ID: ").withStyle(ChatFormatting.GRAY))
            .append(Component.literal(uuid).withStyle(ChatFormatting.YELLOW))
        lookup.observePacket(announcement, second)
        assertFalse(lookup.consumeHiddenReply(announcement))
        assertEquals(key, lookup.id)
        val reply = Component.literal(response).withStyle(ChatFormatting.YELLOW)
        lookup.observePacket(reply, 2 * second)
        assertTrue(lookup.consumeHiddenReply(reply))
        buttons.forEach { assertTrue(lookup.message(it, 2 * second)) }
    }

    @Test
    fun `new lobby announcement survives late replies from the old lobby`() {
        lookup.outgoing(true, 0)
        lookup.location("hub2", second)
        assertFalse(lookup.message(" §r§7§l$response", 2 * second))
        assertEquals(key, lookup.id)
        assertFalse(lookup.message("§eProfile ID: ${"b".repeat(32)}", 3 * second))
        assertEquals(key, lookup.id)
        assertFalse(lookup.shouldRequest(7 * second))
    }

    @Test
    fun `announcement before warp leaves the old request outstanding`() {
        lookup.outgoing(true, 0)
        assertFalse(lookup.message("§7$response", second))
        lookup.location("hub2", 2 * second)
        assertFalse(lookup.message("§e$response", 3 * second))
        assertNull(lookup.id)
        assertTrue(lookup.shouldRequest(7 * second))
    }

    @Test
    fun `yellow overrides earlier gray and a manual reply stays visible`() {
        lookup.outgoing(true, 0)
        assertTrue(lookup.message("§7§r§e$response", second))
        lookup.outgoing(false, 2 * second)
        assertFalse(lookup.message("§e$response", 3 * second))
        buttons.forEach { assertFalse(lookup.message(it, 3 * second)) }
    }

    @Test
    fun `packet observer identifies profile before chat and hides only the original components once`() {
        lookup.outgoing(true, 0)
        for (line in listOf(response) + buttons) {
            val packet = Component.literal(line)
            lookup.observePacket(packet, second)
            assertEquals(key, lookup.id)
            assertFalse(lookup.consumeHiddenReply(Component.literal(line)))
            assertTrue(lookup.consumeHiddenReply(packet))
            assertFalse(lookup.consumeHiddenReply(packet))
        }
    }

    @Test
    fun `cancelled delivery never hides a later manual reply or survives a lobby swap`() {
        val packet = Component.literal(response)
        lookup.outgoing(true, 0)
        lookup.observePacket(packet, second)
        lookup.outgoing(false, 2 * second)
        lookup.observePacket(packet, 3 * second)
        assertFalse(lookup.consumeHiddenReply(packet))
        lookup.outgoing(true, 9 * second)
        lookup.observePacket(packet, 10 * second)
        lookup.location("hub2", 11 * second)
        assertFalse(lookup.consumeHiddenReply(packet))
    }

    @Test
    fun `unsolicited ID cancels fallback without hiding it`() {
        assertFalse(lookup.message("§aYou are playing on profile: §eOrange (Co-op)", 0))
        assertFalse(lookup.message("  §aProfile ID: §e${uuid.uppercase()} ", second))
        assertEquals(key, lookup.id)
        assertEquals("Orange", lookup.name)
        assertFalse(lookup.shouldRequest(10 * second))
        assertFalse(lookup.message("Profile ID: $key", 11 * second))
        assertEquals("Orange", lookup.name)
    }

    @Test
    fun `another mod requesting the ID before fallback supplies it without SBO cancellation`() {
        lookup.outgoing(false, 2 * second)
        assertFalse(lookup.shouldRequest(5 * second))
        assertFalse(lookup.message(response, 6 * second))
        buttons.forEach { assertFalse(lookup.message(it, 6 * second)) }
        assertEquals(key, lookup.id)
        assertFalse(lookup.shouldRequest(10 * second))
    }

    @Test
    fun `fallback waits and suppresses only its own ordered reply once`() {
        assertFalse(lookup.shouldRequest(5 * second - 1))
        assertTrue(lookup.shouldRequest(5 * second))
        lookup.outgoing(true, 5 * second)
        assertFalse(lookup.message("Guild > $response", 6 * second))
        assertNull(lookup.id)
        assertTrue(lookup.message(response, 6 * second))
        buttons.forEach { assertTrue(lookup.message(it, 6 * second)) }
        assertEquals(key, lookup.id)
        assertFalse(lookup.message(response, 7 * second))
        buttons.forEach { assertFalse(lookup.message(it, 7 * second)) }
    }

    @Test
    fun `overlapping manual commands remain visible in either order`() {
        for (first in listOf(true, false)) {
            lookup.outgoing(first, 0)
            lookup.outgoing(!first, second)
            repeat(2) {
                assertFalse(lookup.message(response, 2 * second))
                buttons.forEach { assertFalse(lookup.message(it, 2 * second)) }
            }
            assertEquals(key, lookup.id)
        }
    }

    @Test
    fun `timeout retries once and late or out of order lines remain visible`() {
        assertTrue(lookup.shouldRequest(5 * second))
        lookup.outgoing(true, 5 * second)
        assertTrue(lookup.shouldRequest(10 * second))
        lookup.outgoing(true, 10 * second)
        assertFalse(lookup.shouldRequest(15 * second))
        assertFalse(lookup.message(response, 15 * second))
        lookup.outgoing(true, 16 * second)
        assertFalse(lookup.message(buttons.last(), 17 * second))
        assertFalse(lookup.message(response, 17 * second))
    }

    @Test
    fun `server change invalidates old request and disconnect disables lookup`() {
        lookup.outgoing(true, second)
        lookup.location("hub2", 2 * second)
        assertFalse(lookup.message(response, 3 * second))
        assertNull(lookup.id)
        assertFalse(lookup.shouldRequest(5 * second))
        lookup.location("hub2", 6 * second)
        assertTrue(lookup.shouldRequest(7 * second))
        lookup.outgoing(true, 7 * second)
        lookup.location(null, 8 * second)
        assertFalse(lookup.message(response, 9 * second))
        assertNull(lookup.id)
        assertFalse(lookup.shouldRequest(20 * second))
        lookup.location("hub2", 21 * second)
        assertFalse(lookup.message(response, 22 * second))
        assertEquals(key, lookup.id)
    }

    @Test
    fun `profile switch ignores stale tab and a changed tab requires fresh ID`() {
        lookup.observeTab("Orange Ⓑ", second)
        lookup.message(response, 2 * second)
        val before = lookup.revision
        lookup.message("Your profile was changed to: Apple", 3 * second)
        lookup.observeTab("Orange Ⓑ", 3 * second)
        assertTrue(lookup.revision > before)
        assertNull(lookup.id)
        assertEquals("Apple", lookup.name)
        assertTrue(lookup.shouldRequest(8 * second))
        lookup.message(response, 9 * second)
        lookup.observeTab("§aBanana ☀", 10 * second)
        assertNull(lookup.id)
        assertEquals("Banana", lookup.name)
        assertTrue(lookup.shouldRequest(15 * second))
    }

    @Test
    fun `arbitrary chat and malformed UUIDs cannot select a profile`() {
        for (line in listOf("Player: $response", "$response!", "Profile ID: ${"-".repeat(36)}", "Profile ID: $key-")) {
            assertFalse(lookup.message(line, second))
            assertNull(lookup.id)
        }
    }

    @Test
    fun `chain persistence is invalidated once per server or profile transition`() {
        val resets = mutableListOf<Pair<String?, String?>>()
        val tracker = ProfileLookup { server, name -> resets.add(server to name) }
        tracker.location("hub1", 0)
        tracker.message(response, second)
        tracker.observeTab("Orange", 2 * second)
        tracker.location("hub1", 3 * second)
        tracker.message("Your profile was changed to: Apple", 4 * second)
        tracker.message(response, 5 * second)
        tracker.observeTab("Banana", 6 * second)
        tracker.location("hub2", 7 * second)
        tracker.location(null, 8 * second)
        assertEquals(listOf("hub1" to null, "hub1" to "Apple", "hub1" to "Banana", "hub2" to null, null to null), resets)
    }
}
