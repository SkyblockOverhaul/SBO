package net.sbo.mod.guis

import net.sbo.mod.guis.look.SboLook
import net.sbo.mod.guis.look.UiScale
import net.sbo.mod.guis.look.useSboScale
import net.sbo.mod.guis.look.useSboTheme
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.h2
import net.sbo.weaveui.core.dsl.header
import net.sbo.weaveui.core.dsl.scroll
import net.sbo.weaveui.core.dsl.select
import net.sbo.weaveui.core.dsl.slider
import net.sbo.weaveui.core.dsl.span
import net.sbo.weaveui.core.dsl.useToast
import net.sbo.weaveui.fabric.WeaveUI
import net.sbo.mod.SBO.mc
import net.sbo.mod.settings.Settings
import net.sbo.mod.settings.categories.General
import net.sbo.mod.settings.categories.General.DoubleSoundOrder
import net.sbo.mod.utils.SoundHandler
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.configs.sound.SoundSettingsData
import net.sbo.mod.utils.events.Register
import kotlin.math.roundToInt
import kotlin.reflect.KMutableProperty1
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.guis.look.closeButton

@SboModule
object SoundsGui {
    private val STYLES = listOf("sbo:ui/sounds/sounds.css", SboLook.STYLE)


    /** Opens the window. Must run on the client thread. */
    fun open() {
        ScreenBack.open { WeaveUI.open(App, STYLES, title = "SBO Sounds") }
    }

    fun init() {
        Register.command("sbosounds") { mc.schedule { open() } }
    }

    private data class SoundSetting(
        val label: String,
        val sound: KMutableProperty1<SoundSettingsData, String>,
        val volume: KMutableProperty1<SoundSettingsData, Float>
    )

    private const val HELMET = "Archfiend Helmet"
    private val GROUPS = listOf(
        "Spawns" to listOf(
            SoundSetting("Inquisitor Spawn", SoundSettingsData::inqSound, SoundSettingsData::inqVolume),
            SoundSetting("Sphinx Spawn", SoundSettingsData::sphinxSound, SoundSettingsData::sphinxVolume),
            SoundSetting("King Minos Spawn", SoundSettingsData::kingSound, SoundSettingsData::kingVolume),
            SoundSetting("Manticore Spawn", SoundSettingsData::mantiSound, SoundSettingsData::mantiVolume),
            SoundSetting("Cocoon", SoundSettingsData::cocoonSound, SoundSettingsData::cocoonVolume),
            SoundSetting("Burrow Found", SoundSettingsData::burrowFoundSound, SoundSettingsData::burrowVolume),
        ),
        "Low HPs" to listOf(
            SoundSetting("Inquisitor Low HP", SoundSettingsData::lowInqHpSound, SoundSettingsData::lowInqHpVolume),
            SoundSetting("Sphinx Low HP", SoundSettingsData::lowSphinxHpSound, SoundSettingsData::lowSphinxHpVolume),
            SoundSetting("King Minos Low HP", SoundSettingsData::lowKingHpSound, SoundSettingsData::lowKingHpVolume),
            SoundSetting("Manticore Low HP", SoundSettingsData::lowMantiHpSound, SoundSettingsData::lowMantiHpVolume),
        ),
        "Drops" to listOf(
            SoundSetting("Chimera Drop", SoundSettingsData::chimSound, SoundSettingsData::chimVolume),
            SoundSetting("Brain Food Drop", SoundSettingsData::bfSound, SoundSettingsData::bfVolume),
            SoundSetting("Looting 7 Drop", SoundSettingsData::lootingSound, SoundSettingsData::lootingVolume),
            SoundSetting("Manti-Core Drop", SoundSettingsData::coreSound, SoundSettingsData::coreVolume),
            SoundSetting("Fateful Stinger Drop", SoundSettingsData::stingerSound, SoundSettingsData::stingerVolume),
            SoundSetting("Shimmering Wool Drop", SoundSettingsData::woolSound, SoundSettingsData::woolVolume),
            SoundSetting("Minos Relic Drop", SoundSettingsData::relicSound, SoundSettingsData::relicVolume),
            SoundSetting("Daedalus Stick Drop", SoundSettingsData::stickSound, SoundSettingsData::stickVolume),
            SoundSetting("Braided Feather", SoundSettingsData::braidedFeatherSound, SoundSettingsData::braidedFeatherVolume),
            SoundSetting("Misc Drop", SoundSettingsData::miscDropSound, SoundSettingsData::miscDropVolume),
        ),
        HELMET to listOf(
            SoundSetting("Doubled Drop", SoundSettingsData::archfiendDoubleSound, SoundSettingsData::archfiendDoubleVolume),
            SoundSetting("Deleted Drop", SoundSettingsData::archfiendDeleteSound, SoundSettingsData::archfiendDeleteVolume),
        ),
    )

    private val App = component("Sounds") {
        val settings = DataManager.soundSettingsData
        val sounds = useStateLazy { SoundHandler.getAvailableSoundsWithExt() }
        val toast = useToast()

        fun reload() {
            val before = sounds.value
            val after = SoundHandler.getAvailableSoundsWithExt()
            sounds.set(after)
            val added = after.count { it !in before }
            val removed = before.count { it !in after }
            val changes = listOfNotNull(
                "$added new".takeIf { added > 0 },
                "$removed removed".takeIf { removed > 0 }
            )
            if (changes.isEmpty()) toast.info("No changes, ${after.size} sounds in the folder.", title = "Sounds reloaded")
            else toast.success("${changes.joinToString(", ")}, ${after.size} sounds in the folder.", title = "Sounds reloaded")
        }
        var master by useState(percent(settings.masterVolume))
        var doubleOrder by useState(General.archfiendDoubleSoundOrder)
        var uiScale by useState(UiScale.own(settings.uiScale))
        useSboScale(uiScale)
        useSboTheme("sounds")

        // Changes are saved right away, this catches a slider still being dragged when the window closes
        useEffect { onCleanup { settings.save() } }

        div(className = "snd-window") {
            header(className = "snd-header") {
                span(className = "snd-title") { +"Sounds" }
                div(className = "snd-spacer")
                closeButton("snd-close") { WeaveUI.close() }
            }

            scroll(className = "snd-body weaveui-autohide") {
                h2(className = "snd-section") { +"General" }
                settingRow("Master Volume", "Applies to every sound below.") {
                    slider(
                        value = master,
                        onChange = { master = it; settings.masterVolume = it / 100f },
                        onChangeEnd = { settings.save() },
                        showValue = true,
                        format = { "$it%" },
                        className = "snd-volume"
                    )
                }
                settingRow("Size", "How big the sound window is. Auto uses your Minecraft GUI scale.") {
                    select(value = UiScale.id(uiScale), onChange = { e ->
                        uiScale = UiScale.parse(e.value)
                        settings.uiScale = uiScale
                        settings.save()
                    }, className = "snd-scale-select") {
                        UiScale.OWN_CHOICES.forEach { scale -> option(UiScale.id(scale), UiScale.label(scale)) }
                    }
                }
                settingRow(
                    "Sound Folder",
                    "Put your own sounds in here (${SoundHandler.SUPPORTED_EXTENSIONS.joinToString(", ")}), then reload the list."
                ) {
                    div(className = "snd-buttons") {
                        button(onClick = { SoundHandler.openSoundFolder() }) { +"Open Folder" }
                        button(title = "Looks for new files in the sound folder", onClick = { reload() }) { +"Reload" }
                    }
                }

                GROUPS.forEach { (title, group) ->
                    h2(className = "snd-section", key = "title:$title") { +title }
                    group.forEach { setting -> SoundRow(SoundRowProps(setting, sounds.value), key = setting.label) }
                    if (title == HELMET) settingRow("Double Sound Order", doubleOrder.description) {
                        select(value = doubleOrder.name, className = "snd-scale-select", onChange = {
                            doubleOrder = DoubleSoundOrder.valueOf(it.value)
                            General.archfiendDoubleSoundOrder = doubleOrder
                            Settings.save()
                        }) {
                            DoubleSoundOrder.entries.forEach { option(it.name, it.label, title = it.description) }
                        }
                    }
                }
            }
        }
    }

    private data class SoundRowProps(val setting: SoundSetting, val sounds: List<String>)

    private val SoundRow = component<SoundRowProps>("SoundRow") { (setting, sounds) ->
        val settings = DataManager.soundSettingsData
        var sound by useState(setting.sound.get(settings))
        var volume by useState(percent(setting.volume.get(settings)))

        div(className = "snd-row") {
            span(className = "snd-label", title = setting.label) { +setting.label }
            select(
                value = sound,
                onChange = { e ->
                    sound = e.value
                    setting.sound.set(settings, e.value)
                    settings.save()
                },
                searchable = true,
                searchPlaceholder = "Search sounds",
                className = "snd-sound"
            ) {
                option("", "(None)")
                // A file that was removed from the folder still shows as picked
                if (sound.isNotEmpty() && sound !in sounds) option(sound, sound, title = "Not in the sound folder anymore")
                sounds.forEach { option(it, it) }
            }
            slider(
                value = volume,
                onChange = { volume = it; setting.volume.set(settings, it / 100f) },
                onChangeEnd = { settings.save() },
                showValue = true,
                format = { "$it%" },
                className = "snd-volume"
            )
            button(
                className = "snd-test",
                disabled = sound.isEmpty(),
                title = if (sound.isEmpty()) "Pick a sound first" else "Plays the sound at this volume",
                onClick = { SoundHandler.playCustomSound(sound, volume / 100f) }
            ) { +"Test" }
        }
    }

    private fun NodeBuilder.settingRow(title: String, text: String, control: NodeBuilder.() -> Unit) {
        div(className = "snd-setting") {
            div(className = "snd-setting-text") {
                div(className = "snd-setting-title") { +title }
                div(className = "snd-hint") { +text }
            }
            control()
        }
    }


    private fun percent(volume: Float): Int = (volume * 100).roundToInt().coerceIn(0, 100)
}
