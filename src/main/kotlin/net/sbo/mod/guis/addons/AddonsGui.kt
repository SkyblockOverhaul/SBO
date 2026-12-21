package net.sbo.mod.guis.addons

import net.sbo.mod.SBO
import net.sbo.mod.SBO.mc
import net.sbo.mod.guis.HubGui
import net.sbo.mod.guis.ScreenBack
import net.sbo.mod.guis.look.SboLook
import net.sbo.mod.guis.look.closeButton
import net.sbo.mod.guis.look.useFitScale
import net.sbo.mod.guis.look.useSboScale
import net.sbo.mod.guis.look.useSboTheme
import net.sbo.mod.openPath
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.classNames
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.header
import net.sbo.weaveui.core.dsl.img
import net.sbo.weaveui.core.dsl.modal
import net.sbo.weaveui.core.dsl.scroll
import net.sbo.weaveui.core.dsl.span
import net.sbo.weaveui.core.dsl.useToast
import net.sbo.weaveui.fabric.WeaveUI
import kotlin.math.roundToInt

/**
 * In-game browser and one-click installer for official standalone SBO addons.
 * Marks addons as seen on open so the Hub indicator stops pulsing until a new addon ships.
 */
@SboModule
object AddonsGui {
    private val STYLES = listOf("sbo:ui/addons/addons.css", SboLook.STYLE)

    fun init() {
        AddonInstaller.cleanupPendingJars()
        Register.command("sboaddons") { mc.schedule { open() } }
    }

    /** Opens the addons window on the client thread. */
    fun open() {
        AddonCatalog.markAllSeen()
        ScreenBack.open { WeaveUI.open(App, STYLES, title = "SBO Addons") }
    }

    private val App = component("SboAddons") {
        val toast = useToast()
        val forceUpdate = useForceUpdate()
        var confirmRemove by useState<AddonSpec?>(null)

        useEffect {
            AddonCatalog.markAllSeen()
            AddonInstaller.refreshAll()
            val removeListener = AddonInstaller.addListener { mc.execute { forceUpdate() } }
            onCleanup { removeListener() }
        }

        useSboScale()
        useSboTheme("addons")
        val fit = useFitScale("addons")

        val installedCount = AddonInstaller.installedCount()
        val totalCount = AddonCatalog.OFFICIAL.size
        val restartNeeded = AddonInstaller.hasPendingRestart()

        div(className = "addons-window", ref = fit.ref, style = fit.style) {
            header(className = "addons-header") {
                button(className = "addons-back", title = "Back to SBO Hub", onClick = { mc.schedule { HubGui.open() } }) { +"←" }
                img("sbo:ui/addons/addons.svg", className = "addons-brand-icon", alt = "Addons")
                div(className = "addons-title-group") {
                    span(className = "addons-title") { +"SBO Addons" }
                    span(className = "addons-subtitle") { +"Optional standalone mods for Minecraft ${SBO.mcVersion}" }
                }
                div(className = "addons-spacer")
                span(className = "addons-count") { +"$installedCount / $totalCount installed" }
                button(className = "addons-header-btn", title = "Open your Minecraft mods folder", onClick = { openPath(AddonInstaller.modsDir) }) { +"Mods folder" }
                button(className = "addons-icon-btn", title = "Check Modrinth for addon releases and updates", onClick = { AddonInstaller.refreshAll(force = true) }) {
                    img("sbo:ui/cloud/refresh.svg", className = "addons-refresh-icon", alt = "Refresh")
                }
                closeButton { WeaveUI.close() }
            }

            if (restartNeeded) {
                div(className = "addons-banner") {
                    div(className = "addons-banner-dot")
                    span { +"Changes saved to mods/. Restart Minecraft to load or unload updated addons." }
                }
            }

            scroll(className = "addons-body weaveui-autohide") {
                div(className = "addons-list") {
                    for (spec in AddonCatalog.OFFICIAL) {
                        val state = AddonInstaller.stateOf(spec)
                        addonCard(
                            spec = spec,
                            state = state,
                            onInstall = {
                                AddonInstaller.install(spec) { ok, msg ->
                                    mc.execute {
                                        if (ok) toast.success(msg, title = spec.name, durationMs = 5000)
                                        else toast.error(msg, title = spec.name, durationMs = 6000)
                                    }
                                }
                            },
                            onRemove = { confirmRemove = spec },
                        )
                    }
                }
            }

            div(className = "addons-footer") {
                span { +"Downloaded from Modrinth with SHA-512 verification. Nothing installs without your click." }
                span { +"/sboaddons" }
            }

            modal(open = confirmRemove != null, onClose = { confirmRemove = null }, className = "addons-modal") {
                val spec = confirmRemove ?: return@modal
                div(className = "addons-modal-title") { +"Remove ${spec.name}?" }
                div(className = "addons-modal-text") {
                    +"Removes the ${spec.name} JAR from your mods folder. Your SBO settings and layouts stay untouched."
                }
                div(className = "addons-modal-buttons") {
                    button(className = "addon-btn", onClick = { confirmRemove = null }) { +"Cancel" }
                    button(className = "addon-btn addon-btn-danger", onClick = {
                        confirmRemove = null
                        AddonInstaller.remove(spec) { ok, msg ->
                            mc.execute {
                                if (ok) toast.success(msg, title = spec.name, durationMs = 5000)
                                else {
                                    toast.warning(msg, title = spec.name, durationMs = 7000)
                                    openPath(AddonInstaller.modsDir)
                                }
                            }
                        }
                    }) { +"Remove" }
                }
            }
        }
    }

    private fun NodeBuilder.addonCard(
        spec: AddonSpec,
        state: AddonState,
        onInstall: () -> Unit,
        onRemove: () -> Unit,
    ) {
        val cardClass = classNames(
            "addon-card",
            "addon-card-installed" to (state.installed && !state.updateAvailable),
            "addon-card-update" to state.updateAvailable,
        )
        val (statusClass, statusText) = statusBadge(state)
        div(className = cardClass, key = spec.id) {
            div(className = "addon-top") {
                div(className = "addon-icon-box") {
                    img(spec.icon, className = "addon-icon", alt = spec.name)
                }
                div(className = "addon-head") {
                    div(className = "addon-title-row") {
                        span(className = "addon-name") { +spec.name }
                    }
                    div(className = "addon-tagline") { +spec.tagline }
                }
                span(className = "addon-status $statusClass") { +statusText }
            }

            div(className = "addon-description") { +spec.description }

            div(className = "addon-chips") {
                for (chip in spec.highlights) {
                    span(className = "addon-chip", key = chip) { +chip }
                }
            }

            if (state.downloading) {
                val pct = (state.progress * 100f).roundToInt().coerceIn(0, 100)
                div(className = "addon-progress-wrap") {
                    span(className = "addon-progress-label") { +"Downloading ${state.latest?.fileName.orEmpty()} ($pct%)..." }
                    div(className = "addon-progress-track") {
                        div(className = "addon-progress-fill", style = "width: $pct%;")
                    }
                }
            }

            val error = state.lastError ?: state.remoteError.takeUnless { state.installed }
            if (error != null) div(className = "addon-note") { +error }

            div(className = "addon-actions") {
                primaryAction(spec, state, onInstall)
                button(className = "addon-btn-link", title = "Open ${spec.name} on Modrinth", onClick = { SBO.openInBrowser(spec.modrinthUrl) }) { +"Modrinth" }
                button(className = "addon-btn-link", title = "Open ${spec.name} on GitHub", onClick = { SBO.openInBrowser(spec.githubUrl) }) { +"GitHub" }
                if (state.installed && state.installedJar != null && state.pending != PendingAddonAction.REMOVED) {
                    div(className = "addons-spacer")
                    button(className = "addon-btn addon-btn-danger", disabled = state.downloading, title = "Delete the JAR from mods/", onClick = { onRemove() }) { +"Remove" }
                }
            }
        }
    }

    private fun NodeBuilder.primaryAction(spec: AddonSpec, state: AddonState, onInstall: () -> Unit) {
        when {
            state.downloading -> button(className = "addon-btn addon-btn-primary", disabled = true) { +"Installing..." }
            state.pending == PendingAddonAction.INSTALLED || state.pending == PendingAddonAction.UPDATED -> {
                button(className = "addon-btn", disabled = true, title = "Restart Minecraft to activate ${spec.name}") { +"Restart required" }
            }
            state.updateAvailable && state.latest != null -> {
                button(
                    className = "addon-btn addon-btn-primary",
                    title = "Download ${state.latest.fileName} into mods/",
                    onClick = { onInstall() },
                ) { +"Update to ${state.latest.versionNumber}" }
            }
            state.installed -> {
                val open = spec.openAction
                if (open != null && spec.openLabel != null) {
                    button(className = "addon-btn addon-btn-primary", onClick = { open() }) { +spec.openLabel }
                } else {
                    button(className = "addon-btn", disabled = true) { +"Installed" }
                }
            }
            state.latest != null -> {
                button(
                    className = "addon-btn addon-btn-primary",
                    title = "Download ${state.latest.fileName} from Modrinth into mods/",
                    onClick = { onInstall() },
                ) { +"Install ${state.latest.versionNumber}" }
            }
            state.remoteState == RemoteState.LOADING -> button(className = "addon-btn", disabled = true) { +"Checking Modrinth..." }
            state.remoteState == RemoteState.COMING_SOON -> {
                button(
                    className = "addon-btn",
                    disabled = true,
                    title = "Not published on Modrinth for Minecraft ${SBO.mcVersion} yet. One-click install unlocks automatically once released.",
                ) { +"Coming soon" }
            }
            else -> button(className = "addon-btn", onClick = { AddonInstaller.refreshAll(force = true) }) { +"Retry" }
        }
    }

    private fun statusBadge(state: AddonState): Pair<String, String> = when {
        state.pending == PendingAddonAction.INSTALLED -> "addon-status-restart" to "Restart to enable"
        state.pending == PendingAddonAction.UPDATED -> "addon-status-restart" to "Restart to update"
        state.pending == PendingAddonAction.REMOVED -> "addon-status-restart" to "Restart to remove"
        state.updateAvailable && state.latest != null -> "addon-status-update" to "Update ${state.latest.versionNumber}"
        state.installed -> "addon-status-ok" to "Installed ${state.installedVersion}"
        state.remoteState == RemoteState.READY && state.latest != null -> "addon-status-available" to "v${state.latest.versionNumber}"
        state.remoteState == RemoteState.COMING_SOON -> "" to "Coming soon"
        state.remoteState == RemoteState.ERROR -> "addon-status-error" to "Offline"
        else -> "" to "Checking..."
    }
}
