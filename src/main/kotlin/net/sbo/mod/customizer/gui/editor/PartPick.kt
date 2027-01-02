package net.sbo.mod.customizer.gui.editor

import net.sbo.mod.customizer.gui.stage.CharPart
import net.sbo.weaveui.core.event.MouseEvent

/**
 * What is picked in the editor and how the preview and the letter tiles change it.
 *
 * @property section the open section
 * @property letters the picked letters of the name by position, empty for the whole name
 * @property press a part or letter was pressed
 * @property enter the mouse moved onto a part or letter, which picks more letters while it is held down
 * @property clear goes back to the whole name
 */
internal class PartPick(
    val section: String,
    val letters: Set<Int>,
    val press: (CharPart, MouseEvent) -> Unit,
    val enter: (CharPart) -> Unit,
    val clear: () -> Unit,
)
