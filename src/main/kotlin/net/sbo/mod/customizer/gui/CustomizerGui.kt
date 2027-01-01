package net.sbo.mod.customizer.gui

import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.header
import net.sbo.weaveui.core.dsl.img
import net.sbo.weaveui.core.dsl.modal
import net.sbo.weaveui.core.dsl.scroll
import net.sbo.weaveui.core.dsl.segmented
import net.sbo.weaveui.core.dsl.span
import net.sbo.weaveui.core.dsl.useEscapeBack
import net.sbo.weaveui.core.dsl.useToast
import net.sbo.weaveui.fabric.WeaveUI
import net.sbo.mod.SBO.mc
import net.sbo.mod.customizer.SboCustomizer
import net.sbo.mod.guis.look.SboLook
import net.sbo.mod.guis.look.useFitScale
import net.sbo.mod.guis.look.useSboScale
import net.sbo.mod.guis.look.useSboTheme
import net.sbo.mod.customizer.CustomizerPart
import net.sbo.mod.customizer.CustomizerPresets
import net.sbo.mod.customizer.CustomizerSettings
import net.sbo.mod.customizer.OwnCustomizerResponse
import net.sbo.mod.customizer.PartColor
import net.sbo.mod.utils.data.SboFolder
import net.sbo.mod.utils.http.SboApi
import net.sbo.mod.guis.look.closeButton
import net.sbo.mod.guis.ScreenBack

/**
 * SBO Customizer (/sbocustomizer): your customizer, the look of your name and your player size.
 * Left the real player model with the name tag, tab line and chat line as others see them, built by the same code
 * as in game; right everything of one part in one place.
 */
object CustomizerGui {
    fun open() {
        ScreenBack.open { WeaveUI.open(App, STYLES, title = "SBO Customizer") }
    }
}

private val STYLES = listOf("sbo:ui/customizer/customizer.css", SboLook.STYLE)
internal const val LOGO = "sbo:textures/font/customizer.png"

/** Sections of the editor after the parts: your player, then how other supporters look to you ([SUPPORTERS]). */
private const val PLAYER = "player"
private const val SUPPORTERS = "supporters"
/** Not a part of its own: tag, level, rank and name while they share one look. */
internal const val LINE = "line"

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
    /** The part the symbols row in Player changes. */
    var symbolPart by useState(CustomizerPart.NAME)
    /** Here and not in Supporters, so the stage shows the text sizes while the sliders move. */
    var textSizes by useState(TextSizes(SboCustomizer.lineSize(), SboCustomizer.nameSize()))
    /** Counts the changes on Supporters, so the sample supporter draws again with them. */
    var supportersChanges by useState(0)
    var hoveredPlayer by useState<String?>(null)
    useSboScale()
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
    fun close() {
        when {
            !sameAccount() -> WeaveUI.close()
            saving -> return
            unpublished || edited -> leaving = true
            else -> WeaveUI.close()
        }
    }
    useEscapeBack(unpublished || edited || saving) { close() }
    val fit = useFitScale("customizer")

    div(className = "cz-window", ref = fit.ref, style = fit.style) {
        header(className = "cz-header") {
            img(LOGO, className = "cz-logo")
            span(className = "cz-title") { +"SBO Customizer" }
            ready?.customizer?.rankInfo?.let { rank ->
                span(className = "cz-rank", style = "background: ${background(PartColor(rank.color, rank.to), CustomizerPart.TAG)}") { +rank.label }
            }
            div(className = "cz-spacer")
            if (ready != null && book != null && settings != null) {
                span(className = "cz-hint") { +when {
                    edited -> "Unsaved changes"
                    unpublished -> "Saved locally"
                    else -> "Published"
                } }
                button(disabled = saving || !edited, title = "Restore the saved preset", onClick = {
                    gradients.remove(book.selectedPreset)
                    draft = book.effectiveSettings(book.selectedPreset, ready.customizer)
                }) { +"Undo" }
                button(className = "cz-primary", disabled = saving || !(edited || unpublished), onClick = { save(settings, ready.customizer) }) {
                    +if (saving) "Saving..." else "Save"
                }
            }
            closeButton("cz-close") { close() }
        }
        div(className = "cz-body") {
            val supportersProps = SupportersProps(textSizes, { textSizes = it }, { supportersChanges++ }) { player, inside ->
                if (inside) hoveredPlayer = player else if (hoveredPlayer == player) hoveredPlayer = null
            }
            if (load is Load.Failed || ready != null && section == SUPPORTERS) {
                SupportersStage(SupportersStageProps(textSizes, supportersChanges, hoveredPlayer))
            } else {
                Stage(StageProps(ready?.customizer, settings, textSizes))
            }
            div(className = "cz-editor") {
                when (val state = load) {
                    Load.Loading -> {
                        div(className = "cz-center") { +"Loading..." }
                    }
                    is Load.Failed -> scroll(className = "cz-panel cz-panel-tall weaveui-autohide") {
                        failed(state)
                        heading("How supporters look")
                        Supporters(supportersProps)
                    }
                    is Load.Ready -> if (book != null && settings != null) {
                        val customizer = state.customizer
                        PresetPicker(PresetPickerProps(book, customizer, saving, ::commit, settings) {
                            gradients.remove(book.selectedPreset)
                            draft = it
                        })
                        nav(customizer, section) {
                            hoveredPlayer = null
                            section = it
                        }
                        scroll(className = "cz-panel weaveui-autohide", key = "panel:${book.selectedPreset}:$section") {
                            when (section) {
                                PLAYER -> playerPanel(customizer, settings, symbolPart, { symbolPart = it }) { draft = it }
                                SUPPORTERS -> Supporters(supportersProps)
                                else -> partPanel(customizer, settings, section, gradients.getOrPut(book.selectedPreset) { mutableMapOf() }) {
                                    draft = it
                                }
                            }
                        }
                    }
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

private fun NodeBuilder.nav(customizer: OwnCustomizerResponse, section: String, onSection: (String) -> Unit) {
    segmented(value = section, onChange = onSection, className = "cz-nav") {
        option(CustomizerPart.STAT, "Logo & Stat")
        if (hasTag(customizer)) option(CustomizerPart.TAG, "Tag")
        option(CustomizerPart.LEVEL, "Level")
        option(CustomizerPart.RANK, "Rank")
        option(CustomizerPart.NAME, "Name")
        option(PLAYER, "Player")
        option(SUPPORTERS, "Supporters")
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
        div(className = "cz-step") { +"1. Link your Minecraft account: /link followed by your Minecraft name on the SBO Discord." }
        div(className = "cz-step") { +"2. Use the Discord account with the supporter role." }
        div(className = "cz-step") { +"3. Open this again with /${SboCustomizer.COMMAND}. New roles can take a few minutes." }
    }
}
