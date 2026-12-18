package net.sbo.mod.utils.obs

import com.google.gson.JsonObject
import net.minecraft.network.chat.Component
import net.sbo.mod.SBO
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.achievements.Achievement
import net.sbo.mod.guis.PasswordGui
import net.sbo.mod.openPath
import net.sbo.mod.settings.categories.Drops
import net.sbo.mod.utils.SboTimerManager
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.clips.AchievementClipRule
import net.sbo.mod.utils.clips.ClipMoment
import net.sbo.mod.utils.clips.ClipPart
import net.sbo.mod.utils.data.LocalStore
import net.sbo.mod.utils.events.ClickActionManager
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.events.impl.game.DisconnectEvent
import net.sbo.mod.utils.obs.ObsWebSocket.ObsException
import net.sbo.mod.utils.obs.ObsWebSocket.Reason
import net.sbo.mod.utils.time.TimeUtil
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private val CLIP_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm-ss")
private val COLOR_CODE = Regex("§.")
private val NOT_IN_FILE_NAMES = Regex("""[\\/:*?"<>|\p{Cntrl}]""")

/** The file name of a clip of [what] without the extension: no color codes or characters a file name can't have. */
internal fun clipName(what: String, time: LocalDateTime): String {
    val clean = what.replace(COLOR_CODE, "").replace(NOT_IN_FILE_NAMES, "").trim().ifEmpty { "Clip" }
    return "$clean ${CLIP_TIME.format(time)}"
}

/**
 * Whether a replay buffer that has recorded [runningForMillis] is still the one SBO started [sinceStartMillis] ago. Its
 * frame count runs a little behind the clock (start up, skipped frames), but one started again later is far behind.
 */
internal fun sameReplayBufferRun(runningForMillis: Long, sinceStartMillis: Long): Boolean =
    runningForMillis >= sinceStartMillis - maxOf(60_000L, sinceStartMillis / 10)

/**
 * Saves the OBS replay buffer on Diana drops and achievements (like the Medal clips), and can run it while the Diana
 * tracker runs. The password is kept in <game dir>/.sbo/obs.json, out of the settings that are shared and synced.
 */
@SboModule
object ObsReplayBuffer {
    private const val PASSWORD_KEY = "password"
    private val store = LocalStore("obs.json")

    private const val CLIP_WAIT_MS = 15_000L
    private const val CLIP_SETTLE_MS = 2_000L
    private const val START_RETRY_MS = 30_000L

    private const val START_BUTTON = "§b[Start it now]"
    private const val START_HOVER = "Starts the replay buffer in OBS"

    // One thread: requests go out in order, and a save waits there for its delay
    private val executor = Executors.newSingleThreadScheduledExecutor { Thread(it, "SBO OBS").apply { isDaemon = true } }

    private val moment = ClipMoment<ClipPart>()

    // SBO handled this run of the Diana tracker: started the replay buffer, or found it already running
    private var following = false
    // Only on the OBS thread
    private var startedBySbo: Started? = null
    private var lastTrackerRunAt = 0L
    private var retryStartAt = 0L
    private var startFailureShown = false

    private class Started(val address: String, val atMillis: Long)

    fun init() {
        Register.command("sbotestobsclip", "sboobstest") { test() }
        Register.command("sboobspassword") { args ->
            // Minecraft saved the command in command_history.txt already, so it is not used
            if (args.isNotEmpty()) Chat.chat("§6[SBO] §cNot saved: type the password in the window. Commands stay in Minecraft's command history.")
            mc.schedule(::askPassword)
        }
        Register.onTick(20) { followTracker() }
    }

    fun onDrop(drop: Drops.MedalDrop, part: ClipPart) {
        if (Drops.obsEnabled && drop in Drops.obsClips) save(part)
    }

    fun onAchievement(achievement: Achievement) {
        if (!Drops.obsEnabled || !Drops.obsAchievementClips || !SboTimerManager.timerMayor.isRunning()) return
        if (AchievementClipRule.clips(achievement)) save(ClipPart.achievement(achievement.name))
    }

    // [Start it now] after /sbotestobsclip: the player's replay buffer, so Run With Diana Tracker doesn't stop it
    private fun startByPlayer() {
        try {
            ObsWebSocket.session(Drops.obsAddress.trim(), store[PASSWORD_KEY]) { session ->
                val started = session.request("StartReplayBuffer")
                if (started.ok || started.code == ObsWebSocket.OUTPUT_RUNNING) {
                    startedBySbo = null
                    Chat.chat("§6[SBO] §aThe OBS replay buffer runs.")
                } else failed("start", started, true)
            }
        } catch (e: ObsException) {
            report(e, true)
        } catch (e: Exception) {
            SBO.logger.warn("OBS replay buffer start failed", e)
        }
    }

    private fun save(part: ClipPart) {
        if (!moment.add(part, TimeUnit.SECONDS.toMillis(Drops.obsSaveDelaySeconds.toLong()))) return
        moment.takeWhenClosed(executor) { runSave(ClipPart.title(it.items), fromTest = false) }
    }

    private fun test() {
        if (!Drops.obsEnabled) return Chat.chat("§6[SBO] §cThe OBS Replay Buffer is disabled. Enable it in /sbo > Drops before testing.")
        executor.execute { runSave("Test", fromTest = true) }
    }

    private fun runSave(what: String, fromTest: Boolean) {
        val address = Drops.obsAddress.trim()
        val local = ObsClipGuard.isLocal(address)
        if (Drops.obsChatControls && !local && fromTest) Chat.chat("§6[SBO] §eClip Controls in Chat only work with OBS on this PC (ws://localhost).")
        val controls = Drops.obsChatControls && local
        try {
            val events = if (controls) ObsWebSocket.OUTPUT_EVENTS else 0
            ObsWebSocket.session(address, store[PASSWORD_KEY], events) { session -> saveIn(session, address, what, controls, fromTest) }
        } catch (e: ObsException) {
            report(e, fromTest)
        } catch (e: Exception) {
            SBO.logger.warn("OBS replay buffer save failed", e)
        }
    }

    private fun saveIn(session: ObsWebSocket.Session, address: String, what: String, controls: Boolean, fromTest: Boolean) {
        val status = session.request("GetReplayBufferStatus")
        if (status.replayBufferOff) return failed("save", status, fromTest)
        if (status.data?.get("outputActive")?.asBoolean == false) {
            stoppedAt(address)
            return notRunning(what, fromTest)
        }
        val saved = session.request("SaveReplayBuffer")
        when {
            saved.code == ObsWebSocket.OUTPUT_NOT_RUNNING -> notRunning(what, fromTest)
            !saved.ok -> failed("save", saved, fromTest)
            controls -> withControls(session, what, fromTest)
            fromTest -> Chat.chat("§6[SBO] §aOBS saved the replay buffer.")
        }
    }

    private fun withControls(session: ObsWebSocket.Session, what: String, fromTest: Boolean) {
        val new = ObsClipGuard.newClip(session, CLIP_WAIT_MS, CLIP_SETTLE_MS)
        val clip = new.path
        val problem = new.problem ?: clip?.let { ObsClipGuard.problem(it, session.request("GetRecordDirectory").string("recordDirectory")) }
        if (clip == null || problem != null) {
            SBO.logger.warn("Clip Controls in Chat left the clip alone: $problem")
            if (fromTest) Chat.chat("§6[SBO] §aOBS saved the replay buffer. §eNo clip controls: $problem.")
            else Chat.chat("§6[SBO] §aClipped $what.")
            return
        }
        val renamed = rename(clip, what)
        val fingerprint = ObsClipGuard.fingerprint(renamed)
        if (fingerprint == null) Chat.chat("§6[SBO] §aClipped $what.") else announce(what, renamed, fingerprint)
    }

    private fun notRunning(what: String, fromTest: Boolean) {
        val message = "§6[SBO] §cOBS replay buffer is not running, $what was not clipped. Start it in OBS or turn on Run With Diana Tracker."
        if (fromTest) mc.execute {
            val id = ClickActionManager.registerRepeatableAction("sbo-obs-start") { executor.execute(::startByPlayer) }
            Chat.chat(Component.literal("$message "), Chat.textComponent(START_BUTTON, START_HOVER, "/__sbo_run_clickable_action $id"))
        }
        else Chat.chat(message, true)
    }

    // "Replay 2026-12-16 20-12-31.mp4" -> "Daedalus Stick 2026-12-16 20-12-31.mp4"
    private fun rename(clip: Path, what: String): Path {
        val extension = clip.fileName.toString().substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        val name = clipName(what, LocalDateTime.now())
        var target = clip.resolveSibling("$name$extension")
        var n = 2
        while (Files.exists(target)) target = clip.resolveSibling("$name ($n)$extension").also { n++ }
        return runCatching { Files.move(clip, target) }.onFailure { SBO.logger.warn("Could not rename the OBS clip $clip", it) }.getOrDefault(clip)
    }

    private fun announce(what: String, clip: Path, fingerprint: ObsClipGuard.Fingerprint) = mc.execute {
        Chat.chat(
            Component.literal("§6[SBO] §aClipped $what. "),
            action("§b[Open]", "Opens ${clip.fileName}") { openPath(clip) },
            Component.literal(" "),
            action("§b[Folder]", "Opens ${clip.parent}") { clip.parent?.let(::openPath) },
            Component.literal(" "),
            action("§c[Delete]", "Deletes $clip for good, asks first") { confirmDelete(clip, fingerprint) },
        )
    }

    // Minecraft runs AWT headless, so there is no recycle bin: ask once more before the clip is gone for good
    private fun confirmDelete(clip: Path, fingerprint: ObsClipGuard.Fingerprint) {
        if (!stillTheClip(clip, fingerprint)) return
        val id = ClickActionManager.registerAction { delete(clip, fingerprint) }
        Chat.chat(
            Component.literal("§6[SBO] §eDelete §f$clip§e? It does not go to the recycle bin, it is gone for good. "),
            Chat.textComponent("§c[Yes, delete it]", "Deletes $clip, this can't be undone", "/__sbo_run_clickable_action $id"),
        )
    }

    private fun stillTheClip(clip: Path, fingerprint: ObsClipGuard.Fingerprint): Boolean {
        val now = ObsClipGuard.fingerprint(clip)
        val message = when {
            now == null -> "§6[SBO] §c${clip.fileName} is already gone."
            now != fingerprint || !ObsClipGuard.isVideo(clip) -> "§6[SBO] §c${clip.fileName} changed since SBO clipped it, SBO won't delete it."
            else -> return true
        }
        Chat.chat(message)
        return false
    }

    private fun delete(clip: Path, fingerprint: ObsClipGuard.Fingerprint) {
        if (!stillTheClip(clip, fingerprint)) return
        runCatching { Files.deleteIfExists(clip) }
            .onSuccess { deleted -> Chat.chat(if (deleted) "§6[SBO] §aDeleted ${clip.fileName}." else "§6[SBO] §c${clip.fileName} is already gone.") }
            .onFailure {
                SBO.logger.warn("Could not delete the OBS clip $clip", it)
                Chat.chat("§6[SBO] §cCould not delete ${clip.fileName}: ${it.message}")
            }
    }

    // Only on the game thread, ClickActionManager isn't thread safe
    private fun action(text: String, hover: String, onClick: () -> Unit): Component {
        val id = ClickActionManager.registerRepeatableAction(onClick)
        return Chat.textComponent(text, hover, "/__sbo_run_clickable_action $id")
    }

    private fun followTracker() {
        val now = TimeUtil.currentTimeMillis()
        val running = SboTimerManager.timerMayor.isRunning()
        if (running) lastTrackerRunAt = now
        val follow = Drops.obsEnabled && Drops.obsFollowTracker
        if (!follow) startFailureShown = false
        if (follow && running && !following && now >= retryStartAt) {
            following = true
            val quiet = startFailureShown
            executor.execute {
                val started = start(quiet)
                mc.execute { onStartResult(started) }
            }
        } else if (following && (!follow || now - lastTrackerRunAt > TimeUnit.MINUTES.toMillis(Drops.obsStopAfterMinutes.toLong()))) {
            following = false
            executor.execute(::stop)
        }
    }

    // Tried again later: OBS may open after the tracker started
    private fun onStartResult(started: Boolean) {
        startFailureShown = !started
        if (started) return
        following = false
        retryStartAt = TimeUtil.currentTimeMillis() + START_RETRY_MS
    }

    @SboEvent
    fun onDisconnect(event: DisconnectEvent) {
        startFailureShown = false
        retryStartAt = 0L
        if (!following) return
        following = false
        executor.execute(::stop)
    }

    /** True if the replay buffer runs now. [quiet]: only logs a failure, the player was told about the first one. */
    private fun start(quiet: Boolean): Boolean {
        val address = Drops.obsAddress.trim()
        try {
            return ObsWebSocket.session(address, store[PASSWORD_KEY]) { session ->
                val status = session.request("GetReplayBufferStatus")
                // Started by the player: theirs to stop
                if (status.data?.get("outputActive")?.asBoolean == true) return@session true
                stoppedAt(address)
                val started = session.request("StartReplayBuffer")
                when {
                    started.ok -> startedBySbo = Started(address, TimeUtil.currentTimeMillis())
                    started.code == ObsWebSocket.OUTPUT_RUNNING -> {}
                    quiet -> SBO.logger.warn("OBS could not start the replay buffer: ${started.code} ${started.comment}")
                    else -> failed("start", started, false)
                }
                started.ok || started.code == ObsWebSocket.OUTPUT_RUNNING
            }
        } catch (e: ObsException) {
            if (quiet) SBO.logger.warn("OBS request failed: ${e.reason} ${e.message}") else report(e, false)
        } catch (e: Exception) {
            SBO.logger.warn("OBS replay buffer start failed", e)
        }
        return false
    }

    // The replay buffer at [address] is off, so the one SBO started there is gone: a new one is not SBO's to stop
    private fun stoppedAt(address: String) {
        if (startedBySbo?.address == address) startedBySbo = null
    }

    private fun stop() {
        val started = startedBySbo ?: return
        startedBySbo = null
        val address = Drops.obsAddress.trim()
        if (address != started.address) return SBO.logger.info("OBS address changed since SBO started the replay buffer, left it running")
        try {
            ObsWebSocket.session(address, store[PASSWORD_KEY]) { session ->
                val runningFor = runningForMillis(session)
                if (runningFor == null || !sameReplayBufferRun(runningFor, TimeUtil.currentTimeMillis() - started.atMillis)) {
                    return@session SBO.logger.info("OBS replay buffer was stopped or restarted since SBO started it, left it running")
                }
                val stopped = session.request("StopReplayBuffer")
                if (!stopped.ok && stopped.code != ObsWebSocket.OUTPUT_NOT_RUNNING) failed("stop", stopped, false)
            }
        } catch (e: Exception) {
            SBO.logger.warn("OBS replay buffer stop failed", e)
        }
    }

    private fun runningForMillis(session: ObsWebSocket.Session): Long? {
        val outputs = session.request("GetOutputList").data?.getAsJsonArray("outputs") ?: return null
        val name = outputs.map { it.asJsonObject }.firstOrNull { it.get("outputKind")?.asString == "replay_buffer" }
            ?.get("outputName")?.asString ?: return null
        val status = session.request("GetOutputStatus", JsonObject().apply { addProperty("outputName", name) }).data ?: return null
        if (status.get("outputActive")?.asBoolean != true) return null
        return status.get("outputDuration")?.asLong
    }

    private fun failed(action: String, response: ObsWebSocket.Response, fromTest: Boolean) {
        SBO.logger.warn("OBS could not $action the replay buffer: ${response.code} ${response.comment}")
        val message = if (response.replayBufferOff) "The replay buffer is off in OBS. Turn on Settings > Output > Replay Buffer > Enable Replay Buffer in OBS."
        else "OBS could not $action the replay buffer (${response.comment ?: response.code})."
        Chat.chat("§6[SBO] §c$message", !fromTest)
    }

    private fun report(e: ObsException, fromTest: Boolean) {
        SBO.logger.warn("OBS request failed: ${e.reason} ${e.message}")
        val message = when (e.reason) {
            Reason.BAD_ADDRESS -> "${Drops.obsAddress} is no OBS WebSocket address. Set WebSocket Address in /sbo > Drops to one like ws://localhost:4455."
            Reason.NOT_REACHABLE -> "Could not reach OBS at ${Drops.obsAddress}. Open OBS and turn on Tools > WebSocket Server Settings > Enable WebSocket server."
            Reason.NEEDS_PASSWORD -> "OBS wants a password. In OBS copy it from Tools > WebSocket Server Settings > Show Connect Info, then"
            Reason.WRONG_PASSWORD -> "OBS did not take the password. In OBS copy it again from Tools > WebSocket Server Settings > Show Connect Info, then"
            Reason.TIMEOUT -> "OBS did not answer in time."
        }
        if (e.reason == Reason.NEEDS_PASSWORD || e.reason == Reason.WRONG_PASSWORD) {
            mc.execute {
                val id = ClickActionManager.registerRepeatableAction("sbo-obs-password") { askPassword() }
                Chat.chat(Component.literal("§6[SBO] §c$message "), Chat.textComponent("§b[Set Password]", "Opens a window for the OBS password", "/__sbo_run_clickable_action $id"), dontShowAgain = !fromTest)
            }
        } else {
            Chat.chat("§6[SBO] §c$message", !fromTest)
        }
    }

    fun askPassword() = PasswordGui.open(
        "OBS WebSocket Password",
        "Copy it in OBS from Tools > WebSocket Server Settings > Show Connect Info. Saved on this PC only, an empty one removes it.",
    ) { password ->
        store[PASSWORD_KEY] = password.ifEmpty { null }
        Chat.chat(if (password.isEmpty()) "§6[SBO] §aOBS password removed." else "§6[SBO] §aOBS password saved. Test it with /sbotestobsclip.")
    }
}
