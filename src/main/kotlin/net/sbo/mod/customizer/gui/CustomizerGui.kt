package net.sbo.mod.customizer.gui

import net.sbo.mod.SBO.mc
import net.sbo.mod.customizer.SboCustomizer
import net.sbo.mod.customizer.data.CustomizerPart
import net.sbo.mod.customizer.data.CustomizerPresets
import net.sbo.mod.customizer.data.CustomizerSettings
import net.sbo.mod.customizer.data.OwnCustomizerResponse
import net.sbo.mod.customizer.data.PartColor
import net.sbo.mod.customizer.data.TeamTagPlace
import net.sbo.mod.customizer.gui.editor.EditHistory
import net.sbo.mod.customizer.gui.editor.LetterPicker
import net.sbo.mod.customizer.gui.editor.PartPanel
import net.sbo.mod.customizer.gui.editor.PartPanelProps
import net.sbo.mod.customizer.gui.editor.PartPick
import net.sbo.mod.customizer.gui.editor.SYMBOLS
import net.sbo.mod.customizer.gui.editor.letterPanel
import net.sbo.mod.customizer.gui.editor.playerPanel
import net.sbo.mod.customizer.gui.sidebar.PresetPicker
import net.sbo.mod.customizer.gui.sidebar.PresetPickerProps
import net.sbo.mod.customizer.gui.sidebar.SectionList
import net.sbo.mod.customizer.gui.sidebar.SectionListProps
import net.sbo.mod.customizer.gui.stage.CharPart
import net.sbo.mod.customizer.gui.stage.Stage
import net.sbo.mod.customizer.gui.stage.StageProps
import net.sbo.mod.customizer.gui.supporters.Supporters
import net.sbo.mod.customizer.gui.supporters.SupportersProps
import net.sbo.mod.customizer.gui.supporters.SupportersStage
import net.sbo.mod.customizer.gui.supporters.SupportersStageProps
import net.sbo.mod.customizer.gui.supporters.TextSizes
import net.sbo.mod.guis.ScreenBack
import net.sbo.mod.guis.look.SboLook
import net.sbo.mod.guis.look.closeButton
import net.sbo.mod.guis.look.useFullscreen
import net.sbo.mod.guis.look.useSboTheme
import net.sbo.mod.utils.data.SboFolder
import net.sbo.mod.utils.http.SboApi
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.header
import net.sbo.weaveui.core.dsl.img
import net.sbo.weaveui.core.dsl.modal
import net.sbo.weaveui.core.dsl.scroll
import net.sbo.weaveui.core.dsl.span
import net.sbo.weaveui.core.dsl.useEscapeBack
import net.sbo.weaveui.core.dsl.useToast
import net.sbo.weaveui.core.event.KeyboardEvent
import net.sbo.weaveui.core.event.MouseEvent
import net.sbo.weaveui.fabric.WeaveUI

/**
 * SBO Customizer (/sbocustomizer): your customizer, the look of your name and your player size. Covers the whole screen.
 * Left the presets and the parts, in the middle the real player model as others see it, built by the same code as in
 * game, right everything of the picked part or of single letters of the name.
 */
object CustomizerGui {
    fun open() {
        ScreenBack.open { WeaveUI.open(App, STYLES, title = "SBO Customizer") }
    }
}

private val STYLES = listOf("sbo:ui/customizer/customizer.css", SboLook.STYLE)
internal const val LOGO = "sbo:textures/font/customizer.png"

/** Sections of the editor after the parts: your player, then how other supporters look to you ([SUPPORTERS]). */
internal const val PLAYER = "player"
internal const val SUPPORTERS = "supporters"
/** Not a part of its own: tag, level, rank and name while they share one look. */
internal const val LINE = "line"

/** Smaller screens use a smaller GUI scale, so the window always has at least this size. */
private const val MIN_WIDTH = 560f
private const val MIN_HEIGHT = 300f

private sealed interface Load {
    data object Loading : Load
    data class Failed(val message: String, val notEligible: Boolean) : Load
    data class Ready(val customizer: OwnCustomizerResponse) : Load
}

private val App = component("Customizer") {
    val toast = useToast()
    var load by useState<Load>(Load.Loading)
    var presets by useState<CustomizerPresets?>(null)
    var draft by useState<CustomizerSettings?>(null)
    val owner = useMemo { SboFolder.uuid }
    val file = CustomizerPresets.file
    val mounted = useRef(true)
    val gradients = useMemo { mutableMapOf<Int, MutableMap<String, PartColor>>() }
    var saving by useState(false)
    var leaving by useState(false)
    var section by useState(CustomizerPart.NAME)
    var letters by useState(emptySet<Int>())
    val picker = useMemo { LetterPicker() }
    val history = useMemo { EditHistory() }
    var place by useState(TeamTagPlace.HEAD)
    var opened by useState(emptySet<String>())
    /** Here and not in Supporters, so the stage shows the text sizes while the sliders move. */
    var textSizes by useState(TextSizes(SboCustomizer.lineSize(), SboCustomizer.nameSize()))
    /** Counts the changes on Supporters, so the sample supporter draws again with them. */
    var supportersChanges by useState(0)
    var previewedPlayer by useState<String?>(null)
    val height = useFullscreen(MIN_WIDTH, MIN_HEIGHT)
    useSboTheme("customizer")

    fun sameAccount() = owner == SboFolder.uuid && SboFolder.sameAccount()

    fun commit(next: CustomizerPresets): Boolean {
        if (!sameAccount()) {
            toast.error("Reopen the Customizer for the current Minecraft account.")
            return false
        }
        try {
            next.write(file)
        } catch (e: Exception) {
            toast.error("Could not save ${file.fileName}: ${e.message}")
            return false
        }
        if (next.selectedPreset != presets?.selectedPreset) {
            presets?.let { gradients.remove(it.selectedPreset) }
            history.clear()
            letters = emptySet()
            draft = next.active.settings ?: (load as? Load.Ready)?.customizer?.let(CustomizerPresets::plain)
        }
        presets = next
        return true
    }

    fun loaded(response: OwnCustomizerResponse) {
        if (!mounted.current) return
        if (!sameAccount()) {
            load = Load.Failed("Reopen the Customizer for the current Minecraft account.", false)
            return
        }
        if (response.success && response.settings != null) {
            SboCustomizer.rememberAccess(true)
            val book = try {
                CustomizerPresets.load(file, response.settings)
            } catch (e: Exception) {
                load = Load.Failed("Could not open ${file.fileName}: ${e.message}", false)
                return
            }
            presets = book
            draft = book.effectiveSettings(book.selectedPreset, response)
            load = Load.Ready(response)
        } else {
            if (response.code == "NOT_ELIGIBLE") SboCustomizer.rememberAccess(false)
            load = Load.Failed(response.error ?: "Could not load your customizer.", response.code == "NOT_ELIGIBLE")
        }
    }

    useEffect {
        onCleanup { mounted.current = false }
        SboApi.ownCustomizer()
            .toJson<OwnCustomizerResponse>(ignoreUnknownKeys = true) { mc.execute { loaded(it) } }
            .error { mc.execute { if (mounted.current) load = Load.Failed("Could not reach the SBO server: ${it.message}", false) } }
    }

    fun save(settings: CustomizerSettings, account: OwnCustomizerResponse, closeAfterSave: Boolean = false) {
        if (saving || !sameAccount()) return
        if (settings == account.settings) {
            val current = presets ?: return
            if (commit(current.withActiveSettings(settings, account)) && closeAfterSave) WeaveUI.close()
            return
        }
        saving = true
        SboApi.saveCustomizer(settings.forPublishing(account))
            .toJson<OwnCustomizerResponse>(ignoreUnknownKeys = true) { response ->
                mc.execute {
                    if (!sameAccount()) return@execute
                    if (response.success) SboCustomizer.fetch()
                    if (!mounted.current) return@execute
                    saving = false
                    if (response.success && response.settings != null) {
                        load = Load.Ready(response)
                        val current = presets
                        if (current != null && commit(current.withActiveSettings(settings, account)) && draft == settings) {
                            draft = settings
                            if (closeAfterSave) WeaveUI.close()
                        }
                        toast.success("Others see your new look within the next 10 minutes.", title = "Saved")
                    } else {
                        toast.error(response.error ?: "Could not save.", title = "SBO Customizer", durationMs = 6000)
                    }
                }
            }
            .error {
                mc.execute {
                    if (!mounted.current || !sameAccount()) return@execute
                    saving = false
                    toast.error("Could not reach the SBO server: ${it.message}", title = "SBO Customizer", durationMs = 6000)
                }
            }
    }

    val ready = load as? Load.Ready
    val book = presets
    val settings = draft
    val unpublished = ready != null && settings != ready.customizer.settings
    val edited = book != null && ready != null && settings != book.effectiveSettings(book.selectedPreset, ready.customizer)

    fun edit(next: CustomizerSettings, key: String? = null) {
        val old = draft ?: return
        if (next == old) return
        history.push(old, key)
        draft = next
    }

    fun undo() { draft?.let(history::undo)?.let { draft = it } }

    fun redo() { draft?.let(history::redo)?.let { draft = it } }

    fun openSection(id: String) {
        previewedPlayer = null
        letters = emptySet()
        section = id
    }

    fun press(part: CharPart, event: MouseEvent) {
        val letter = part.letter
        if (event.button != 0) return
        if (part.part != section || letter == null) {
            openSection(part.part)
            if (part.symbol) opened = opened + SYMBOLS
            return
        }
        letters = picker.press(letters, letter, event.ctrlKey, event.shiftKey)
    }

    val pick = PartPick(section, letters, ::press, { part -> part.letter?.let(picker::enter)?.let { letters = it } }) { letters = emptySet() }
    useDocumentEvent("mouseup") { picker.release() }
    useDocumentEvent("keydown") { event ->
        if (event !is KeyboardEvent || !event.ctrlKey || saving || leaving || event.target.tagName == "input") return@useDocumentEvent
        when (event.key.lowercase()) {
            "z" -> if (event.shiftKey) redo() else undo()
            "y" -> redo()
            else -> return@useDocumentEvent
        }
        event.preventDefault()
    }

    fun close() {
        when {
            !sameAccount() -> WeaveUI.close()
            saving -> return
            unpublished || edited -> leaving = true
            else -> WeaveUI.close()
        }
    }
    useEscapeBack(letters.isNotEmpty() || unpublished || edited || saving) { if (letters.isNotEmpty()) letters = emptySet() else close() }

    div(className = "cz-window") {
        header(className = "cz-header") {
            img(LOGO, className = "cz-logo")
            span(className = "cz-title") { +"SBO Customizer" }
            ready?.customizer?.rankInfo?.let { rank ->
                span(className = "cz-rank", style = "background: ${background(PartColor(rank.color, rank.to), CustomizerPart.TAG)}") { +rank.label }
            }
            div(className = "cz-spacer")
            if (ready != null && book != null && settings != null) {
                iconButton("undo", "Undo (Ctrl+Z)", !saving && history.canUndo) { undo() }
                iconButton("redo", "Redo (Ctrl+Y)", !saving && history.canRedo) { redo() }
                div(className = "cz-hint cz-save-state") { +when {
                    edited -> "Unsaved changes"
                    unpublished -> "Saved locally"
                    else -> "Published"
                } }
                button(className = "cz-primary", disabled = saving || !(edited || unpublished), onClick = { save(settings, ready.customizer) }) {
                    +if (saving) "Saving..." else "Save"
                }
            }
            closeButton("cz-close") { close() }
        }
        div(className = "cz-body") {
            val supportersProps = SupportersProps(textSizes, { textSizes = it }, { supportersChanges++ }, previewedPlayer) { previewedPlayer = it }
            val failure = load as? Load.Failed
            val shownSection = if (failure != null) SUPPORTERS else section
            div(className = "cz-nav") {
                if (ready != null && book != null && settings != null) {
                    div(className = "cz-caption") { +"Preset" }
                    PresetPicker(PresetPickerProps(book, ready.customizer, saving, ::commit, settings) {
                        gradients.remove(book.selectedPreset)
                        letters = emptySet()
                        edit(it)
                    })
                }
                SectionList(SectionListProps(ready?.customizer, settings, shownSection, ::openSection))
            }
            if (shownSection == SUPPORTERS) {
                SupportersStage(SupportersStageProps(textSizes, supportersChanges, previewedPlayer, height, place) { place = it })
            } else {
                Stage(StageProps(ready?.customizer, settings, textSizes, height, place, { place = it }, pick))
            }
            val panel = "panel:${book?.selectedPreset}:$shownSection:${letters.isEmpty()}"
            scroll(className = "cz-side weaveui-autohide", key = panel) {
                when {
                    load == Load.Loading -> div(className = "cz-center") { +"Loading..." }
                    shownSection == SUPPORTERS -> {
                        failure?.let { failed(it) }
                        Supporters(supportersProps)
                    }
                    ready == null || book == null || settings == null -> Unit
                    section == PLAYER -> playerPanel(ready.customizer, settings, ::edit)
                    letters.isNotEmpty() -> letterPanel(ready.customizer, settings, pick, ::edit)
                    else -> PartPanel(PartPanelProps(
                        ready.customizer, settings, pick, gradients.getOrPut(book.selectedPreset) { mutableMapOf() },
                        opened, { opened = if (it in opened) opened - it else opened + it }, ::edit,
                    ))
                }
            }
        }
    }

    if (ready != null && book != null && settings != null) {
        modal(open = leaving, onClose = { leaving = false }, className = "cz-modal") {
            div(className = "cz-modal-title") { +"Unsaved changes" }
            div(className = "cz-modal-buttons") {
                button(onClick = { leaving = false }) { +"Keep editing" }
                button(className = "cz-danger", onClick = {
                    val restored = book.select(book.selectedPreset, book.active.copy(settings = book.active.settings))
                    if (!commit(restored)) return@button
                    gradients.remove(book.selectedPreset)
                    draft = book.effectiveSettings(book.selectedPreset, ready.customizer)
                    WeaveUI.close()
                }) { +"Discard" }
                button(className = "cz-primary", onClick = {
                    leaving = false
                    save(settings, ready.customizer, closeAfterSave = true)
                }) { +"Save" }
            }
        }
    }
}

private fun NodeBuilder.iconButton(icon: String, title: String, enabled: Boolean, onClick: () -> Unit) {
    button(className = "cz-icon-button", title = title, disabled = !enabled, onClick = { onClick() }) {
        img("sbo:ui/customizer/$icon.svg", className = "cz-icon")
    }
}

internal fun hasTag(customizer: OwnCustomizerResponse): Boolean = customizer.team && customizer.rankInfo?.tag != null

private fun NodeBuilder.failed(state: Load.Failed) {
    if (!state.notEligible) {
        div(className = "cz-error") { +state.message }
        return
    }
    div(className = "cz-steps") {
        div(className = "cz-steps-title") { +"For SBO supporters (Patreon or Ko-fi)." }
        div(className = "cz-step-text") { +"1. Link your Minecraft account: /link followed by your Minecraft name on the SBO Discord." }
        div(className = "cz-step-text") { +"2. Use the Discord account with the supporter role." }
        div(className = "cz-step-text") { +"3. Open this again with /${SboCustomizer.COMMAND}. New roles can take a few minutes." }
    }
}
