package net.sbo.mod.guis

import net.sbo.mod.utils.overlay.ToastKind
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.checkbox
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.header
import net.sbo.weaveui.core.dsl.modal
import net.sbo.weaveui.core.dsl.scroll
import net.sbo.weaveui.core.dsl.segmented
import net.sbo.weaveui.core.dsl.span
import net.sbo.weaveui.core.dsl.useToast
import net.sbo.weaveui.fabric.WeaveUI
import net.sbo.mod.guis.look.SboLook
import net.sbo.mod.guis.look.UiScale
import net.sbo.mod.guis.look.useSboScale
import net.sbo.mod.guis.look.useSboTheme
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.DataReset
import net.sbo.mod.utils.data.DataReset.Part
import net.sbo.mod.utils.data.DataReset.Where
import net.sbo.mod.utils.data.cloud.CloudSync
import net.sbo.mod.guis.look.closeButton

/**
 * The Reset Data window: pick what goes back to the start, for which SkyBlock profiles and where (local, the cloud
 * or both). It says in plain words what happens before anything is reset, see DataReset.
 * Opens with /sboresetdata, from the Cloud Sync window and from the settings.
 */
object ResetDataGui {
    private val STYLES = listOf("sbo:ui/cloud/cloud.css", SboLook.STYLE)

    /** Opens the window. Must run on the client thread. */
    fun open() {
        ScreenBack.open { WeaveUI.open(App, STYLES, title = "SBO Reset Data") }
    }

    private val App = component("ResetData") {
        val toast = useToast()
        useSboScale(UiScale.own(DataManager.sboData.cloudSyncUiScale))
        useSboTheme("cloud")
        // With the separate Alpha Network data loaded only its copies can be reset, see DataReset
        val alpha = DataManager.alphaActive
        var parts by useState(DataReset.available().toSet() - Part.ACHIEVEMENTS)
        var allProfiles by useState(false)
        var where by useState(Where.PC)
        var confirm by useState(false)

        // Cloud Sync reports through toasts while this window is open
        useEffect {
            CloudSync.toaster = { kind, title, message -> toast.show(message, kind.id, title, durationMs = if (kind == ToastKind.ERROR) 6000 else 3500) }
            onCleanup { CloudSync.toaster = null }
        }

        val local = where != Where.CLOUD
        val nothing = local && parts.isEmpty()

        // A fixed height, so the list scrolls and the buttons below it always stay in view
        div(className = "cs-window cs-tall") {
            header(className = "cs-header") {
                span(className = "cs-title") { +"Reset Data" }
                div(className = "cs-spacer")
                button(className = "cs-header-button", title = "Opens Cloud Sync", onClick = { CloudSyncGui.open() }) { +"Cloud Sync" }
                closeButton("cs-close") { WeaveUI.close() }
            }
            scroll(className = "cs-body weaveui-autohide") {
                section("Where") {
                    if (alpha) {
                        div(className = "cs-hint") { +"Alpha Network: only your separate Alpha data. Your main data and your cloud save stay." }
                    } else {
                        segmented(value = where.name, onChange = { where = Where.valueOf(it) }) {
                            option(Where.PC.name, "Local", title = "Only your local data, your cloud save stays")
                            option(Where.CLOUD.name, "Cloud", title = "Only your cloud save, your local data stays")
                            option(Where.BOTH.name, "Both", title = "Your local data, and then the cloud gets your local data")
                        }
                    }
                }

                section("What") {
                    if (!local) {
                        div(className = "cs-hint") { +"In the cloud there is no picking: the whole cloud save is deleted." }
                    } else {
                        DataReset.available().forEach { part ->
                            div(className = "cs-setting") {
                                checkbox(
                                    checked = part in parts,
                                    onChange = { e -> parts = if (e.checked) parts + part else parts - part },
                                    label = part.label,
                                )
                            }
                            div(className = "cs-hint") { +part.description }
                        }
                    }
                }

                if (local && parts.any { it.perProfile }) section("SkyBlock profiles") {
                    segmented(value = if (allProfiles) "all" else "this", onChange = { allProfiles = it == "all" }) {
                        option("this", "This profile", title = "Only the profile you are on right now")
                        option("all", "All profiles", title = "Every SkyBlock profile of this account")
                    }
                    div(className = "cs-hint") { +"Only for the trackers, past events, drop counters and the Archfiend Helmet tracker. Everything else is the same on all profiles." }
                }
            }
            div(className = "cs-footer") {
                div(className = "cs-spacer")
                button(onClick = { WeaveUI.close() }) { +"Cancel" }
                button(
                    className = "cs-danger-filled",
                    disabled = nothing || CloudSync.busy != null,
                    title = if (nothing) "Pick something to reset first" else "Shows what happens and asks once more",
                    onClick = { confirm = true },
                ) { +"Reset" }
            }
        }

        modal(open = confirm, onClose = { confirm = false }, className = "cs-modal") {
            div(className = "cs-modal-title") { +"Reset now?" }
            summary(parts, allProfiles, where, alpha).forEach { line -> div(className = "cs-modal-text") { +line } }
            div(className = "cs-buttons cs-modal-buttons") {
                button(onClick = { confirm = false }) { +"Cancel" }
                button(className = "cs-danger-filled", onClick = {
                    confirm = false
                    DataReset.run(parts, allProfiles, where)
                    when {
                        alpha -> toast.show("Done.", ToastKind.SUCCESS.id, "Reset Data", durationMs = 4000)
                        where != Where.CLOUD -> toast.show("Done. The backup is under Cloud Sync > Backups.", ToastKind.SUCCESS.id, "Reset Data", durationMs = 4000)
                    }
                }) { +"Reset" }
            }
        }
    }

    private fun NodeBuilder.section(title: String, content: NodeBuilder.() -> Unit) {
        div(className = "cs-setting-title cs-section") { +title }
        content()
    }

    /** What the reset does, in plain words, shown before it runs. */
    internal fun summary(parts: Set<Part>, allProfiles: Boolean, where: Where, alpha: Boolean): List<String> = buildList {
        if (alpha) {
            val profiles = if (allProfiles && parts.any { it.perProfile }) " on all your SkyBlock profiles" else ""
            add("Alpha Network: ${parts.sortedBy { it.ordinal }.joinToString(", ") { it.label }} of your separate Alpha data go back to the start$profiles.")
            add("Your main data and your cloud save stay as they are. No backup is made.")
            add("Never reset: your Total tracker.")
            return@buildList
        }
        if (where != Where.CLOUD) {
            if (parts.isEmpty()) {
                add("Locally: nothing is picked, so nothing is reset.")
            } else {
                val profiles = when {
                    parts.none { it.perProfile } -> ""
                    allProfiles -> " The trackers, past events, drop counters and the Archfiend Helmet tracker go back to the start on all your SkyBlock profiles."
                    else -> " The trackers, past events, drop counters and the Archfiend Helmet tracker only on the SkyBlock profile you are on."
                }
                add("Locally: ${parts.sortedBy { it.ordinal }.joinToString(", ") { it.label }} go back to the start.$profiles")
                add("Before that, SBO saves a backup on this PC. You can load it under Cloud Sync > Backups.")
            }
        }
        when (where) {
            Where.PC -> add("Your cloud save stays as it is. Auto Sync waits until you Upload or Download in Cloud Sync, so it is not overwritten.")
            Where.CLOUD -> {
                add("In the cloud: your whole cloud save is deleted. SBO saves a copy of it in the backup folder on this PC first.")
                add("Your local data does not change.")
            }
            Where.BOTH -> add("In the cloud: after the reset, your local data is uploaded and replaces your cloud save.")
        }
        add("Never reset: your Total tracker, your SBO key and your sign key.")
    }
}
