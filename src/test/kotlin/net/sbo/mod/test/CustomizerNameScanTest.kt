package net.sbo.mod.test

import kotlin.random.Random
import net.minecraft.network.chat.Style
import net.minecraft.util.FormattedCharSequence
import net.sbo.mod.customizer.render.CustomizerChat
import net.sbo.mod.customizer.data.PlayerCustomizer
import net.sbo.mod.customizer.SboCustomizer.LOGO
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CustomizerNameScanTest {
    private val names = listOf("Aa", "BB", "AaAa", "Player", "PLAYER", "_", "1234567890123456")
    private val players = names.map { PlayerCustomizer("uuid", it, "rank", "color") }.associateBy { it.name.lowercase() }
    private val index = CustomizerChat.NameIndex(players)
    private val words = Regex("[a-zA-Z0-9_]+")

    private fun checkScan(text: String, own: String? = null) {
        val expected = if (LOGO in text) emptyList() else words.findAll(text).mapNotNull {
            val word = it.value
            val player = players[word.lowercase()]
            if (word.length > 16 || player?.name != word || own != null && !own.equals(word, true)) null
            else player to it.range.first
        }.toList()
        // Restart the sink index on every character, as if each had a separate style run.
        val sequence = FormattedCharSequence { sink ->
            text.codePoints().allMatch { sink.accept(0, Style.EMPTY, it) }
        }
        val actual = index.scan(sequence, own, own == null).map { it.entry.player to it.start }
        assertEquals(expected, actual, text)
    }

    @Test
    fun matchesWholeWordsAndRejectsHashCollisions() {
        checkScan("🐈Aa BB AaAa BBBB AaBB BBAa Player PLAYER _ 1234567890123456")
        checkScan("Aa BB PLAYER player", "Player")
        checkScan("Aa BB$LOGO")
        checkScan("1234567890123456_ _1234567890123456 1234567890123456Aa")
        checkScan("𐁁a Aa")
    }

    @Test
    fun matchesReferenceAcrossMixedText() {
        val random = Random(42)
        val parts = names + listOf(" ", "!", "é", "🐈", "BBBB", "a", "prefix", ":", LOGO)
        repeat(1000) {
            checkScan(buildString { repeat(random.nextInt(30)) { append(parts.random(random)) } })
        }
    }
}
