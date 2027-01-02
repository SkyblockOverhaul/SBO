package net.sbo.mod.test

import com.google.gson.Gson
import net.minecraft.network.chat.Component
import net.sbo.mod.customizer.data.CustomizerBlacklist
import net.sbo.mod.customizer.render.CustomizerChat
import net.sbo.mod.customizer.data.CustomizerPlaces
import net.sbo.mod.customizer.render.CustomizerRecolor
import net.sbo.mod.customizer.data.PlayerCustomizer
import net.sbo.mod.customizer.data.TeamTagPlace
import net.sbo.mod.customizer.gui.supporters.SampleVisibility
import net.sbo.mod.utils.chat.ChatUtils.forEachStyledPart
import net.sbo.mod.utils.data.configs.sbo.CustomizerScope
import net.sbo.mod.utils.data.configs.sbo.SboData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CustomizerChatTest {
    @Test
    fun ranksInNoticesFollowTheSettingWithoutChangingSenderRanksOrLevels() {
        val viewer = SboData()
        val chat = listOf(TeamTagPlace.CHAT)
        val player = PlayerCustomizer(
            uuid = "00000000-0000-4000-8000-000000000001", name = "Alex", rank = "supporter", color = "#123456",
            places = CustomizerPlaces(name = chat, level = chat, rank = chat)
        )
        fun styled(text: String, mention: Boolean, holder: PlayerCustomizer = player): String {
            val line = CustomizerRecolor.recolor(Component.literal(text), "Alex", holder, TeamTagPlace.CHAT, mention = mention, viewer = viewer)
            return buildString {
                line.forEachStyledPart { style, part -> if (style.color?.value == 0x123456) append(part) }
            }
        }
        val lobby = "[350] [MVP+] Alex slid into the lobby!"
        assertEquals("Alex", styled(lobby, mention = true))
        assertEquals("[MVP+]Alex", styled("Party > [MVP+] Alex: Hi", mention = false))
        viewer.customizerNamesRank = true
        assertEquals("[MVP+]Alex", styled(lobby, mention = true))
        assertEquals("[MVP+]Alex", styled("[MVP+] Alex invited [VIP] Steve to the party!", mention = true))
        assertEquals("Alex", styled(lobby, true, player.copy(places = CustomizerPlaces(name = chat))))
    }

    @Test
    fun scopesDistinguishTheSenderFromTheSameNameInTheMessage() {
        val line = "[MVP+] PersonA: Hi I'm PersonA"
        fun positions(scope: CustomizerScope) = buildList {
            val rules = CustomizerBlacklist(mapOf("persona" to scope))
            CustomizerChat.forEachChatName(line, rules, { it == "PersonA" }) { _, start, mention ->
                add(start to mention)
            }
        }
        val sender = line.indexOf("PersonA") to false
        val mention = line.lastIndexOf("PersonA") to true
        assertEquals(listOf(sender), positions(CustomizerScope.MENTIONS))
        assertEquals(listOf(sender), positions(CustomizerScope.SENDER_ONLY))
        assertEquals(listOf(mention, sender), positions(CustomizerScope.OUTSIDE_CHAT))
        assertTrue(positions(CustomizerScope.EVERYWHERE).isEmpty())
    }

    @Test
    fun senderOnlyKeepsTheSenderAcrossChannelsAndHidesAllOtherOccurrences() {
        val rules = CustomizerBlacklist(mapOf("PERSONA" to CustomizerScope.SENDER_ONLY))
        for (prefix in listOf("[MVP+] PersonA", "Party > [MVP+] PersonA", "Guild > PersonA [Officer]", "From PersonA")) {
            val positions = mutableListOf<Int>()
            CustomizerChat.forEachChatName("$prefix: PersonA and PersonA", rules, { it == "PersonA" }) { _, index, _ ->
                positions.add(index)
            }
            assertEquals(listOf(prefix.indexOf("PersonA")), positions)
        }
        val names = mutableListOf<String>()
        CustomizerChat.forEachChatName("Alex: hi PersonA and Steve", rules, { it != "hi" && it != "and" }) { name, _, _ ->
            names.add(name)
        }
        assertEquals(listOf("Steve", "Alex"), names)
        assertTrue(rules.hidesOutsideChat("PersonA"))
        assertFalse(rules.hidesOutsideChat("PersonB"))
    }

    @Test
    fun hoveringAPlayerAppliesOnlyTheirScopeAndLeavingRestoresTheSample() {
        val data = SboData(customizerNamesInChat = "all", customizerReplaceEverywhere = true)
        fun preview(scope: CustomizerScope?) = SampleVisibility(data, scope, hidden = false)

        val senderOnly = preview(CustomizerScope.SENDER_ONLY)
        assertTrue(senderOnly.sender)
        assertFalse(senderOnly.mentions)
        assertFalse(senderOnly.tab)
        assertFalse(senderOnly.menu)
        assertFalse(senderOnly.outside)

        val sample = preview(null)
        assertTrue(sample.mentions)
        assertTrue(sample.tab)
        assertTrue(sample.menu)
        assertTrue(sample.outside)
    }

    @Test
    fun previewRespectsViewerPreferencesBeforeApplyingTheBlacklist() {
        val data = SboData(customizerNamesInChat = "all", customizerReplaceEverywhere = true)
        fun preview(scope: CustomizerScope, hidden: Boolean = false) = SampleVisibility(data, scope, hidden)
        assertFalse(preview(CustomizerScope.EVERYWHERE).sender)
        assertFalse(preview(CustomizerScope.MENTIONS).mentions)
        assertTrue(preview(CustomizerScope.OUTSIDE_CHAT).mentions)
        assertTrue(preview(CustomizerScope.MENTIONS).menu)
        assertFalse(preview(CustomizerScope.SENDER_ONLY).menu)
        assertFalse(preview(CustomizerScope.SENDER_ONLY).outside)
        assertTrue(preview(CustomizerScope.SENDER_ONLY).sender)
        assertFalse(preview(CustomizerScope.MENTIONS, hidden = true).tab)
        data.customizerInTab = false
        assertFalse(preview(CustomizerScope.MENTIONS).tab)
        data.customizerNamesInChat = "own"
        assertFalse(preview(CustomizerScope.OUTSIDE_CHAT).mentions)
        assertFalse(preview(CustomizerScope.MENTIONS).menu)
        data.customizerNamesInChat = "all"
        data.customizerReplaceEverywhere = false
        assertFalse(preview(CustomizerScope.MENTIONS).menu)
        data.customizerInChat = false
        assertFalse(preview(CustomizerScope.SENDER_ONLY).sender)
        assertFalse(preview(CustomizerScope.OUTSIDE_CHAT).mentions)
    }

    @Test
    fun blacklistSurvivesReloadAndMatchesOnlyWholeUsernames() {
        val gson = Gson()
        assertTrue(gson.fromJson("{}", SboData::class.java).customizerBlacklist.isEmpty())
        val entries = mapOf("Alex" to CustomizerScope.OUTSIDE_CHAT, "Steve" to CustomizerScope.MENTIONS, "Bob" to CustomizerScope.EVERYWHERE)
        val saved = gson.toJson(SboData(customizerBlacklist = entries))
        val loaded = gson.fromJson(saved, SboData::class.java)
        assertEquals(entries, loaded.customizerBlacklist)
        val rules = CustomizerBlacklist(loaded.customizerBlacklist)
        assertTrue(rules.hidesOutsideChat("aLeX"))
        assertFalse(rules.hidesOutsideChat("Alex2"))
        assertFalse(rules.hidesOutsideChat("Steve"))
        assertTrue(rules.hidesOutsideChat("Bob"))
        assertFalse(rules.hidesSender("Bobby"))
        assertFalse(rules.hidesMention("Bobby"))
    }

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
