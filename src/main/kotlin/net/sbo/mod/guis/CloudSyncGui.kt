package net.sbo.mod.guis

import net.sbo.mod.utils.overlay.ToastKind
import net.sbo.mod.SBO
import net.sbo.mod.guis.look.SboLook
import net.sbo.mod.guis.look.UiScale
import net.sbo.mod.guis.look.useSboScale
import net.sbo.mod.guis.look.useSboTheme
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.classNames
import net.sbo.weaveui.core.dsl.useEscapeBack
import net.sbo.weaveui.core.dsl.details
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.header
import net.sbo.weaveui.core.dsl.img
import net.sbo.weaveui.core.dsl.input
import net.sbo.weaveui.core.dsl.modal
import net.sbo.weaveui.core.dsl.scroll
import net.sbo.weaveui.core.dsl.segmented
import net.sbo.weaveui.core.dsl.select
import net.sbo.weaveui.core.dsl.span
import net.sbo.weaveui.core.dsl.switch
import net.sbo.weaveui.core.dsl.tooltip
import net.sbo.weaveui.core.dsl.useToast
import net.sbo.weaveui.fabric.WeaveUI
import net.sbo.mod.utils.data.Backups
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.ProfileData
import net.sbo.mod.utils.data.cloud.CloudArea
import net.sbo.mod.utils.data.cloud.CloudDiff
import net.sbo.mod.utils.data.cloud.CloudSide
import net.sbo.mod.utils.data.cloud.CloudSync
import net.sbo.mod.utils.data.cloud.CloudSync.CompareResult
import net.sbo.mod.utils.data.cloud.CloudSync.SyncState
import net.sbo.mod.utils.data.cloud.CloudSyncKeys
import net.sbo.mod.utils.time.TimeUtil
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import net.sbo.mod.guis.look.closeButton

object CloudSyncGui {
    private const val PATREON_URL = "https://www.patreon.com/Skyblock_Overhaul"
    private const val KOFI_URL = "https://ko-fi.com/skyblock_overhaul"

    private val STYLES = listOf("sbo:ui/cloud/cloud.css", SboLook.STYLE)
    private val DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT).withZone(ZoneId.systemDefault())

    /** Opens the window. Must run on the client thread. */
    fun open() {
        ScreenBack.open { WeaveUI.open(App, STYLES, title = "SBO Cloud Sync") }
    }

    private val App = component("CloudSync") {
        val toast = useToast()
        var page by useState(Page.MAIN)
        useEscapeBack(page != Page.MAIN) { page = Page.MAIN }
        var uiScale by useState(UiScale.own(DataManager.sboData.cloudSyncUiScale))
        useSboScale(uiScale)
        useSboTheme("cloud")
        val size = WindowSize(uiScale) { scale ->
            uiScale = scale
            DataManager.sboData.cloudSyncUiScale = scale
            DataManager.sboData.save()
        }

        // Toasts of CloudSync land here while the window is open
        useEffect {
            CloudSync.toaster = { kind, title, message -> toast.show(message, kind.id, title, durationMs = if (kind == ToastKind.ERROR) 6000 else 3500) }
            onCleanup { CloudSync.toaster = null }
        }

        when (page) {
            Page.MAIN -> MainPage(MainProps(size, onCompare = { page = Page.COMPARE }, onBackups = { page = Page.BACKUPS }))
            Page.COMPARE -> ComparePage(CompareProps(size, onBack = { page = Page.MAIN }))
            Page.BACKUPS -> BackupsPage(BackupsProps(size, onBack = { page = Page.MAIN }))
        }
    }

    private enum class Page { MAIN, COMPARE, BACKUPS }

    // Window size picker in the header
    private data class WindowSize(val scale: Float?, val onChange: (Float?) -> Unit)

    private data class MainProps(val size: WindowSize, val onCompare: () -> Unit, val onBackups: () -> Unit)

    private val MainPage = component<MainProps>("CloudSyncMain") { (size, onCompare, onBackups) ->
        var status by useState<CloudSync.Status?>(null)
        var revision by useState(0)
        var signKey by useState(CloudSyncKeys.text().orEmpty())
        var confirmDelete by useState(false)
        var showKey by useState(false)
        var refreshing by useState(false)
        var refreshWait by useState(0L)
        val forceUpdate = useForceUpdate()
        val busy = CloudSync.busy

        // Status again after every upload, download or delete
        useEffect {
            val remove = CloudSync.addListener {
                forceUpdate()
                if (CloudSync.busy == null) revision++
            }
            onCleanup { remove() }
        }
        useEffect(revision) {
            CloudSync.fetchStatus { status = it }
        }
        // Keeps the refresh button's wait time current
        var nextUpload by useState(CloudSync.nextAutoUploadMs())
        useInterval(1000) {
            refreshWait = CloudSync.refreshWaitMs()
            nextUpload = CloudSync.nextAutoUploadMs()
        }

        fun refresh() {
            refreshing = true
            CloudSync.fetchStatus(refresh = true) {
                status = it
                refreshing = false
                refreshWait = CloudSync.refreshWaitMs()
            }
        }

        val notSupporter = status?.notSupporter == true
        val locked = busy != null || status == null
        val hasSave = status?.state !in setOf(SyncState.NO_SAVE, SyncState.ERROR, null)

        div(className = "cs-window") {
            windowHeader("Cloud Sync", size, onBackups = onBackups, showProfile = true)
            scroll(className = "cs-body weaveui-autohide") {
                statusCard(status, busy, refreshWait, nextUpload, refreshing || busy != null) { refresh() }

                // Without supporter status nothing below works, only why and the steps to fix it
                if (notSupporter) {
                    supporterInfo()
                    setupSteps()
                    return@scroll
                }

                CloudSync.question?.let { question ->
                    div(className = "cs-question") {
                        div(className = "cs-question-top") {
                            div(className = "cs-question-text") { +question.text }
                            closeButton(title = "Hide this question, decide later") { CloudSync.dismissQuestion() }
                        }
                        div(className = "cs-buttons") {
                            question.actions.forEach { action ->
                                button(
                                    className = classNames("cs-danger" to action.danger),
                                    title = action.hint,
                                    disabled = busy != null,
                                    onClick = { action.run() }
                                ) { +action.label }
                            }
                            if (hasSave) button(title = "Shows what is different before you decide", disabled = busy != null, onClick = { onCompare() }) { +"Compare" }
                        }
                    }
                }

                div(className = "cs-actions") {
                    button(className = "cs-primary", disabled = locked, title = "Saves your local data in the cloud", onClick = { CloudSync.upload() }) { +"Upload" }
                    button(disabled = locked || !hasSave, title = "Loads your cloud save on this PC. A backup is made first.", onClick = { CloudSync.download() }) { +"Download" }
                    button(disabled = locked || !hasSave, title = "Shows what is different", onClick = { onCompare() }) { +"Compare" }
                    div(className = "cs-spacer")
                    button(className = "cs-danger", disabled = locked || !hasSave, title = "Deletes your cloud save", onClick = { confirmDelete = true }) { +"Delete" }
                }

                val skippedThemes = CloudSync.skippedThemes
                if (skippedThemes.isNotEmpty()) div(className = "cs-warning") {
                    +"These own themes are not saved in the cloud: ${skippedThemes.joinToString(", ")}. Up to 10 theme files with 60 KB together fit, and their names may only use letters, numbers, spaces and _ . ( ) -"
                }

                div(className = "cs-setting cs-auto-sync") {
                    div(className = "cs-setting-text") {
                        tooltip(content = {
                            div { +"When you join SkyBlock: loads your cloud save if it is newer, otherwise uploads your changes." }
                            div(className = "cs-tip-line") { +"Every 30 minutes, when you leave a server and when you close the game: uploads your changes." }
                            div(className = "cs-tip-line") { +"If your local data and the cloud both changed, Auto Merge combines them or SBO asks you." }
                        }) {
                            span(className = "cs-setting-title") {
                                +"Auto Sync"
                                img("sbo:ui/partyfinder/info.svg", className = "cs-info-icon")
                            }
                        }
                        div(className = "cs-hint") { +"Saves and loads for you." }
                    }
                    switch(checked = CloudSync.autoSync, onChange = { CloudSync.autoSync = it.checked })
                }

                div(className = "cs-setting cs-key") {
                    tooltip(content = {
                        div { +"Signs your cloud save. If it gets changed or damaged, SBO notices and does not load it." }
                        div(className = "cs-tip-line") { +"Optional: only set one if you really want your cloud save signed. Without a key, Cloud Sync works just the same." }
                        div(className = "cs-tip-line") { +"Only PCs or instances with the same key can load it." }
                        div(className = "cs-tip-line") { +"If you forget it, your cloud save cannot be loaded anymore and SBO cannot reset the key. You can only set a new key and upload again, which overwrites your old cloud save with the current data from this PC." }
                    }) {
                        span(className = "cs-setting-title") {
                            +"Sign Key"
                            img("sbo:ui/partyfinder/info.svg", className = "cs-info-icon")
                        }
                    }
                    div(className = "cs-key-row") {
                        input(
                            className = "cs-key-input",
                            type = if (showKey) "text" else "password",
                            value = signKey,
                            placeholder = if (CloudSyncKeys.hasKey()) "Set, type it again to see it" else "Optional, pick one you can remember",
                            maxLength = 64,
                            onInput = { signKey = it.value }
                        )
                        button(title = if (showKey) "Hides the sign key" else "Shows the sign key", onClick = { showKey = !showKey }) { +if (showKey) "Hide" else "Show" }
                        button(
                            disabled = busy != null,
                            title = if (signKey.isBlank()) "Removes the sign key from this PC" else "Saves the sign key on this PC",
                            onClick = { CloudSync.saveSignKey(signKey) }
                        ) { +"Save" }
                    }
                    div(className = "cs-hint") { +"Use the same key on every PC or instance and remember it." }
                }

                details("How it works", className = "cs-info") {
                    // When Auto Sync runs is in its tooltip
                    infoLine("• Auto Sync off: only Upload and Download")
                    infoLine("• Saved: settings, trackers, drop counters, achievements, past Diana events, party finder, overlays, sounds, own themes")
                    infoLine("• Trackers, drop counters and past events are kept per SkyBlock profile")
                    infoLine("• Not saved: SBO key and sign key")
                }
            }
        }

        modal(open = confirmDelete, onClose = { confirmDelete = false }, className = "cs-modal") {
            div(className = "cs-modal-title") { +"Delete your cloud save?" }
            div(className = "cs-modal-text") { +"Your local data stays." }
            div(className = "cs-buttons cs-modal-buttons") {
                button(onClick = { confirmDelete = false }) { +"Cancel" }
                button(className = "cs-danger-filled", onClick = {
                    confirmDelete = false
                    CloudSync.delete()
                }) { +"Delete" }
            }
        }
    }

    private data class CompareProps(val size: WindowSize, val onBack: () -> Unit)

    private val ComparePage = component<CompareProps>("CloudSyncCompare") { (size, onBack) ->
        var result by useState<CompareResult?>(null)
        var choices by useState(emptyMap<String, CloudSide>())
        var autoMerge by useState(CloudSync.autoMerge)

        // Without Auto Merge every difference is shown, so switching it compares again. The old result stays until then.
        useEffect(autoMerge) {
            CloudSync.compare(autoMerge) {
                if (CloudSync.autoMerge != autoMerge) return@compare
                result = it
                if (it is CompareResult.Ready) choices = CloudDiff.suggested(it.comparison.areas)
            }
        }

        fun side(id: String): CloudSide = choices[id] ?: CloudSide.PC
        fun pick(id: String, side: CloudSide) {
            choices += id to side
        }

        div(className = "cs-window cs-wide") {
            windowHeader("Compare", size, onBack, showProfile = true)
            when (val r = result) {
                null -> div(className = "cs-body cs-center") { +"Loading your cloud save..." }
                is CompareResult.Failed -> div(className = "cs-body cs-center") {
                    div(className = "cs-error") { +r.message }
                }
                is CompareResult.Ready -> {
                    val areas = r.comparison.areas
                    val decided = r.comparison.auto.size
                    val count = areas.sumOf { it.fields.size }
                    val decidedText = "$decided ${if (decided == 1) "difference was" else "differences were"} decided automatically."
                    scroll(className = "cs-body weaveui-autohide") {
                        div(className = "cs-setting cs-auto-merge") {
                            div(className = "cs-setting-text") {
                                tooltip(content = {
                                    div { +"When your local data and your cloud save both changed, SBO combines them on its own instead of asking." }
                                    div(className = "cs-tip-line") { +"Changes made on only one side are kept, also a tracker you reset. Drops and mobs counted on both PCs are added up, each one counted once. If both changed the same setting, the one changed last wins." }
                                    div(className = "cs-tip-line") { +"If SBO cannot decide something, it asks you here like before. A backup is made first." }
                                    div(className = "cs-tip-line") { +"Saved in your cloud save, so your other PCs use it too after their next sync." }
                                }) {
                                    span(className = "cs-setting-title") {
                                        +"Auto Merge"
                                        img("sbo:ui/partyfinder/info.svg", className = "cs-info-icon")
                                    }
                                }
                                div(className = "cs-hint") { +"Combines both sides for you when SBO can decide." }
                            }
                            switch(checked = autoMerge, onChange = {
                                autoMerge = it.checked
                                CloudSync.autoMerge = it.checked
                            })
                        }
                        if (areas.isEmpty() && decided == 0) {
                            div(className = "cs-center") { +"No differences. Your local data and your cloud save are the same." }
                        } else if (areas.isEmpty()) {
                            div(className = "cs-center") { +"Nothing to pick. $decidedText" }
                        } else {
                            div(className = "cs-compare-head") {
                                span(className = "cs-count") { +"$count ${if (count == 1) "difference" else "differences"}" }
                            }
                            if (decided > 0) div(className = "cs-hint cs-filled") { +decidedText }
                            if (r.unsigned) div(className = "cs-warning") {
                                +"This cloud save has no sign key, so SBO cannot check that it really comes from you."
                            }
                            areas.forEach { area -> areaBlock(area, ::side, ::pick, showAuto = !r.comparison.autoDecided) }
                        }
                    }
                    if (areas.isNotEmpty() || decided > 0) {
                        div(className = "cs-footer") {
                            if (areas.isNotEmpty()) {
                                button(title = "Picks the newer side wherever SBO can tell, local everywhere else", onClick = { choices = CloudDiff.suggested(areas) }) { +"Use newer" }
                                button(title = "Keep all your local data", onClick = { choices = emptyMap() }) { +"All local" }
                                button(title = "Take everything from the cloud save", onClick = { choices = allIds(areas).associateWith { CloudSide.CLOUD } }) { +"All from Cloud" }
                            }
                            div(className = "cs-spacer")
                            button(
                                className = "cs-primary",
                                disabled = CloudSync.busy != null,
                                title = "Uses your picks on this PC and uploads them as your cloud save. A backup is made first.",
                                onClick = {
                                    CloudSync.merge(r, choices)
                                    onBack()
                                }
                            ) { +"Save choice" }
                        }
                    }
                }
            }
        }
    }

    private data class BackupsProps(val size: WindowSize, val onBack: () -> Unit)

    private val BackupsPage = component<BackupsProps>("CloudSyncBackups") { (size, onBack) ->
        val toast = useToast()
        var backups by useState(Backups.list())
        var confirm by useState<Backups.Backup?>(null)

        // Loading one adds a new backup in the background
        useInterval(2000) { backups = Backups.list() }

        div(className = "cs-window cs-wide") {
            windowHeader("Backups", size, onBack)
            scroll(className = "cs-body weaveui-autohide") {
                div(className = "cs-hint cs-backups-hint") {
                    +"SBO makes a backup every time you close the game. The newest 10 are kept."
                }
                if (backups.isEmpty()) div(className = "cs-center cs-empty") { +"No backups yet. SBO makes one when you close the game." }
                backups.forEach { backup ->
                    div(className = "cs-backup", key = backup.file.name) {
                        div(className = "cs-backup-text") {
                            div(className = "cs-backup-date") { +DATE_FORMAT.format(Instant.ofEpochMilli(backup.createdAt)) }
                            div(className = "cs-hint") { +"${ago(backup.createdAt)} · ${(backup.size + 1023) / 1024} KB" }
                        }
                        button(title = "Puts your SBO data back to this backup", onClick = { confirm = backup }) { +"Load" }
                    }
                }
            }
        }

        modal(open = confirm != null, onClose = { confirm = null }, className = "cs-modal") {
            val backup = confirm ?: return@modal
            div(className = "cs-modal-title") { +"Load this backup?" }
            div(className = "cs-modal-text") {
                +"Your SBO data goes back to ${DATE_FORMAT.format(Instant.ofEpochMilli(backup.createdAt))}. Your current data is backed up first."
            }
            div(className = "cs-buttons cs-modal-buttons") {
                button(onClick = { confirm = null }) { +"Cancel" }
                button(className = "cs-primary", onClick = {
                    confirm = null
                    runCatching { Backups.load(backup) }
                        .onSuccess { toast.success("Backup from ${DATE_FORMAT.format(Instant.ofEpochMilli(backup.createdAt))} loaded.", title = "Backups") }
                        .onFailure { toast.error("Could not load the backup: ${it.message}", title = "Backups", durationMs = 6000) }
                }) { +"Load backup" }
            }
        }
    }

    // "5 min ago", "3 h ago", "2 days ago"
    private fun ago(time: Long): String {
        val minutes = Duration.ofMillis(TimeUtil.currentTimeMillis() - time).toMinutes()
        return when {
            minutes < 1 -> "just now"
            minutes < 60 -> "$minutes min ago"
            minutes < 48 * 60 -> "${minutes / 60} h ago"
            else -> "${minutes / (24 * 60)} days ago"
        }
    }

    private fun allIds(areas: List<CloudArea>): List<String> =
        areas.flatMap { area -> if (area.perField) area.fields.map { it.id } else listOf(area.id) }

    /** "Local newer", "Cloud newer", "Both changed", empty if SBO cannot tell. */
    private fun newerText(newer: CloudSide?, bothChanged: Boolean): String = when {
        bothChanged -> "Both changed"
        newer == CloudSide.PC -> "Local newer"
        newer == CloudSide.CLOUD -> "Cloud newer"
        else -> ""
    }

    private fun NodeBuilder.newerTag(newer: CloudSide?, bothChanged: Boolean) {
        val text = newerText(newer, bothChanged)
        val hint = when {
            bothChanged -> "Changed locally and in the cloud since the last sync"
            text.isEmpty() -> null
            else -> "Changed there since the last sync, or looks newer"
        }
        span(className = classNames("cs-tag", "cs-tag-both" to bothChanged), title = hint) { +text }
    }

    /** showAuto: compared without Auto Merge, so each difference also says what Auto Merge would pick. */
    private fun NodeBuilder.areaBlock(area: CloudArea, side: (String) -> CloudSide, pick: (String, CloudSide) -> Unit, showAuto: Boolean) {
        val total = area.fields.size
        val fromCloud = if (area.perField) area.fields.count { side(it.id) == CloudSide.CLOUD } else if (side(area.id) == CloudSide.CLOUD) total else 0
        fun sideName(side: CloudSide) = if (side == CloudSide.PC) "Local" else "Cloud"
        // The Diana data of the cloud is the one of the profile the player is on, see CloudProfiles
        val profile = ProfileData.current.takeIf { it != ProfileData.UNASSIGNED }?.let(DataManager::profileName)
        val cloudHead = if (profile != null && area.files.any(ProfileData::isProfileFile)) "Cloud ($profile)" else "Cloud"
        details(
            summary = {
                span(className = "cs-area-title") { +area.label }
                span(className = "cs-area-count") { +"$total" }
                if (!area.perField) newerTag(area.newer, area.bothChanged)
                div(className = "cs-spacer")
                if (fromCloud > 0) span(className = "cs-area-cloud") { +if (area.perField) "$fromCloud from cloud" else "from cloud" }
            },
            className = classNames("cs-area", "cs-perfield" to area.perField, "cs-with-auto" to (showAuto && !area.perField)),
            key = area.id
        ) {
            if (!area.perField) {
                div(className = "cs-field cs-whole") {
                    span(className = "cs-field-label") {
                        +"Keep"
                        if (showAuto) span(className = "cs-auto", title = "What Auto Merge would pick") {
                            // Here the player only picks the whole side, so a value Auto Merge cannot decide is this choice
                            val asks = area.fields.any { it.auto == CloudDiff.AUTO_ASKS }
                            +"  Auto Merge: ${if (asks) "asks you" else area.autoSide?.let { "keeps ${sideName(it)}" } ?: "value by value"}"
                        }
                    }
                    segmented(value = side(area.id).name, onChange = { pick(area.id, CloudSide.valueOf(it)) }, className = "cs-pick") {
                        option(CloudSide.PC.name, "Local")
                        option(CloudSide.CLOUD.name, "Cloud")
                    }
                }
                div(className = "cs-field cs-columns") {
                    span { +"Differences" }
                    span { +"Local" }
                    span(title = if (cloudHead != "Cloud") "Your cloud save's Diana data of the profile you are on" else null) { +cloudHead }
                    if (showAuto) span { +"Auto Merge" }
                }
            } else {
                div(className = "cs-field cs-columns") {
                    span { +"Differences" }
                    div(className = "cs-pick-head") {
                        span { +"Local" }
                        span(title = if (cloudHead != "Cloud") "Your cloud save's Diana data of the profile you are on" else null) { +cloudHead }
                    }
                }
            }
            var group: String? = null
            area.shown.forEach { field ->
                if (field.group != null && field.group != group) {
                    group = field.group
                    div(className = "cs-subhead", key = "group:${field.group}") { +field.group }
                }
                div(className = "cs-field", key = field.id) {
                    // Newer and Auto Merge go under the name, so the name keeps the whole width
                    div(className = "cs-field-text") {
                        span(className = "cs-field-label", title = field.label) { +field.label }
                        val auto = field.auto?.takeIf { area.perField && showAuto }
                        if (area.perField && (newerText(field.newer, field.bothChanged).isNotEmpty() || auto != null)) div(className = "cs-field-sub") {
                            newerTag(field.newer, field.bothChanged)
                            if (auto != null) span(className = "cs-auto", title = "What Auto Merge would pick") { +"Auto Merge: $auto" }
                        }
                    }
                    if (area.perField) {
                        segmented(value = side(field.id).name, onChange = { pick(field.id, CloudSide.valueOf(it)) }, className = "cs-pick") {
                            option(CloudSide.PC.name, field.pc ?: "(not set)", title = "Local")
                            option(CloudSide.CLOUD.name, field.cloud ?: "(not set)", title = "Cloud")
                        }
                    } else {
                        span(className = "cs-value", title = "Local") { +(field.pc ?: "(not set)") }
                        span(className = "cs-value", title = "Cloud") { +(field.cloud ?: "(not set)") }
                        if (showAuto) span(className = "cs-value cs-auto", title = "What Auto Merge would pick") {
                            val auto = if (field.auto == CloudDiff.AUTO_ASKS) "—" else field.auto.orEmpty()
                            +auto
                        }
                    }
                }
            }
            if (area.hidden > 0) div(className = "cs-hint cs-more") { +"and ${area.hidden} more" }
        }
    }

    private fun NodeBuilder.windowHeader(
        title: String,
        size: WindowSize,
        onBack: (() -> Unit)? = null,
        onBackups: (() -> Unit)? = null,
        showProfile: Boolean = false,
    ) {
        // The Diana data is compared and synced for the profile the player is on, see CloudProfiles
        val profile = if (showProfile) ProfileData.current.takeIf { it != ProfileData.UNASSIGNED }?.let(DataManager::profileName) else null
        header(className = classNames("cs-header", "cs-header-joined" to (profile != null))) {
            if (onBack != null) button(className = "cs-icon", title = "Back", onClick = { onBack() }) { +"←" }
            span(className = "cs-title") { +title }
            div(className = "cs-spacer")
            if (onBackups != null) button(className = "cs-header-button", title = "Load one of the backups SBO made on this PC", onClick = { onBackups() }) { +"Backups" }
            if (onBackups != null) button(className = "cs-header-button", title = "Reset your local data, your cloud save or both", onClick = { ResetDataGui.open() }) { +"Reset" }
            select(value = UiScale.id(size.scale), onChange = { e -> size.onChange(UiScale.parse(e.value)) }, className = "cs-size") {
                UiScale.OWN_CHOICES.forEach { scale ->
                    val title = when (scale) {
                        null -> "Uses the size from the SBO settings"
                        UiScale.AUTO -> "Uses your Minecraft GUI scale"
                        else -> null
                    }
                    option(UiScale.id(scale), UiScale.label(scale), title = title)
                }
            }
            closeButton("cs-close") { WeaveUI.close() }
        }
        // A row of its own, so long profile names never push the header buttons out
        if (profile != null) div(className = "cs-profile", title = "Your Diana trackers are synced for this SkyBlock profile") {
            span { +"Playing on " }
            span(className = "cs-profile-name") { +profile }
        }
    }

    private fun NodeBuilder.statusCard(status: CloudSync.Status?, busy: String?, refreshWait: Long, nextUpload: Long?, refreshing: Boolean, onRefresh: () -> Unit) {
        val (tone, text) = when (status?.state) {
            null -> "idle" to "Checking..."
            SyncState.NO_SAVE -> "warn" to "No cloud save yet. Click Upload."
            SyncState.NOT_USED_HERE -> "warn" to "Not loaded on this PC yet. Click Download."
            SyncState.BOTH_CHANGED -> "bad" to "Local data and cloud both changed. Click Compare."
            SyncState.CLOUD_NEWER -> "warn" to "The cloud is newer. Click Download."
            SyncState.PC_CHANGED -> "warn" to "Your local data has new changes. Click Upload."
            SyncState.SAME -> "ok" to "Everything is up to date."
            SyncState.ERROR -> if (status.notSupporter) "warn" to "Only for SBO supporters"
                else "bad" to (status.error?.replaceFirstChar(Char::uppercaseChar) ?: "Something went wrong.")
        }
        div(className = classNames("cs-status", tone)) {
            div(className = "cs-dot")
            div(className = "cs-status-text") {
                div(className = "cs-status-title") { +(busy ?: text) }
                // The next periodic auto upload. Auto Sync also uploads when the player leaves a server or closes the game.
                val next = nextUpload?.let { ms -> if (ms < 60_000) "next in under a minute" else "next in ${(ms + 59_999) / 60_000} min" }
                if (status != null && status.updatedAt > 0) {
                    div(className = "cs-hint") {
                        +"Last upload: ${DATE_FORMAT.format(Instant.ofEpochMilli(status.updatedAt))}${next?.let { ", $it" }.orEmpty()}"
                    }
                } else if (next != null) div(className = "cs-hint") { +"Auto upload $next" }
            }
            button(
                className = "cs-icon cs-refresh",
                disabled = refreshing || refreshWait > 0,
                title = if (refreshWait > 0) "Check again in ${(refreshWait + 999) / 1000} s" else "Checks your cloud save again, e.g. after you uploaded on another PC",
                onClick = { onRefresh() }
            ) { img("sbo:ui/cloud/refresh.svg", className = "cs-refresh-icon") }
        }
    }

    private fun NodeBuilder.supporterInfo() {
        div(className = "cs-steps") {
            div(className = "cs-steps-title") { +"Cloud Sync is for supporters" }
            infoLine("Cloud Sync keeps a copy of your SBO settings and trackers on our server, so you can use them on every PC. " +
                "Storing and syncing this for every player needs a lot of server power. Donations from our supporters pay for the server " +
                "and help us make it better, so Cloud Sync is only for supporters.")
            infoLine("To become a supporter, support SBO on Patreon or Ko-fi, or boost the SBO Discord.")
            div(className = "cs-buttons cs-support") {
                button(className = "cs-primary", title = "Opens Patreon in your browser", onClick = { SBO.openInBrowser(PATREON_URL) }) { +"Patreon" }
                button(title = "Opens Ko-fi in your browser", onClick = { SBO.openInBrowser(KOFI_URL) }) { +"Ko-fi" }
            }
        }
    }

    private fun NodeBuilder.setupSteps() {
        div(className = "cs-steps") {
            div(className = "cs-steps-title") { +"Already a supporter? Check these:" }
            infoLine("1. Your Minecraft account is linked to your Discord account: type /link followed by your Minecraft name on the SBO Discord.")
            infoLine("2. Use the Discord account that has the supporter role or boosts the server.")
            infoLine("3. Open this window again with /sbocloud. New supporter roles can take a few minutes.")
        }
    }


    private fun NodeBuilder.infoLine(text: String) {
        div(className = "cs-info-line") { +text }
    }
}
