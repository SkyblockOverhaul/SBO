package net.sbo.mod.utils.data.cloud

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.serialization.json.Json
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.sbo.mod.SBOKotlin
import net.sbo.mod.guis.CloudSyncGui
import net.sbo.mod.guis.ResetDataGui
import net.sbo.mod.guis.look.SboThemes
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.SboKey
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.CloudEnvelope
import net.sbo.mod.utils.data.CloudSlotMeta
import net.sbo.mod.utils.data.CloudSlotResponse
import net.sbo.mod.utils.data.CloudStatusResponse
import net.sbo.mod.utils.data.CloudUploadRequest
import net.sbo.mod.utils.data.CloudUploadResponse
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.ProfileData
import net.sbo.mod.utils.data.SboFolder
import net.sbo.mod.utils.data.configs.sbo.CloudSyncState
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.DisconnectEvent
import net.sbo.mod.utils.events.impl.game.GameCloseEvent
import net.sbo.mod.utils.http.Http.getBoolean
import net.sbo.mod.utils.http.Http.getString
import net.sbo.mod.utils.http.SboApi
import net.sbo.mod.utils.overlay.OverlayManager
import net.sbo.mod.utils.time.TimeUtil
import java.io.File
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import net.sbo.mod.utils.events.annotations.SboModule

@SboModule
object CloudSync {
    /**
     * Two cloud saves for now, on the SBO server they are slots:
     * - sbov2: what this version loads and saves, the Diana data per SkyBlock profile (see ProfileData)
     * - sbo: the same data the way SBO 0.8 and older save it, so they still find it after a downgrade or on another PC.
     *   This version keeps it updated after every upload, but only reads it while there is no sbov2 save yet.
     */
    private const val SLOT = "sbov2"
    private const val OLD_SLOT = "sbo"

    /**
     * From the last status: whether the sbov2 save exists. Until it does, sbo is read and the first upload makes sbov2.
     */
    @Volatile private var newSlotExists: Boolean? = null
    private val readSlot: String get() = if (newSlotExists == false) OLD_SLOT else SLOT

    /** The slot the version on this PC belongs to, null is the old one (state from before sbov2) */
    private fun syncedSlot(): String = state().slot ?: OLD_SLOT

    /** The version of [slot] this PC last synced with, 0 when it never synced with that save. */
    private fun syncedVersion(slot: CloudSlotMeta?): Int = if (slot != null && slot.slot == syncedSlot()) state().version else 0

    /** The save this version uses, or the old one while there is no new one yet. */
    private fun pickSlot(slots: List<CloudSlotMeta>): CloudSlotMeta? {
        val newSlot = slots.find { it.slot == SLOT }
        newSlotExists = newSlot != null
        return newSlot ?: slots.find { it.slot == OLD_SLOT }
    }
    private const val COMMAND = "sbocloud"
    private const val TITLE = "Cloud Sync"
    private const val OPEN_HINT = "Type /$COMMAND to choose."

    private const val SBO_DATA_FILE = "SboData.json"

    /**
     * Each PC keeps its own: sign key and sync state, the SkyBlock profile its Diana data is loaded for, the profile
     * names, the answers about the Diana data from before the profiles (DataManager.askAboutOldData) and where the
     * chains went on (ExpiredChains)
     */
    private val LOCAL_ONLY = listOf("sboKey", "cloudSync", "lastProfileId", "oldDataQuestionProfile", "notOldDataProfiles", "profileNames", "chainTargets")

    private const val PAST_EVENTS_FILE = "pastDianaEvents.json"
    private const val MAX_PAST_EVENTS = 100

    /**
     * Set in the uploaded SBO Data since each Minecraft account has its own SBO folder (see SboFolder). A cloud save
     * without it was made from the data all accounts on that PC shared, so its Diana trackers may be another account's.
     */
    private const val ACCOUNT_FOLDER_KEY = "sboAccountFolder"
    /** What such an old cloud save does not bring along for an account that did not get the old files of this PC. */
    private val SHARED_TRACKER_FILES = listOf("dianaTrackerTotal.json", "dianaTrackerMayor.json", "dianaTrackerSession.json", PAST_EVENTS_FILE, ProfileData.STATS)

    // Longest the game waits on close, for a running and the last upload together
    private const val CLOSE_WAIT_MS = 4_000L
    // The status endpoint allows few requests, known info is reused this long
    private val STATUS_MAX_AGE_NANOS = TimeUnit.MINUTES.toNanos(5)
    // Refresh button: at most one request in this time
    private const val REFRESH_COOLDOWN_MS = 30 * 1000L
    private const val AUTO_UPLOAD_MINUTES = 30
    // How often SBO looks for changed settings and data, for Auto Merge
    private const val TRACK_MINUTES = 2
    // Older compares fetch the cloud save again before saving
    private val FRESH_COMPARE_NANOS = TimeUnit.MINUTES.toNanos(1)

    private val json = Json { ignoreUnknownKeys = true }
    private val gson = Gson()

    // Collecting and hashing all data is too slow for the client thread; one thread keeps the steps in order
    private val worker = Executors.newSingleThreadExecutor {
        Thread(it, "SBO Cloud Sync").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1 // background sync, little lower priority than normal
        }
    }

    enum class SyncState { NO_SAVE, NOT_USED_HERE, BOTH_CHANGED, CLOUD_NEWER, PC_CHANGED, SAME, ERROR }

    data class Status(val state: SyncState, val updatedAt: Long = 0, val size: Int = 0, val error: String? = null, val notSupporter: Boolean = false)

    data class Action(val label: String, val hint: String, val danger: Boolean = false, val run: () -> Unit)

    // Something the player has to decide, answered in the window
    data class Question(val text: String, val actions: List<Action>)

    sealed interface CompareResult {
        data class Ready(
            val comparison: CloudComparison,
            val pc: Map<String, String>,
            val cloud: Map<String, String>,
            val cloudVersion: Int,
            val cloudCounter: Long,
            val unsigned: Boolean,
            // Files of the last sync on this PC, null if unknown
            val base: Map<String, String>?,
            // When values last changed on both sides
            val times: CloudTimes,
            val fetchedAtNanos: Long = System.nanoTime(),
        ) : CompareResult

        data class Failed(val message: String) : CompareResult
    }

    private sealed interface Check {
        data class Ok(val envelope: CloudEnvelope, val unsigned: Boolean) : Check
        data class Problem(val question: Question, val needsSignKey: Boolean = false) : Check
    }

    private var checkedThisSession = false

    // Old config value, read before the config drops it
    private var legacyAutoSync: Boolean? = null

    private fun state(): CloudSyncState = DataManager.sboData.cloudSync.getOrPut(Player.accountUuid()) { CloudSyncState() }

    @Volatile private var autoPaused = false
    @Volatile private var uploadInFlight: CountDownLatch? = null

    @Volatile private var downloadWaitingForSignKey = false

    // Last known cloud save info, kept up to date after our own uploads, downloads and deletes
    private class CloudInfo(val slot: CloudSlotMeta?, val atNanos: Long)
    @Volatile private var cloudInfo: CloudInfo? = null

    private fun remember(slot: CloudSlotMeta?) {
        cloudInfo = CloudInfo(slot, System.nanoTime())
    }

    @Volatile var question: Question? = null
        private set

    // Text of a running upload or download, null when idle
    @Volatile var busy: String? = null
        private set

    // Set by the open window, toasts go there instead of Minecraft's toasts
    @Volatile var toaster: ((kind: String, title: String, message: String) -> Unit)? = null

    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    // Called after anything that changes the status; returns the remover
    fun addListener(listener: () -> Unit): () -> Unit {
        listeners += listener
        return { listeners -= listener }
    }

    private fun changed() = listeners.forEach { it() }

    var autoSync: Boolean
        get() {
            val configured = state().autoSync ?: legacyAutoSync
            return configured == true
        }
        set(value) {
            state().autoSync = value
            DataManager.sboData.save()
            if (value) autoPaused = false
            changed()
        }

    // Both sides changed: SBO combines them on its own when it can decide everything. Part of the cloud save.
    var autoMerge: Boolean
        get() = DataManager.sboData.cloudAutoMerge
        set(value) {
            DataManager.sboData.cloudAutoMerge = value
            DataManager.sboData.save()
            changed()
        }

    fun readLegacyAutoSync() {
        val config = SboFolder.shared.resolve("config.jsonc").toFile()
        legacyAutoSync = runCatching {
            JsonParser.parseString(config.readText()).asJsonObject
                .getAsJsonObject("Cloud Sync")?.get("autoSync")?.asBoolean
        }.getOrNull()
    }

    fun init() {
        Register.onTick(20) { _ ->
            if (nextAutoUploadAt == 0L || TimeUtil.currentTimeMillis() < nextAutoUploadAt) return@onTick
            nextAutoUploadAt = TimeUtil.currentTimeMillis() + TimeUnit.MINUTES.toMillis(AUTO_UPLOAD_MINUTES.toLong())
            if (SBOKotlin.mc.level == null || !autoActive() || !checkedThisSession) return@onTick
            val uploadsRemaining = uploadInFlight?.count ?: 0L
            if (uploadsRemaining > 0L) return@onTick
            SBOKotlin.logger.info("[CloudSync] periodic auto upload")
            upload(auto = true)
        }

        Register.onTick(20 * 60 * TRACK_MINUTES) { _ ->
            if (state().version == 0 || pausedReason() != null || SboKey.get().isBlank()) return@onTick
            val uuid = Player.accountUuid()
            worker.execute { collectOrNull()?.let { trackChanges(uuid, it) } }
        }

        Register.command(COMMAND) {
            SBOKotlin.mc.schedule { CloudSyncGui.open() }
        }
        Register.command("sboresetdata") {
            SBOKotlin.mc.schedule { ResetDataGui.open() }
        }
    }

    // Older servers only send the text
    private fun notSupporter(code: String?, error: String?): Boolean =
        code == "NOT_SUPPORTER" || error?.contains("supporter feature", ignoreCase = true) == true

    // Server messages for players
    private fun friendly(error: String?): String = when {
        error == null -> "unknown error"
        "429" in error || "Rate limit" in error -> "too many requests, please wait a few minutes"
        else -> error
    }

    private fun notify(kind: String, message: String) {
        toaster?.let { return it(kind, TITLE, message) }
        val color = when (kind) {
            "error" -> ChatFormatting.RED
            "warning" -> ChatFormatting.YELLOW
            "success" -> ChatFormatting.GREEN
            else -> ChatFormatting.WHITE
        }
        SBOKotlin.mc.schedule {
            SBOKotlin.toast(
                Component.literal("SBO $TITLE").withStyle(ChatFormatting.GOLD),
                Component.literal(message).withStyle(color)
            )
        }
    }

    // Shows the question in the window, outside of it a toast points there
    private fun ask(text: String, vararg actions: Action) =
        ask(text, actions.asList())

    private fun ask(text: String, actions: List<Action>) {
        question = Question(text, actions)
        if (toaster == null) notify("warning", "$text $OPEN_HINT")
        changed()
    }

    fun dismissQuestion() {
        question = null
        changed()
    }

    private fun answer(action: () -> Unit): () -> Unit = {
        question = null
        changed()
        action()
    }

    private fun askWhichToKeep(text: String) {
        ask(
            text,
            Action("Load cloud save", "Use the settings and data from your cloud save on this PC. A backup is made first.", run = answer { download() }),
            Action("Keep local data", "Replace your cloud save with your local settings and data. The cloud save is lost.", danger = true, run = answer { upload(force = true) }),
        )
    }

    // Empty text removes the sign key
    fun saveSignKey(signKey: String) {
        val text = signKey.trim()
        if (text.isEmpty()) {
            CloudSyncKeys.removeKey()
            notify("info", "Sign key removed from this PC.")
            changed()
            return
        }
        if (text.length < CloudSyncKeys.MIN_SIGN_KEY_LENGTH) {
            notify("error", "The sign key needs at least ${CloudSyncKeys.MIN_SIGN_KEY_LENGTH} characters.")
            return
        }
        busy = "Saving sign key..."
        changed()
        thread(name = "SBO Cloud Key", isDaemon = true) {
            try {
                CloudSyncKeys.setSignKey(text)
                notify("success", "Sign key saved. Use the same key on all your PCs.")
                if (downloadWaitingForSignKey) {
                    downloadWaitingForSignKey = false
                    download()
                } else {
                    nextStepAfterSignKey()
                }
            } catch (e: Exception) {
                SBOKotlin.logger.error("Failed to save the sign key", e)
                notify("error", "Could not save the sign key: ${e.message}")
            } finally {
                busy = null
                changed()
            }
        }
    }

    // Suggests download or upload depending on what the cloud has
    private fun nextStepAfterSignKey() {
        withCloudInfo { slot ->
            if (slot == null) return@withCloudInfo
            if (slot.version != syncedVersion(slot)) {
                ask("Your cloud save has data this PC does not have yet.",
                    Action("Load cloud save", "Use the settings and data from your cloud save on this PC. A backup is made first.", run = answer { download() }))
            } else {
                ask("Upload once so your cloud save is protected with the sign key too.",
                    Action("Upload", "Uploads your local settings and data again, now protected with your sign key", run = answer { upload() }))
            }
        }
    }

    // Known info if fresh, otherwise asks the server; skipped on errors
    private fun withCloudInfo(block: (CloudSlotMeta?) -> Unit) {
        cloudInfo?.takeIf { System.nanoTime() - it.atNanos < STATUS_MAX_AGE_NANOS }?.let { return block(it.slot) }
        SboApi.cloudStatus()
            .toJson<CloudStatusResponse>(ignoreUnknownKeys = true) { response ->
                if (!response.success) return@toJson SBOKotlin.logger.warn("[CloudSync] status response is not successfull: ${response.error}")
                val slot = pickSlot(response.slots)
                remember(slot)
                block(slot)
            }
            .error { SBOKotlin.logger.warn("[CloudSync] status request failed: ${it.message}") }
    }

    /** After a reset on this PC only (see DataReset): no automatic upload replaces the cloud save until the next Upload or Download. */
    fun pauseAfterReset() {
        if (!autoActive()) return
        pauseAuto("you reset only your local data")
    }

    /** Copies the cloud save into the backup folder of this PC, then deletes it (see DataReset). Nothing is deleted when the copy fails. */
    fun backupAndDelete() {
        pausedReason()?.let { reason -> return notify("error", reason) }
        busy = "Saving a copy of your cloud save..."
        changed()
        // The save of older versions is copied too, it is deleted along with the other one
        SboApi.cloudDownload(OLD_SLOT)
            .toJson<CloudSlotResponse>(ignoreUnknownKeys = true) { old ->
                if (old.success && old.data.isNotEmpty()) runCatching {
                    File(DataManager.backupDir(), "CloudSaveOld_${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))}.json")
                        .apply { parentFile.mkdirs() }.writeText(old.data)
                }.onFailure { SBOKotlin.logger.warn("[CloudSync] copy of the old save failed: ${it.message}") }
            }
        SboApi.cloudDownload(readSlot)
            .toJson<CloudSlotResponse>(ignoreUnknownKeys = true) { response ->
                SBOKotlin.mc.schedule {
                    busy = null
                    if (!response.success || response.data.isEmpty()) {
                        changed()
                        return@schedule notify("error", "Your cloud save was not deleted, SBO could not save a copy first: ${friendly(response.error)}")
                    }
                    val copy = runCatching {
                        val file = File(DataManager.backupDir(), "CloudSave_${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))}.json")
                        file.parentFile.mkdirs()
                        file.writeText(response.data)
                        file
                    }.getOrElse {
                        changed()
                        return@schedule notify("error", "Your cloud save was not deleted, SBO could not save a copy first: ${it.message}")
                    }
                    SBOKotlin.logger.info("[CloudSync] copy of the cloud save in ${copy.path}")
                    delete()
                }
            }
            .error {
                SBOKotlin.mc.schedule {
                    busy = null
                    changed()
                    notify("error", "Your cloud save was not deleted, SBO could not save a copy first: ${friendly(it.message)}")
                }
            }
    }

    /**
     * After the player moved the Diana data from before the profiles to their main profile (the question about it):
     * the cloud save gets it right away, so the old profile does not keep it there until the next upload.
     */
    fun onProfilesChanged() {
        if (autoActive() && checkedThisSession) upload(auto = true)
    }

    /** After an account switch in the main menu (see AccountSwitch): everything known about the old account's cloud save goes. */
    fun onAccountSwitch() {
        cloudInfo = null
        oldSlotVersion = null
        question = null
        autoPaused = false
        checkedThisSession = false
        legacyAutoSync = null
        changed()
    }

    // Fresh install: offers the cloud save right after /sbokey, if there is one this PC never used
    fun onSboKeySet() {
        cloudInfo = null
        if (state().version != 0 || !SboFolder.sameAccount()) return
        SboApi.cloudStatus()
            .toJson<CloudStatusResponse>(ignoreUnknownKeys = true) { response ->
                // Not a supporter or no save: nothing to offer
                if (!response.success) return@toJson
                val slot = pickSlot(response.slots) ?: return@toJson
                remember(slot)
                SBOKotlin.mc.schedule {
                    notify("info", "You have a cloud save. Click Load in chat to use it on this PC.")
                    Chat.chat("§6[SBO] §eYou have a cloud save. Load your settings and data on this PC?")
                    Chat.clickableChat("§6[SBO] §b[Load cloud save]", "Loads your settings and data from the cloud. A backup is made first.") { download() }
                    Chat.clickableChat("§6[SBO] §7[Open Cloud Sync]", "Opens the Cloud Sync window") { SBOKotlin.mc.schedule { CloudSyncGui.open() } }
                }
            }
            .error { SBOKotlin.logger.warn("[CloudSync] status after /sbokey failed: ${it.message}") }
    }

    private fun autoActive(): Boolean = autoSync && !autoPaused && SboKey.get().isNotBlank() && SboFolder.sameAccount()

    // Players without supporter status only hear about it in the window
    private fun pauseQuietly() {
        SBOKotlin.logger.info("[CloudSync] auto sync paused quietly: not a supporter")
        autoPaused = true
        changed()
    }

    private fun pauseAuto(reason: String) {
        SBOKotlin.logger.warn("[CloudSync] auto sync paused: $reason")
        if (autoPaused) return
        autoPaused = true
        notify("error", "Auto Sync stopped for now: $reason. It starts again after an Upload or Download in /$COMMAND.")
        changed()
    }

    /**
     * The check after the first SkyBlock join of a game with the main data loaded, called when Hypixel names the profile
     * (see OwnStats). Only then SBO knows which profile's Diana data to compare. Auto uploads wait for it, so they never
     * skip a newer cloud save.
     */
    fun onSkyBlockProfile() {
        if (checkedThisSession || !autoActive() || pausedReason() != null) return
        checkedThisSession = true
        nextAutoUploadAt = TimeUtil.currentTimeMillis() + TimeUnit.MINUTES.toMillis(AUTO_UPLOAD_MINUTES.toLong())
        SboApi.cloudStatus()
            .toJson<CloudStatusResponse>(ignoreUnknownKeys = true) { response ->
                if (!response.success) {
                    if (notSupporter(response.code, response.error)) pauseQuietly()
                    else pauseAuto(friendly(response.error))
                    return@toJson
                }
                val slot = pickSlot(response.slots)
                remember(slot)
                worker.execute { autoDecide(slot) }
            }
            .error { pauseAuto(friendly(it.message)) }
    }

    // Worker thread
    private fun autoDecide(slot: CloudSlotMeta?) {
        val dirty = runCatching { hashOf(collectFiles()) != state().hash }.getOrDefault(true)
        val local = syncedVersion(slot)
        SBOKotlin.logger.info("[CloudSync] join check: cloud=${slot?.slot}/${slot?.version} local=${syncedSlot()}/${state().version} dirty=$dirty")
        when {
            slot == null -> upload(auto = true)
            slot.version == local -> if (dirty) upload(auto = true)
            !dirty && local != 0 -> download(auto = true)
            // Another PC made the sbov2 save, this one has not changed since it last synced with the old save
            !dirty && state().version != 0 && slot.slot == SLOT -> download(auto = true)
            local == 0 -> {
                autoPaused = true
                askWhichToKeep("You already have a cloud save. Load it instead of your local data? Your local data is backed up first.")
            }
            autoMerge -> autoMergeOrAsk(auto = true)
            else -> {
                autoPaused = true
                askWhichToKeep(BOTH_CHANGED_TEXT)
            }
        }
    }

    private const val BOTH_CHANGED_TEXT = "Your cloud save and your local data both have changes the other one does not have. Compare them or pick one."

    // Both sides changed: merges on its own if SBO can decide everything, otherwise asks like before
    private fun autoMergeOrAsk(auto: Boolean) {
        // Loading data while the game shuts down could get lost half way
        if (closing) return SBOKotlin.logger.info("[CloudSync] no auto merge while the game closes")
        compare(decide = true) { result ->
            val ready = result as? CompareResult.Ready
            // A cloud save without the sign key is never merged on its own
            if (ready != null && !ready.unsigned && ready.comparison.areas.isEmpty()) return@compare merge(ready, emptyMap(), byAutoMerge = true, auto = auto)
            SBOKotlin.logger.info("[CloudSync] auto merge needs a choice: ${(result as? CompareResult.Failed)?.message ?: "${ready?.comparison?.areas?.size} areas"}")
            if (auto) autoPaused = true
            askWhichToKeep(if (ready != null) "Your cloud save and your local data both changed and Auto Merge needs your choice for some of it. Compare them or pick one." else BOTH_CHANGED_TEXT)
        }
    }

    @SboEvent
    fun onDisconnect(event: DisconnectEvent) {
        SBOKotlin.logger.info("[CloudSync] disconnect, auto=${autoActive()}")
        if (autoActive() && checkedThisSession) SBOKotlin.mc.schedule { upload(auto = true) }
    }

    @Volatile private var closing = false

    @SboEvent
    fun onGameClose(event: GameCloseEvent) {
        closing = true
        SBOKotlin.logger.info("[CloudSync] game close, auto=${autoActive()} paused=$autoPaused")
        if (!autoActive() || !checkedThisSession) return
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(CLOSE_WAIT_MS)
        fun left() = maxOf(0L, deadline - System.nanoTime())
        // Wait for a running upload
        uploadInFlight?.await(left(), TimeUnit.NANOSECONDS)
        val finished = upload(auto = true).await(left(), TimeUnit.NANOSECONDS)
        SBOKotlin.logger.info("[CloudSync] game close upload: ${if (finished) "done" else "timed out"}")
    }

    /**
     * The version of the save for older versions that this game last uploaded. Null until the first upload of this game.
     * Then the server answers with a conflict and [replaceIfOwn] checks who made that save.
     */
    @Volatile private var oldSlotVersion: Int? = null

    /**
     * Keeps the save of SBO 0.8 and older (slot sbo) up to date: the same files the way they read them, the Diana data
     * of all SkyBlock profiles added up (ProfileData.oldFormat). This version never loads it once sbov2 exists. It only
     * replaces the save this PC synced with last ([syncedOld], its version while this PC was still on the old save) or
     * one that a version with the account folders made, see [replaceIfOwn]. A failure only logs, the sbov2 save is what
     * counts.
     */
    private fun uploadOldFormat(uuid: String, counter: Long, sent: Map<String, String>, syncedOld: Int?) {
        val files = runCatching { oldFormat(sent) }.getOrElse {
            return SBOKotlin.logger.warn("[CloudSync] save for older versions not made: ${it.message}")
        }
        val signature = CloudSyncKeys.key(uuid)?.let { CloudSyncKeys.sign(it, signedBytes(uuid, counter, files, OLD_SLOT)) }
        val envelope = json.encodeToString(CloudEnvelope(counter = counter, files = files, sig = signature))
        sendOldFormat(envelope, oldSlotVersion ?: syncedOld ?: 0, retry = true)
    }

    /**
     * Uploads the save for older versions on top of [baseVersion]. A conflict with [retry] goes to [replaceIfOwn].
     */
    private fun sendOldFormat(envelope: String, baseVersion: Int, retry: Boolean) {
        SboApi.cloudUpload(OLD_SLOT, CloudUploadRequest(envelope, baseVersion))
            .toJson<CloudUploadResponse>(ignoreUnknownKeys = true) { response ->
                when {
                    response.success -> {
                        oldSlotVersion = response.version
                        SBOKotlin.logger.info("[CloudSync] save for older versions updated, version ${response.version}")
                    }
                    response.conflict && retry -> replaceIfOwn(envelope, response.version)
                    else -> SBOKotlin.logger.warn("[CloudSync] save for older versions not updated: ${response.error}")
                }
            }
            .error { SBOKotlin.logger.warn("[CloudSync] save for older versions not updated: ${it.message}") }
    }

    /**
     * The save for older versions changed since this game last uploaded it. It is only replaced when a version with the
     * account folders made it: its SBO Data has [ACCOUNT_FOLDER_KEY], SBO 0.8 and older drop that key. A save that SBO
     * 0.8 or older uploaded stays, so a PC that still runs one loses nothing.
     */
    private fun replaceIfOwn(envelope: String, version: Int) {
        SboApi.cloudDownload(OLD_SLOT)
            .toJson<CloudSlotResponse>(ignoreUnknownKeys = true) { response ->
                val sbo = runCatching { json.decodeFromString<CloudEnvelope>(response.data).files[SBO_DATA_FILE] }.getOrNull()
                val own = sbo != null && runCatching { JsonParser.parseString(sbo).asJsonObject.has(ACCOUNT_FOLDER_KEY) }.getOrDefault(false)
                if (own) sendOldFormat(envelope, version, retry = false)
                else SBOKotlin.logger.info("[CloudSync] save for older versions kept, SBO 0.8 or older uploaded it")
            }
            .error { SBOKotlin.logger.warn("[CloudSync] save for older versions not checked: ${it.message}") }
    }

    /** The files of an sbov2 save the way SBO 0.8 and older read them. */
    private fun oldFormat(files: Map<String, String>): Map<String, String> {
        // They read the drop counters from SBO Data, the ones of the profile the player is on
        val stats = files[ProfileData.STATS]?.let { runCatching { JsonParser.parseString(it).asJsonObject }.getOrNull() }
            ?.let { ProfileData.splitTree(it, ProfileData.current).first }
        return (files - ProfileData.STATS).mapValues { (file, text) ->
            when {
                ProfileData.isProfileFile(file) -> {
                    val tree = ProfileData.oldFormat(file, JsonParser.parseString(text).asJsonObject)
                    // Older versions take at most 100 past events
                    (tree.get("events") as? JsonArray)?.takeIf { it.size() > MAX_PAST_EVENTS }?.let { events ->
                        tree.add("events", JsonArray().apply { events.toList().takeLast(MAX_PAST_EVENTS).forEach(::add) })
                    }
                    tree.toString()
                }
                file == SBO_DATA_FILE && stats != null ->
                    JsonParser.parseString(text).asJsonObject.apply { stats.entrySet().forEach { (name, value) -> add(name, value) } }.toString()
                else -> text
            }
        }
    }

    @Suppress("StringShouldBeRawString")
    private fun canonical(files: Map<String, String>): String =
        files.toSortedMap().entries.joinToString("") { (name, content) -> "$name\n${content.length}\n$content\n" }

    @Suppress("StringShouldBeRawString")
    private fun signedBytes(uuid: String, counter: Long, files: Map<String, String>, slot: String = SLOT): ByteArray =
        "sbo-cloud-v1\n$uuid\n$slot\n$counter\n${canonical(files)}".toByteArray(Charsets.UTF_8)

    private fun hashOf(files: Map<String, String>): String =
        Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(canonical(files).toByteArray(Charsets.UTF_8))
        )

    private fun configFile(): File {
        val base = SboFolder.shared.resolve(SBOKotlin.settings.file)
        val json = File("$base.json")
        return if (json.exists()) json else File("$base.jsonc")
    }

    private fun backupFile(config: File): File =
        File(config.parentFile, "${config.nameWithoutExtension}.cloud-backup.${config.extension}")

    // Worker thread. Each data file is serialized once; the config text comes from memory, same as what save() writes
    private fun collectFiles(): Map<String, String> {
        val trees = DataManager.exportJson()
        (trees[SBO_DATA_FILE] as? JsonObject)?.let { sbo -> LOCAL_ONLY.forEach { sbo.remove(it) } }
        (trees[PAST_EVENTS_FILE] as? JsonObject)?.let { past ->
            // The newest events of every SkyBlock profile and of all of them together, they are at the end
            fun keepNewest(events: JsonObject) {
                val list = events.getAsJsonArray("events") ?: return
                if (list.size() <= MAX_PAST_EVENTS) return
                events.add("events", JsonArray().apply { list.toList().takeLast(MAX_PAST_EVENTS).forEach(::add) })
            }
            keepNewest(past)
            (past.get("profiles") as? JsonObject)?.entrySet()?.forEach { (_, profile) -> (profile as? JsonObject)?.let(::keepNewest) }
        }
        // Compact json, the data files are pretty printed on disk
        val files = trees.mapValues { (_, tree) -> tree.toString() }.toMutableMap()
        files[CloudDiff.CONFIG] = SBOKotlin.settings.toJsonc()
        // Sent even when empty, so a theme deleted on one PC is deleted on the others too
        val themes = SboThemes.syncFiles()
        files[CloudDiff.THEMES] = gson.toJson(themes.files)
        skippedThemes = themes.skipped
        return files
    }

    /** Own theme files that were left out of the cloud save, see SboThemes.syncFiles. */
    @Volatile var skippedThemes: List<String> = emptyList()
        private set

    // For the change times only, a failure just skips one check
    private fun collectOrNull(): Map<String, String>? =
        runCatching { collectFiles() }
            .onFailure { SBOKotlin.logger.warn("[CloudSync] could not read the data to check for changes: ${it.message}") }
            .getOrNull()

    private fun trackChanges(uuid: String, files: Map<String, String>) {
        runCatching { CloudChanges.track(uuid, files) }
            .onFailure { SBOKotlin.logger.warn("[CloudSync] could not check for changes: ${it.message}") }
    }

    // The uploaded SBO Data also says when each value last changed, older SBO versions ignore it
    private fun withTimes(files: Map<String, String>, times: Map<String, Long>): Map<String, String> {
        val raw = files[SBO_DATA_FILE] ?: return files
        if (times.isEmpty()) return files
        val sbo = JsonParser.parseString(raw).asJsonObject
        sbo.add(CloudDiff.TIMES_KEY, gson.toJsonTree(times))
        return files + (SBO_DATA_FILE to sbo.toString())
    }

    private fun withAccountFolderMark(files: Map<String, String>): Map<String, String> {
        val raw = files[SBO_DATA_FILE] ?: return files
        val sbo = JsonParser.parseString(raw).asJsonObject
        sbo.addProperty(ACCOUNT_FOLDER_KEY, true)
        return files + (SBO_DATA_FILE to sbo.toString())
    }

    /** Whether the last cloud save read kept this PC's Diana trackers, see [keepOwnTrackers]. */
    @Volatile private var keptOwnTrackers = false

    /**
     * Takes the change times and the account folder mark out of a cloud save's SBO Data, the drop counters of older
     * saves go to dianaStats.json.
     */
    private fun splitTimes(files: Map<String, String>): Pair<Map<String, String>, Map<String, Long>> {
        val raw = files[SBO_DATA_FILE] ?: return keepOwnTrackers(files, marked = false) to emptyMap()
        val sbo = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull() ?: return files to emptyMap()
        val marked = sbo.remove(ACCOUNT_FOLDER_KEY) != null
        val element = sbo.remove(CloudDiff.TIMES_KEY)
        val times = element?.let { runCatching { it.asJsonObject.entrySet().associate { e -> e.key to e.value.asLong } }.getOrNull() }.orEmpty()
        // The save for SBO 0.8 and older has the drop counters in SBO Data, only the ones of one profile. They become a
        // file without profiles, like its trackers.
        val stats = if (files[ProfileData.STATS] != null) null else ProfileData.statsOf(sbo)
        ProfileData.STATS_FIELDS.forEach { sbo.remove(it) }
        // A save from before a field became local only may still have it, it never replaces this PC's value
        LOCAL_ONLY.forEach { sbo.remove(it) }
        val cleaned = files + (SBO_DATA_FILE to sbo.toString()) + listOfNotNull(stats?.let { ProfileData.STATS to it.toString() })
        return keepOwnTrackers(cleaned, marked) to times
    }

    /**
     * A cloud save from before the account folders holds the trackers all accounts on that PC shared. Only the account
     * that got the old files of this PC (or of a fresh install) takes them over, every other account keeps its own
     * trackers and past events. Otherwise a second account would load the first account's burrows and report them.
     */
    private fun keepOwnTrackers(cloud: Map<String, String>, marked: Boolean): Map<String, String> {
        keptOwnTrackers = false
        if (marked || SboFolder.ownsLegacyFiles()) return cloud
        val local = collectFiles()
        keptOwnTrackers = SHARED_TRACKER_FILES.any { cloud[it] != null && cloud[it] != local[it] }
        if (keptOwnTrackers) SBOKotlin.logger.info("[CloudSync] cloud save from before the account folders, kept the trackers of this account")
        return cloud + SHARED_TRACKER_FILES.mapNotNull { file -> local[file]?.let { file to it } }
    }

    private fun withLocalFields(files: Map<String, String>): Map<String, String> {
        val raw = files[SBO_DATA_FILE] ?: return files
        val sbo = JsonParser.parseString(raw).asJsonObject
        // The local only fields are not in the cloud save, they stay as they are on this PC
        val local = gson.toJsonTree(DataManager.sboData).asJsonObject
        LOCAL_ONLY.forEach { key -> local.get(key)?.let { sbo.add(key, it) } ?: sbo.remove(key) }
        return files + (SBO_DATA_FILE to sbo.toString())
    }

    // Milliseconds until the refresh button may ask the server again
    fun refreshWaitMs(): Long {
        val requestedAt = lastStatusRequestNanos ?: return 0L
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - requestedAt)
        return (REFRESH_COOLDOWN_MS - elapsedMs).coerceAtLeast(0L)
    }

    @Volatile private var lastStatusRequestNanos: Long? = null

    /** When the next periodic auto upload is due (TimeUtil.currentTimeMillis), 0 before the first check of this game. */
    @Volatile private var nextAutoUploadAt = 0L

    /** Milliseconds until the next periodic auto upload, null while Auto Sync does not upload on its own. */
    fun nextAutoUploadMs(): Long? {
        if (nextAutoUploadAt == 0L || !autoActive() || !checkedThisSession) return null
        return (nextAutoUploadAt - TimeUtil.currentTimeMillis()).coerceAtLeast(0L)
    }

    // Callback on the client thread; asks the server only if the known info is old or refresh is set
    fun fetchStatus(refresh: Boolean = false, callback: (Status) -> Unit) {
        val known = cloudInfo?.takeIf { System.nanoTime() - it.atNanos < STATUS_MAX_AGE_NANOS && !(refresh && refreshWaitMs() == 0L) }
        if (known != null) return deliverStatus(known.slot, callback)
        lastStatusRequestNanos = System.nanoTime()
        SboApi.cloudStatus()
            .toJson<CloudStatusResponse>(ignoreUnknownKeys = true) { response ->
                if (!response.success) {
                    val notSupporter = notSupporter(response.code, response.error)
                    if (notSupporter) rememberPremium(false)
                    return@toJson SBOKotlin.mc.schedule {
                        callback(Status(SyncState.ERROR, error = friendly(response.error), notSupporter = notSupporter))
                    }
                }
                rememberPremium(true)
                val slot = pickSlot(response.slots)
                remember(slot)
                deliverStatus(slot, callback)
            }
            .error { SBOKotlin.mc.schedule { callback(Status(SyncState.ERROR, error = friendly(it.message ?: "server not reachable"))) } }
    }

    fun premium(): Boolean? = state().premium

    private fun rememberPremium(premium: Boolean) {
        if (state().premium == premium) return
        state().premium = premium
        DataManager.sboData.save()
    }

    // Compares on the worker, answers on the client thread
    private fun deliverStatus(slot: CloudSlotMeta?, callback: (Status) -> Unit) {
        worker.execute {
            val status = if (slot == null) Status(SyncState.NO_SAVE) else Status(syncState(slot), slot.updatedAt, slot.size)
            SBOKotlin.mc.schedule { callback(status) }
        }
    }

    // Worker thread
    private fun syncState(slot: CloudSlotMeta): SyncState {
        val dirty = runCatching { hashOf(collectFiles()) != state().hash }.getOrDefault(true)
        return when {
            syncedVersion(slot) == 0 -> SyncState.NOT_USED_HERE
            slot.version != syncedVersion(slot) && dirty -> SyncState.BOTH_CHANGED
            slot.version != syncedVersion(slot) -> SyncState.CLOUD_NEWER
            dirty -> SyncState.PC_CHANGED
            else -> SyncState.SAME
        }
    }

    private const val ALPHA_PAUSED = "Cloud sync is paused while the separate Alpha Network data is in use."
    private const val OTHER_ACCOUNT = "Cloud sync is paused because you switched Minecraft accounts. Restart Minecraft to load the SBO data of this account."

    /**
     * The alpha copies never go to the cloud or come from it, and the data of the account SBO was started with must never
     * reach another cloud save.
     */
    private fun pausedReason(): String? = when {
        DataManager.alphaActive -> ALPHA_PAUSED
        !SboFolder.sameAccount() -> OTHER_ACCOUNT
        else -> null
    }

    fun upload(force: Boolean = false) {
        upload(force, auto = false)
    }

    // Done when the upload finished, failed or had nothing to send
    private fun upload(force: Boolean = false, auto: Boolean): CountDownLatch {
        val done = CountDownLatch(1)
        pausedReason()?.let { reason ->
            if (!auto) notify("error", reason)
            done.countDown()
            return done
        }
        uploadInFlight = done
        if (!auto) {
            busy = "Uploading..."
            changed()
        }
        val finish = {
            if (!auto) busy = null
            done.countDown()
            changed()
        }
        worker.execute {
            // The alpha copies may have been loaded since the check above
            if (pausedReason() != null) return@execute finish()
            val files = runCatching { collectFiles() }.getOrElse {
                SBOKotlin.logger.error("Failed to collect data for the cloud upload", it)
                notify("error", "Could not read your SBO settings and data: ${it.message}")
                return@execute finish()
            }
            val uuid = Player.accountUuid()
            trackChanges(uuid, files)
            val hash = hashOf(files)
            val state = state()
            if (auto && hash == state.hash) {
                SBOKotlin.logger.info("[CloudSync] auto upload skipped, nothing changed")
                done.countDown()
                return@execute
            }

            val counter = maxOf(TimeUtil.currentTimeMillis(), state.counter + 1)
            val sent = withAccountFolderMark(withTimes(files, CloudChanges.times(uuid)))
            val signature = CloudSyncKeys.key(uuid)?.let { CloudSyncKeys.sign(it, signedBytes(uuid, counter, sent)) }
            val envelope = json.encodeToString(CloudEnvelope(counter = counter, files = sent, sig = signature))

            // The first upload to sbov2 starts it. If another PC made it already, the server says so like for any newer save.
            val first = syncedSlot() != SLOT
            val oldBase = if (syncedSlot() == OLD_SLOT) state.version else null
            SboApi.cloudUpload(SLOT, CloudUploadRequest(envelope, if (first && !force) 0 else state.version, force))
                .toJson<CloudUploadResponse>(ignoreUnknownKeys = true) { response ->
                    try {
                        when {
                            response.success -> {
                                state.version = response.version
                                state.slot = SLOT
                                state.counter = counter
                                state.hash = hash
                                DataManager.sboData.save()
                                newSlotExists = true
                                uploadOldFormat(uuid, counter, sent, oldBase)
                                CloudBase.save(uuid, response.version, files)
                                remember(CloudSlotMeta(SLOT, response.version, envelope.toByteArray(Charsets.UTF_8).size, TimeUtil.currentTimeMillis()))
                                question = null
                                SBOKotlin.logger.info("[CloudSync] uploaded version ${response.version} (auto=$auto)")
                                // The next periodic upload counts from this one
                                nextAutoUploadAt = TimeUtil.currentTimeMillis() + TimeUnit.MINUTES.toMillis(AUTO_UPLOAD_MINUTES.toLong())
                                if (!auto) {
                                    autoPaused = false
                                    notify("success", "Uploaded. Your cloud save is up to date.")
                                }
                            }
                            response.conflict -> {
                                cloudInfo = null
                                if (autoMerge) {
                                    autoMergeOrAsk(auto)
                                } else {
                                    if (auto) autoPaused = true
                                    askWhichToKeep("Your cloud save was changed on another PC. Compare them or pick one.")
                                }
                            }
                            auto && notSupporter(response.code, response.error) -> pauseQuietly()
                            auto -> pauseAuto("upload failed: ${friendly(response.error)}")
                            else -> notify("error", "Upload failed: ${friendly(response.error)}")
                        }
                    } finally {
                        finish()
                    }
                }
                .error {
                    if (auto) pauseAuto("upload failed: ${friendly(it.message)}")
                    else notify("error", "Upload failed: ${friendly(it.message)}")
                    finish()
                }
        }
        return done
    }

    fun download(allowOlder: Boolean = false, allowUnsigned: Boolean = false) {
        download(allowOlder, allowUnsigned, auto = false)
    }

    private fun download(allowOlder: Boolean = false, allowUnsigned: Boolean = false, auto: Boolean) {
        // Loading it now would replace the alpha copies or the data of the other account
        pausedReason()?.let { reason ->
            if (!auto) notify("error", reason)
            return
        }
        if (!auto) {
            busy = "Loading your cloud save..."
            changed()
        }
        val finish = {
            if (!auto) busy = null
            changed()
        }
        val from = readSlot
        SboApi.cloudDownload(from)
            .toJson<CloudSlotResponse>(ignoreUnknownKeys = true) { response ->
                if (!response.success) {
                    if (auto) pauseAuto("download failed: ${friendly(response.error)}")
                    else notify("error", "Download failed: ${friendly(response.error)}")
                    return@toJson finish()
                }
                when (val check = verified(response.data, allowOlder, allowUnsigned, from)) {
                    is Check.Problem -> {
                        if (auto) autoPaused = true
                        if (check.needsSignKey) downloadWaitingForSignKey = true
                        ask(check.question.text, check.question.actions)
                        finish()
                    }
                    is Check.Ok -> SBOKotlin.mc.schedule {
                        remember(CloudSlotMeta(from, response.version, response.data.toByteArray(Charsets.UTF_8).size, response.updatedAt))
                        apply(check.envelope, response.version, auto, from)
                        finish()
                    }
                }
            }
            .error {
                if (auto) pauseAuto("download failed: ${friendly(it.message)}")
                else notify("error", "Download failed: ${friendly(it.message)}")
                finish()
            }
    }

    private fun verified(data: String, allowOlder: Boolean, allowUnsigned: Boolean, slot: String = SLOT): Check {
        val envelope = runCatching { json.decodeFromString<CloudEnvelope>(data) }.getOrNull()
        if (envelope == null || CloudDiff.CONFIG !in envelope.files) {
            return Check.Problem(Question("Your cloud save could not be read. Update SBO and try again.", emptyList()))
        }

        val uuid = Player.accountUuid()
        val key = CloudSyncKeys.key(uuid)
        if (key == null) {
            if (envelope.sig != null) {
                return Check.Problem(Question("Your cloud save is protected with a sign key. Enter the sign key from your other PC below, loading then continues on its own.", emptyList()), needsSignKey = true)
            }
            return Check.Ok(envelope, unsigned = false)
        }

        if (envelope.sig == null) {
            if (allowUnsigned) return Check.Ok(envelope, unsigned = true)
            return Check.Problem(Question(
                "Your cloud save was uploaded without a sign key, so SBO cannot check that it really comes from you. It was not loaded.",
                listOf(Action("Load it anyway", "Only do this if you uploaded it yourself from a PC without a sign key", danger = true, run = answer { download(allowUnsigned = true) }))
            ))
        }
        if (!CloudSyncKeys.verify(key, signedBytes(uuid, envelope.counter, envelope.files, slot), envelope.sig)) {
            return Check.Problem(Question("The sign key on this PC is not the one your cloud save was protected with. Enter the sign key from your other PC below and try again.", emptyList()))
        }
        if (envelope.counter < state().counter && !allowOlder) {
            return Check.Problem(Question(
                "Your cloud save is older than your local data. It was not loaded.",
                listOf(Action("Load it anyway", "Replaces your newer settings and data on this PC with the older cloud save. A backup is made first.", danger = true, run = answer { download(allowOlder = true) }))
            ))
        }
        return Check.Ok(envelope, unsigned = false)
    }

    // false if nothing was changed
    private fun applyFiles(files: Map<String, String>): Boolean {
        // On the client thread like the alpha switch, so a download or merge that started before it never lands in the alpha copies
        pausedReason()?.let { reason ->
            notify("error", reason)
            return false
        }
        val config = configFile()
        val backup = backupFile(config)
        try {
            DataManager.importAll(withLocalFields(files - CloudDiff.CONFIG - CloudDiff.THEMES))
        } catch (e: Exception) {
            SBOKotlin.logger.error("Failed to apply the cloud data", e)
            notify("error", "Your cloud save could not be loaded, nothing on this PC was changed.")
            return false
        }
        // Saves from older SBO versions have no themes.json, so the theme folder is left as it is
        files[CloudDiff.THEMES]?.let { text ->
            try {
                val themes = JsonParser.parseString(text).asJsonObject.entrySet()
                    .filter { (_, value) -> value.isJsonPrimitive && value.asJsonPrimitive.isString }
                    .associate { (name, value) -> name to value.asString }
                SboThemes.applySync(themes)
            } catch (e: Exception) {
                SBOKotlin.logger.error("Failed to apply the cloud themes", e)
                notify("warning", "Your own themes could not be loaded from the cloud, the ones on this PC were kept.")
            }
        }
        try {
            if (config.exists()) config.copyTo(backup, overwrite = true)
            config.writeText(files.getValue(CloudDiff.CONFIG))
            SBOKotlin.settings.reload()
        } catch (e: Exception) {
            SBOKotlin.logger.error("Failed to apply the cloud config", e)
            if (backup.exists()) {
                backup.copyTo(config, overwrite = true)
                SBOKotlin.settings.reload()
            }
            notify("error", "Your settings could not be loaded from the cloud, your old settings were kept. Everything else was loaded.")
        }
        OverlayManager.reloadPositions()
        return true
    }

    private fun apply(envelope: CloudEnvelope, version: Int, auto: Boolean, slot: String) {
        val (files, times) = splitTimes(envelope.files)
        if (!applyFiles(files)) {
            if (auto) autoPaused = true
            return
        }
        val uuid = Player.accountUuid()
        state().version = version
        state().slot = slot
        state().counter = maxOf(state().counter, envelope.counter)
        CloudBase.save(uuid, version, files)
        question = null
        // Hash of the loaded data, read on the worker like every other hash. Its values changed when they did in the cloud.
        worker.execute {
            val loaded = runCatching { collectFiles() }.getOrNull()
            state().hash = loaded?.let(::hashOf).orEmpty()
            DataManager.sboData.save()
            loaded?.let { CloudChanges.reset(uuid, it, times) }
        }
        if (keptOwnTrackers) {
            notify("info", "Your cloud save is from an older SBO version that shared its data between all Minecraft accounts on a PC. Your settings were loaded, your Diana trackers on this account stayed as they were.")
        }
        if (auto) {
            notify("success", "Auto Sync loaded your newer settings and data from your other PC.")
        } else {
            autoPaused = false
            notify("success", "Cloud save loaded. Your old settings and data were backed up.")
        }
    }

    // Callback on the client thread
    fun compare(decide: Boolean = autoMerge, callback: (CompareResult) -> Unit) {
        pausedReason()?.let { reason -> return SBOKotlin.mc.schedule { callback(CompareResult.Failed(reason)) } }
        val from = readSlot
        SboApi.cloudDownload(from)
            .toJson<CloudSlotResponse>(ignoreUnknownKeys = true) { response ->
                if (!response.success) {
                    return@toJson SBOKotlin.mc.schedule { callback(CompareResult.Failed(friendly(response.error))) }
                }
                val check = verified(response.data, allowOlder = true, allowUnsigned = true, slot = from)
                if (check is Check.Problem) return@toJson SBOKotlin.mc.schedule { callback(CompareResult.Failed(check.question.text)) }
                check as Check.Ok
                worker.execute {
                    val uuid = Player.accountUuid()
                    val (cloud, cloudTimes) = splitTimes(check.envelope.files)
                    // The last sync is only known for the save this PC synced with
                    val base = if (from == syncedSlot()) CloudBase.load(uuid, state().version) else null
                    val result = runCatching { collectFiles() }.fold(
                        onSuccess = { pc ->
                            trackChanges(uuid, pc)
                            val times = CloudTimes(CloudChanges.times(uuid), cloudTimes)
                            // One tracker per file for CloudDiff: the profile the player is on, see CloudProfiles
                            val profile = ProfileData.current
                            val compared = CloudDiff.compare(
                                CloudProfiles.view(pc, profile), CloudProfiles.view(cloud, profile, pc), base?.let { CloudProfiles.view(it, profile, pc) }, times, decide,
                            )
                            CompareResult.Ready(compared, pc, cloud, response.version, check.envelope.counter, check.unsigned, base, times)
                        },
                        onFailure = { CompareResult.Failed("Could not read your SBO settings and data: ${it.message}") }
                    )
                    SBOKotlin.mc.schedule { callback(result) }
                }
            }
            .error { SBOKotlin.mc.schedule { callback(CompareResult.Failed(friendly(it.message ?: "server not reachable"))) } }
    }

    // Applies the picked values on this PC, then uploads the result. Reads on the worker, applies on the client thread.
    // A compare left open for a while fetches the cloud save again first, it may have changed since
    fun merge(compared: CompareResult.Ready, choices: Map<String, CloudSide>) {
        if (System.nanoTime() - compared.fetchedAtNanos < FRESH_COMPARE_NANOS) {
            return merge(compared, choices, byAutoMerge = false, auto = false)
        }
        compare(compared.comparison.autoDecided) { again ->
            when {
                again is CompareResult.Failed -> notify("error", again.message)
                again !is CompareResult.Ready -> {}
                again.cloudVersion != compared.cloudVersion || openIds(again.comparison) != openIds(compared.comparison) ->
                    notify("warning", "Your cloud save or data changed while comparing. Compare again.")
                else -> merge(again, choices, byAutoMerge = false, auto = false)
            }
        }
    }

    private fun merge(compared: CompareResult.Ready, choices: Map<String, CloudSide>, byAutoMerge: Boolean, auto: Boolean) {
        pausedReason()?.let { reason -> return notify("error", reason) }
        worker.execute {
            val pcNow = runCatching { collectFiles() }.getOrElse {
                notify("error", "Could not read your SBO settings and data: ${it.message}")
                return@execute
            }
            val uuid = Player.accountUuid()
            trackChanges(uuid, pcNow)
            var ready = compared.copy(times = compared.times.copy(pc = CloudChanges.times(uuid)))
            if (hashOf(pcNow) != hashOf(compared.pc)) {
                // Changed while comparing (playing goes on, or a switch in this window): compare the newest data once more
                val profile = ProfileData.current
                val again = CloudDiff.compare(
                    CloudProfiles.view(pcNow, profile), CloudProfiles.view(compared.cloud, profile, pcNow),
                    compared.base?.let { CloudProfiles.view(it, profile, pcNow) }, ready.times, compared.comparison.autoDecided,
                )
                // The picks only fit if the same things are still open
                if (openIds(again) != openIds(compared.comparison)) {
                    if (!byAutoMerge) return@execute notify("warning", "Your data changed while comparing. Compare again.")
                    if (auto) autoPaused = true
                    return@execute askWhichToKeep(BOTH_CHANGED_TEXT)
                }
                ready = ready.copy(comparison = again, pc = pcNow)
            }
            val profile = ProfileData.current
            val merged = CloudProfiles.rejoin(
                CloudDiff.merge(CloudProfiles.view(ready.pc, profile), CloudProfiles.view(ready.cloud, profile, ready.pc), ready.comparison, choices),
                ready.pc, ready.cloud, profile,
            )
            SBOKotlin.mc.schedule {
                if (closing) return@schedule
                if (merged != ready.pc && !applyFiles(merged)) return@schedule
                question = null
                // This PC now contains the cloud save, the upload builds on it and always runs
                state().version = ready.cloudVersion
                state().slot = if (newSlotExists == true) SLOT else OLD_SLOT
                state().counter = maxOf(state().counter, ready.cloudCounter)
                state().hash = ""
                DataManager.sboData.save()
                // Also right if the upload fails: this PC now builds on that cloud version
                CloudBase.save(uuid, ready.cloudVersion, ready.cloud)
                // Merged values count as changed when they were changed on either side, not now
                val times = CloudChanges.latest(ready.times.pc, ready.times.cloud)
                worker.execute { collectOrNull()?.let { CloudChanges.reset(uuid, it, times) } }
                if (byAutoMerge) notify("success", "Auto Merge combined your local changes and your cloud save.")
                upload(auto = auto)
            }
        }
    }

    private fun openIds(comparison: CloudComparison): Set<String> =
        comparison.areas.flatMap { area -> area.fields.map { it.id } }.toSet()

    fun delete() {
        pausedReason()?.let { reason -> return notify("error", reason) }
        // The save of older versions goes too, otherwise this version would load it again as long as there is no sbov2
        SboApi.cloudDelete(OLD_SLOT)
            .toJsonObject { response -> if (!response.getBoolean("Success")) SBOKotlin.logger.warn("[CloudSync] old save not deleted: ${response.getString("Error")}") }
            .error { SBOKotlin.logger.warn("[CloudSync] old save not deleted: ${it.message}") }
        SboApi.cloudDelete(SLOT)
            .toJsonObject { response ->
                if (response.getBoolean("Success")) {
                    newSlotExists = null
                    oldSlotVersion = null
                    state().version = 0
                    state().slot = null
                    state().hash = ""
                    DataManager.sboData.save()
                    CloudBase.clear(Player.accountUuid())
                    remember(null)
                    question = null
                    if (autoSync) notify("success", "Cloud save deleted. Auto Sync is on and will upload your local data again soon.")
                    else notify("success", "Cloud save deleted.")
                } else {
                    notify("error", "Delete failed: ${friendly(response.getString("Error"))}")
                }
                changed()
            }
            .error { notify("error", "Delete failed: ${friendly(it.message)}") }
    }
}
