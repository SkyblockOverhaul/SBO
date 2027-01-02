package net.sbo.mod.test

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import net.minecraft.network.chat.Component
import net.sbo.mod.customizer.data.CharLook
import net.sbo.mod.customizer.data.CustomizerColors
import net.sbo.mod.customizer.data.CustomizerEffect
import net.sbo.mod.customizer.data.CustomizerPart
import net.sbo.mod.customizer.data.CustomizerPlaces
import net.sbo.mod.customizer.data.CustomizerPresets
import net.sbo.mod.customizer.render.CustomizerRecolor
import net.sbo.mod.customizer.data.CustomizerSettings
import net.sbo.mod.customizer.data.OwnCustomizerResponse
import net.sbo.mod.customizer.data.PartColor
import net.sbo.mod.customizer.data.PlayerCustomizer
import net.sbo.mod.customizer.data.TeamTagPlace
import net.sbo.mod.customizer.gui.editor.LetterPicker
import net.sbo.mod.customizer.gui.stage.charsOf
import net.sbo.mod.customizer.gui.stage.partsOf
import net.sbo.mod.utils.data.configs.sbo.SboData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class CustomizerLettersTest {
    private val red = CharLook(color = "#FF0000", bold = false)
    private val letters = listOf(red, CharLook.NONE, CharLook(italic = true))

    private fun settings(chars: List<CharLook>?) = CustomizerSettings(
        enabled = true, stat = "none", color = "#55FFFF",
        colors = CustomizerColors(name = PartColor("#55FFFF", effect = CustomizerEffect.CHROMA, bold = true, chars = chars)),
    )

    @Test
    fun anOlderVersionReadsThePresetsAndTheLettersComeBack(@TempDir dir: Path) {
        val file = dir.resolve("sbocustomizer.json")
        val presets = CustomizerPresets.load(file, settings(letters))
        assertFalse("chars" in Files.readString(file))
        assertEquals(presets, CustomizerPresets.load(file, settings(null)))
    }

    @Test
    fun clearedLettersStayCleared(@TempDir dir: Path) {
        val file = dir.resolve("sbocustomizer.json")
        CustomizerPresets.load(file, settings(letters)).edit(settings(null)).write(file)
        assertNull(CustomizerPresets.load(file, settings(letters)).active.settings?.colors?.name?.chars)
    }

    @Test
    fun withoutLettersThereIsNoSecondFile(@TempDir dir: Path) {
        CustomizerPresets.load(dir.resolve("sbocustomizer.json"), settings(null))
        assertEquals(listOf("sbocustomizer.json"), Files.list(dir).use { files -> files.map { it.fileName.toString() }.toList() })
    }

    @Test
    fun emptyLooksAtTheEndAreLeftOut() {
        val color = PartColor("#FFFFFF").withLetters(setOf(3)) { red }
        assertEquals(listOf(CharLook.NONE, CharLook.NONE, CharLook.NONE, red), color.chars)
        assertEquals(PartColor("#FFFFFF"), color.withLetters(setOf(3)) { CharLook.NONE })
    }

    @Test
    fun publishingWithoutLettersClearsThemOnTheServer() {
        val sent = Json.parseToJsonElement(Json.encodeToString(settings(null).forPublishing(OwnCustomizerResponse())))
        val name = sent.jsonObject.getValue("colors").jsonObject.getValue(CustomizerPart.NAME).jsonObject
        assertEquals(0, name.getValue("chars").jsonArray.size)
    }

    @Test
    fun aLetterKeepsItsColorAndStyleWhileTheOthersMove() {
        val holder = PlayerCustomizer(
            "00000000-0000-4000-8000-000000000001", "Swift", "supporter", "#55FFFF",
            places = CustomizerPlaces(name = listOf(TeamTagPlace.HEAD)),
            colors = settings(letters).colors?.let { it.copy(name = it.name?.copy(before = "★")) },
        )
        val line = CustomizerRecolor.recolor(Component.literal("[MVP+] Swift"), "Swift", holder, TeamTagPlace.HEAD, animate = true, viewer = SboData())
        val name = charsOf(line).takeLast(5)
        assertEquals("★ Swift", charsOf(line).takeLast(7).map { it.char }.joinToString(""))
        assertEquals(0xFF0000, name[0].style.color?.value)
        assertEquals(listOf(false, true, true, true, true), name.map { it.style.isBold })
        assertEquals(listOf(false, false, true, false, false), name.map { it.style.isItalic })
        assertEquals(5, name.map { it.style.color?.value }.distinct().size)
    }

    @Test
    fun ctrlShiftAndDragPickLetters() {
        val picker = LetterPicker()
        fun press(picked: Set<Int>, letter: Int, ctrl: Boolean = false, shift: Boolean = false) = picker.press(picked, letter, ctrl, shift)
        assertEquals(setOf(1), press(emptySet(), 1))
        assertEquals(setOf(1, 2, 3), picker.enter(3))
        picker.release()
        assertNull(picker.enter(4))
        assertEquals(setOf(1, 4), press(setOf(1), 4, ctrl = true))
        assertNull(picker.enter(2))
        assertEquals(setOf(1), press(setOf(1, 4), 4, ctrl = true))
        assertEquals(setOf(0, 1, 2, 3, 4), press(setOf(1), 0, shift = true))
        assertEquals(emptySet<Int>(), press(setOf(2), 2))
    }

    @Test
    fun symbolsBelongToThePartNextToThem() {
        val text = "[350] ♥ [MVP+] ★ ★ Swift ♥: Hello!"
        val symbols = mapOf(CustomizerPart.LEVEL to (null to "♥"), CustomizerPart.RANK to (null to "★"), CustomizerPart.NAME to ("★" to "♥"))
        val parts = partsOf(charsOf(Component.literal(text)), "Swift", null) { symbols[it] ?: null to null }
        val found = parts.asSequence().filter { it.value.symbol }.map { it.key to it.value.part }.sortedBy { it.first }.toList()
        assertEquals(listOf(6 to CustomizerPart.LEVEL, 15 to CustomizerPart.RANK, 17 to CustomizerPart.NAME, 25 to CustomizerPart.NAME), found)
    }

    @Test
    fun everyPartOfThePreviewLineIsFound() {
        val text = "[SBO Owner] [350] [MVP+] ★ Swift ★"
        val parts = partsOf(charsOf(Component.literal(text)), "Swift", "SBO Owner")
        fun textOf(part: String) = text.filterIndexed { i, _ -> parts[i]?.part == part }
        assertEquals(
            listOf("[SBO Owner]", "[350]", "[MVP+]", "Swift"),
            listOf(CustomizerPart.TAG, CustomizerPart.LEVEL, CustomizerPart.RANK, CustomizerPart.NAME).map(::textOf),
        )
        assertEquals((0..4).toList(), parts.values.mapNotNull { it.letter }.sorted())
    }
}
