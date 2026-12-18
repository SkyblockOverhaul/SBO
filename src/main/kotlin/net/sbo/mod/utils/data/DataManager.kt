package net.sbo.mod.utils.data

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import com.google.gson.reflect.TypeToken
import net.fabricmc.loader.api.FabricLoader
import net.sbo.mod.SBO
import net.sbo.mod.diana.burrows.DianaChainPersistence
import net.sbo.mod.diana.guide.ProfileWrites
import net.sbo.mod.diana.tracker.Counters
import net.sbo.mod.overlays.ArchfiendTracker
import net.sbo.mod.overlays.CrownOfAvarice
import net.sbo.mod.overlays.DianaLoot
import net.sbo.mod.overlays.DianaMobs
import net.sbo.mod.overlays.DianaStats
import net.sbo.mod.overlays.MagicFind
import net.sbo.mod.utils.SboTimerManager
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.cloud.CloudSync
import net.sbo.mod.utils.events.ClickActionManager
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.TickScheduler
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.GameCloseEvent
import net.sbo.mod.utils.data.configs.achievements.AchievementsData
import net.sbo.mod.utils.data.configs.diana.*
import net.sbo.mod.utils.data.configs.overlay.OverlayData
import net.sbo.mod.utils.data.configs.partyfinder.PartyFinderConfigState
import net.sbo.mod.utils.data.configs.sbo.SboData
import net.sbo.mod.utils.data.configs.sound.SoundSettingsData
import java.io.*
import java.lang.reflect.Field
import java.nio.file.*
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.*
import kotlin.reflect.KProperty0

/**
 * Central class for all data operations.
 * Manages atomic writes, backup, executor, and registry.
 */
object DataManager {
    @JvmField @DataField("SboData.json")
    var sboData: SboData = SboData()

    @JvmField @DataField("sbo_achievements.json")
    var achievementsData: AchievementsData = AchievementsData()

    @JvmField @DataField("pastDianaEvents.json")
    var pastDianaEventsData: PastDianaEventsData = PastDianaEventsData()

    @JvmField @DataField("dianaStats.json")
    var dianaStatsData: DianaStatsData = DianaStatsData()

    @JvmField @DataField("dianaTrackerTotal.json")
    var dianaTrackerTotalData: DianaTrackerTotalData = DianaTrackerTotalData()

    @JvmField @DataField("dianaTrackerSession.json")
    var dianaTrackerSessionData: DianaTrackerSessionData = DianaTrackerSessionData()

    @JvmField @DataField("dianaTrackerMayor.json")
    var dianaTrackerMayorData: DianaTrackerMayorData = DianaTrackerMayorData()

    @JvmField @DataField("archfiendHelmet.json")
    var archfiendHelmetData: ArchfiendHelmetData = ArchfiendHelmetData()

    @JvmField @DataField("partyFinderConfigState.json")
    var partyFinderConfigState: PartyFinderConfigState = PartyFinderConfigState()

    @JvmField @DataField("overlayData.json")
    var overlayData: OverlayData = OverlayData()

    @JvmField @DataField("soundSettingsData.json")
    var soundSettingsData: SoundSettingsData = SoundSettingsData()

    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    private const val MAX_BACKUPS = 10

    private fun jsonTree(data: Any): JsonElement = TrackerLock.toJson(gson, data)

    private val DATA_SAVER_EXECUTOR: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "sbo-data-saver-thread").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1 // background save, have little less priority than normal
        }
    }

    /** Folder of the account whose data is loaded, relative to the config folder. */
    val dataDir: String get() = SboFolder.accountRelative

    private val dirtyConfigs = ConcurrentHashMap.newKeySet<String>()
    private val dirtySaveQueued = AtomicBoolean(false)

    // What write() last put in each file, so saves of unchanged data don't touch the disk
    private val lastWritten = ConcurrentHashMap<String, String>()

    // Gameplay data that gets its own copy on the Alpha Network (see AlphaData), in the "alpha" sub folder.
    // Overlay positions, party finder and sound settings stay shared.
    private val ALPHA_FILES = setOf(
        "SboData.json", "sbo_achievements.json", "pastDianaEvents.json", "dianaStats.json",
        "dianaTrackerTotal.json", "dianaTrackerSession.json", "dianaTrackerMayor.json", ProfileData.HELMET
    )
    private const val ALPHA_DIR = "alpha"

    /** True while the alpha copies are loaded; cloud sync, backups and their loading are off then. */
    @Volatile
    var alphaActive = false
        private set

    // Where [fileName] is saved right now, relative to the data folder
    private fun pathOf(fileName: String): String = if (alphaActive && fileName in ALPHA_FILES) "$ALPHA_DIR/$fileName" else fileName

    init {
        registerDataFields()
    }

    /**
     * Registers all @DataField annotated fields with DataRegistry using reflection.
     * Called once at init time.
     */
    @Suppress("UNCHECKED_CAST")
    private fun registerDataFields() {
        val clazz = this::class.java
        clazz.declaredFields
            .filter { it.isAnnotationPresent(DataField::class.java) }
            .forEach { field ->
                val annotation = field.getAnnotation(DataField::class.java)
                val fieldName = field.name
                val fileName = annotation.fileName
                val entryName = fieldName.replaceFirstChar { it.uppercase() }
                val fieldType = field.type as Class<Any>

                // Create a getter that reads the field value via reflection
                val getter = {
                    field.isAccessible = true
                    field.get(this) as Any
                }

                // Register with DataRegistry
                val entry = ConfigEntry(entryName, fileName, fieldType, getter)
                DataRegistry.register(entry)
            }
    }

    fun init() {
        loadAllData(dataDir)
        saveAllDataThreaded()
        savePeriodically(5)
        Register.onTick(60) { saveDirtyData() }
    }

    // Last of all close listeners: what the others still change, like the Cloud Sync version after the close upload, is saved too
    @SboEvent(SboEvent.Priority.LOW)
    fun onGameClose(event: GameCloseEvent) {
        ProfileWrites.shared.close()
        saveAndBackupAllDataThreadedBlocking(dataDir)
    }

    // === GENERIC OPERATIONS ===

    // Local, short-lived data, outside the registry used by backups and cloud sync.
    internal fun <T : Any> readDianaChains(account: String, fileName: String, type: Class<T>): T? =
        DATA_SAVER_EXECUTOR.submit<T?> {
            val file = FabricLoader.getInstance().configDir.resolve(account).resolve(fileName).toFile()
            if (!file.isFile) return@submit null
            try {
                file.bufferedReader().use { gson.fromJson(it, type) }
            } catch (e: Exception) {
                SBO.logger.warn("Could not read the saved Diana chains", e)
                null
            }
        }.get()

    internal fun writeDianaChains(account: String, fileName: String, snapshot: Any): Future<Boolean> =
        DATA_SAVER_EXECUTOR.submit<Boolean> {
            try {
                if (snapshot is DianaChainPersistence.Record) {
                    val folder = FabricLoader.getInstance().configDir.resolve(account).resolve(snapshot.network.directory).toFile()
                    if (!File(folder, fileName.substringAfterLast('/')).exists()) pendingChainFiles(folder) { lastWritten.remove(it.path) }
                }
                write(account, snapshot, fileName, allowDirectWrite = false)
            } catch (e: Exception) {
                SBO.logger.warn("Could not save the active Diana chains", e)
                false
            }
        }

    // Queued behind the profile write on the same single-thread executor. Never discard
    // recovery data if the destination could not be committed.
    internal fun removePendingChains(account: String, path: String, committed: Future<Boolean>) {
        DATA_SAVER_EXECUTOR.execute {
            if (runCatching { committed.get() }.getOrDefault(false)) {
                val file = FabricLoader.getInstance().configDir.resolve(account).resolve(path).toFile()
                if (file.delete()) lastWritten.remove(file.path)
            }
        }
    }

    internal fun pendingChains(account: String, directory: String): List<String> =
        DATA_SAVER_EXECUTOR.submit<List<String>> {
            val folder = FabricLoader.getInstance().configDir.resolve(account).resolve(directory).toFile()
            pendingChainFiles(folder) { lastWritten.remove(it.path) }.map { "$directory/${it.name}" }
        }.get()

    fun <T : Any> load(modName: String, fileName: String, clazz: Class<T>, defaultSupplier: () -> T): T {
        val modConfigDir = File(FabricLoader.getInstance().configDir.toFile(), modName)
        modConfigDir.mkdirs()
        val dataFile = File(modConfigDir, fileName)

        if (!dataFile.exists()) {
            SBO.logger.info("[$modName] $fileName not found. Creating with default data.")
            val data = defaultSupplier()
            writeJsonAtomically(dataFile, data)
            return data
        }

        return try {
            BufferedReader(FileReader(dataFile)).use { reader ->
                gson.fromJson(reader, clazz)
            }
        } catch (_: JsonSyntaxException) {
            SBO.logger.error("[$modName] Error parsing JSON in $fileName, resetting to default data.")
            writeJsonAtomically(dataFile, defaultSupplier())
            defaultSupplier()
        } catch (e: Exception) {
            SBO.logger.error("[$modName] Error reading $fileName, resetting to default data.", e)
            writeJsonAtomically(dataFile, defaultSupplier())
            defaultSupplier()
        }
    }

    private fun <T> write(modName: String, data: T, fileName: String, allowDirectWrite: Boolean = true): Boolean {
        val modConfigDir = File(FabricLoader.getInstance().configDir.toFile(), modName)
        val dataFile = File(modConfigDir, fileName)
        dataFile.parentFile.mkdirs()
        val tree = fileTree(data as Any, fileName)
        val content = tree.toString()
        if (lastWritten[dataFile.path] == content && dataFile.exists()) return true
        if (!writeJsonAtomically(dataFile, tree, allowDirectWrite)) return false
        lastWritten[dataFile.path] = content
        return true
    }

    /** What a data object looks like in its file: the Diana files also hold the other SkyBlock profiles, see ProfileData. */
    private fun fileTree(data: Any, fileName: String): JsonElement {
        val tree = jsonTree(data)
        return if (ProfileData.isProfileFile(fileName)) ProfileData.join(fileName, tree.asJsonObject) else tree
    }

    fun <T : Any> save(property: KProperty0<T>) {
        val entryName = property.name.replaceFirstChar { it.uppercase() }
        if (DataRegistry.contains(entryName)) {
            dirtyConfigs.add(entryName)
        } else {
            SBO.logger.warn("[$entryName] is not a valid config name.")
        }
    }

    private fun loadAllData(modName: String) {
        this::class.java.declaredFields
            .filter { it.isAnnotationPresent(DataField::class.java) }
            // SBO Data first, it names the SkyBlock profile the Diana files are read for
            .sortedBy { it.getAnnotation(DataField::class.java).fileName != "SboData.json" }
            .forEach { field ->
                field.isAccessible = true
                val annotation = field.getAnnotation(DataField::class.java)
                val fileName = annotation.fileName
                @Suppress("UNCHECKED_CAST")
                val data = loadDataForFile(modName, fileName, field.type as Class<Any>) { field.type.getDeclaredConstructor().newInstance() }
                field.set(this, data)
                if (data is SboData) ProfileData.current = data.lastProfileId.ifEmpty { ProfileData.UNASSIGNED }
            }
        SBO.logger.info("All data loaded successfully.")
    }

    /**
     * Loads data for a specific file, using special loaders for certain files.
     */
    @Suppress("UNCHECKED_CAST", "USELESS_CAST")
    private fun loadDataForFile(modName: String, fileName: String, fieldType: Class<*>, defaultSupplier: () -> Any): Any {
        return when (fileName.substringAfterLast('/')) {
            "sbo_achievements.json" -> loadAchievementsData(modName, fileName)
            "dianaTrackerTotal.json", "dianaTrackerSession.json", "dianaTrackerMayor.json" -> {
                loadDianaTrackerData(modName, fileName, fieldType as Class<DianaTracker>, defaultSupplier as () -> DianaTracker)
            }
            ProfileData.PAST_EVENTS, ProfileData.HELMET -> loadProfileFile(modName, fileName, fieldType as Class<Any>, defaultSupplier)
            ProfileData.STATS -> {
                moveStatsOutOfSboData(modName, fileName)
                loadProfileFile(modName, fileName, fieldType as Class<Any>, defaultSupplier)
            }
            else -> load(modName, fileName, fieldType as Class<Any>, defaultSupplier)
        }
    }

    /**
     * The drop counters were in SBO Data before dianaStats.json, the first start moves them (see ProfileData). SBO Data
     * keeps its copy until its next save, older SBO versions never read the account folders.
     */
    private fun moveStatsOutOfSboData(modName: String, fileName: String) {
        val folder = File(File(FabricLoader.getInstance().configDir.toFile(), modName), fileName).parentFile
        val statsFile = File(folder, ProfileData.STATS)
        val sboFile = File(folder, "SboData.json")
        if (statsFile.exists() || !sboFile.exists()) return
        runCatching {
            val sbo = BufferedReader(FileReader(sboFile)).use { JsonParser.parseReader(it).asJsonObject }
            val stats = ProfileData.statsFromSboData(sbo) ?: return
            writeJsonAtomically(statsFile, stats)
            SBO.logger.info("[$modName] Moved the Diana drop counters from SboData.json to ${ProfileData.STATS}")
        }.onFailure { SBO.logger.error("[$modName] Could not move the Diana drop counters to ${ProfileData.STATS}", it) }
    }

    /** The past events, drop counters and the Archfiend Helmet: like any other file, but with one tree per SkyBlock profile. */
    private fun loadProfileFile(modName: String, fileName: String, clazz: Class<Any>, defaultSupplier: () -> Any): Any {
        val dataFile = File(File(FabricLoader.getInstance().configDir.toFile(), modName), fileName)
        if (!dataFile.exists()) {
            ProfileData.clearOthers(fileName)
            return load(modName, fileName, clazz, defaultSupplier)
        }
        return try {
            val tree = BufferedReader(FileReader(dataFile)).use { JsonParser.parseReader(it).asJsonObject }
            gson.fromJson(ProfileData.split(fileName, tree), clazz)
        } catch (e: Exception) {
            SBO.logger.error("[$modName] Error reading $fileName, resetting to default data.", e)
            ProfileData.clearOthers(fileName)
            defaultSupplier().also { writeJsonAtomically(dataFile, fileTree(it, fileName)) }
        }
    }

    private fun <T : DianaTracker> loadDianaTrackerData(modName: String, fileName: String, clazz: Class<T>, defaultSupplier: () -> T): T {
        val modConfigDir = File(FabricLoader.getInstance().configDir.toFile(), modName)
        modConfigDir.mkdirs()
        val dataFile = File(modConfigDir, fileName)

        if (!dataFile.exists()) {
            ProfileData.clearOthers(fileName)
            val data = defaultSupplier()
            writeJsonAtomically(dataFile, fileTree(data, fileName))
            return data
        }

        return try {
            var tree = BufferedReader(FileReader(dataFile)).use { reader ->
                JsonParser.parseReader(reader).asJsonObject
            }

            // Legacy migration: convert old time format (items.totalTime) to new (items.TIME), only files from before the profiles have it
            (tree.get("items") as? JsonObject)?.let { itemsObject ->
                val totalTime = itemsObject.get("totalTime")?.asLong ?: 0
                val sessionTime = itemsObject.get("sessionTime")?.asLong ?: 0
                val mayorTime = itemsObject.get("mayorTime")?.asLong ?: 0
                val oldTime = maxOf(totalTime, sessionTime, mayorTime)
                if (oldTime > 0 && !ProfileData.hasProfiles(tree)) {
                    tree = tree.deepCopy().apply { remove("seal"); getAsJsonObject("items").addProperty("time", oldTime) }
                    SBO.logger.info("[$modName] Old DianaTracker time format detected and migrated.")
                    writeJsonAtomically(dataFile, tree)
                }
            }

            gson.fromJson(ProfileData.split(fileName, tree), clazz)
        } catch (_: JsonSyntaxException) {
            SBO.logger.error("[$modName] Error parsing JSON in $fileName, resetting to default tracker data.")
            ProfileData.clearOthers(fileName)
            val data = defaultSupplier()
            writeJsonAtomically(dataFile, fileTree(data, fileName))
            data
        } catch (e: Exception) {
            SBO.logger.error("[$modName] Error reading $fileName, resetting to default data.", e)
            ProfileData.clearOthers(fileName)
            val data = defaultSupplier()
            writeJsonAtomically(dataFile, fileTree(data, fileName))
            data
        }
    }

    private fun saveAllData() {
        DataRegistry.entries.forEach { entry ->
            @Suppress("UNCHECKED_CAST")
            val typedEntry = entry as ConfigEntry<Any>
            write(dataDir, typedEntry.getter(), pathOf(typedEntry.fileName))
        }
    }

    private fun saveAllDataThreaded() {
        DATA_SAVER_EXECUTOR.execute {
            saveAllData()
        }
    }

    private fun saveAndBackupAllDataThreadedBlocking(modName: String) {
        DATA_SAVER_EXECUTOR.submit {
            saveAllData()
            // Backups hold the main data only
            if (!alphaActive) createBackup(modName)
        }.get()
    }

    private fun saveDirtyData() {
        if (dirtyConfigs.isEmpty() || !dirtySaveQueued.compareAndSet(false, true)) return

        try {
            DATA_SAVER_EXECUTOR.execute {
                try {
                    while (true) {
                        val configName = dirtyConfigs.firstOrNull() ?: break
                        if (!dirtyConfigs.remove(configName)) continue
                        val entry = DataRegistry.get(configName) ?: continue
                        @Suppress("UNCHECKED_CAST")
                        write(dataDir, (entry as ConfigEntry<Any>).getter(), pathOf(entry.fileName))
                    }
                } finally {
                    dirtySaveQueued.set(false)
                }
            }
        } catch (e: RuntimeException) {
            dirtySaveQueued.set(false)
            throw e
        }
    }

    /**
     * Saves all data periodically based on the specified interval in minutes.
     * @param interval The interval in minutes at which to save the data.
     */
    private fun savePeriodically(interval: Int) {
        Register.onTick(20 * 60 * interval) { _ ->
            saveAllDataThreaded()
        }
    }

    // === ALPHA DATA ===

    /**
     * Switches the gameplay data between the main files and their alpha copies. The first switch to alpha copies the
     * main data, like the Alpha Network copies the profile. Client thread only: it waits for the save thread, which
     * first writes the old data to the old files and then reads the other ones, so no save mixes the two.
     */
    fun switchAlphaData(alpha: Boolean) {
        if (alpha == alphaActive) return
        val fields = this::class.java.declaredFields.filter {
            it.isAnnotationPresent(DataField::class.java) && it.getAnnotation(DataField::class.java).fileName in ALPHA_FILES
        }
        fields.forEach { it.isAccessible = true }
        dirtyConfigs.removeAll(fields.asSequence().map { it.name.replaceFirstChar { c -> c.uppercase() } }.toSet())

        val loaded = DATA_SAVER_EXECUTOR.submit<List<Any>> {
            fields.forEach { write(dataDir, it.get(this), pathOf(it.getAnnotation(DataField::class.java).fileName)) }
            alphaActive = alpha
            val folder = File(FabricLoader.getInstance().configDir.toFile(), dataDir)
            // Alpha data of an older SBO has its drop counters in its SBO Data, loading moves them out instead of copying the main ones
            val oldAlphaData = alpha && File(folder, pathOf("SboData.json")).exists()
            fields.map { field ->
                val fileName = field.getAnnotation(DataField::class.java).fileName
                val path = pathOf(fileName)
                // Seed the alpha copy from the main data the first time
                if (alpha && !File(folder, path).exists() && !(oldAlphaData && fileName == ProfileData.STATS)) {
                    write(dataDir, field.get(this), path)
                }
                @Suppress("UNCHECKED_CAST")
                loadDataForFile(dataDir, path, field.type as Class<Any>) { field.type.getDeclaredConstructor().newInstance() }
            }
        }.get()

        fields.zip(loaded).forEach { (field, data) -> field.set(this, data) }
        SBO.logger.info("[sbo] Switched to the ${if (alpha) "alpha" else "main"} data")
    }

    // === ACCOUNT SWITCH ===

    /**
     * Saves the data of the account that is loaded into its folder, lets [switchFolder] point SboFolder to the new account
     * and loads that one's data. Client thread only, it waits for the save thread like [switchAlphaData]. See AccountSwitch.
     */
    fun switchAccount(switchFolder: () -> Unit) {
        DianaChainPersistence.switchAccount()
        dirtyConfigs.clear()
        joinedProfile = null
        SboTimerManager.beforeTrackerSwap()
        DATA_SAVER_EXECUTOR.submit {
            saveAllData()
            if (!alphaActive) createBackup(dataDir)
            switchFolder()
            // Keep the old account's save destination (including Alpha) until migration succeeds.
            alphaActive = false
            lastWritten.clear()
            loadAllData(dataDir)
            saveAllData()
        }.get()
        SboTimerManager.afterTrackerSwap()
        DianaLoot.updateLines()
        DianaMobs.updateLines()
        DianaStats.updateLines()
        MagicFind.updateLines()
        CrownOfAvarice.updateLines()
    }

    // === RESET ===

    /**
     * Resets parts of the data on this PC, see DataReset. Client thread only. The backup is made from the data before
     * the reset, like before a cloud download. A reset of the alpha copies gets none, the backups hold the main data only.
     */
    fun resetParts(parts: Set<DataReset.Part>, allProfiles: Boolean) {
        if (!alphaActive) {
            val snapshot = exportAll()
            DATA_SAVER_EXECUTOR.execute { createBackup(dataDir, snapshot) }
        }
        SboTimerManager.beforeTrackerSwap()
        for (part in parts) when (part) {
            DataReset.Part.SETTINGS -> {
                SBO.settings.resetAll()
                SBO.settings.save()
            }
            DataReset.Part.TRACKERS -> {
                dianaTrackerMayorData.reset()
                dianaTrackerMayorData.year = net.sbo.mod.utils.game.Mayor.mayorElectedYear
                dianaTrackerSessionData.reset()
                if (allProfiles) DATA_SAVER_EXECUTOR.execute {
                    resetOtherEventTrackers()
                    ProfileData.clearOthers(ProfileData.SESSION)
                }
            }
            DataReset.Part.ARCHFIEND_HELMET -> {
                TrackerLock.change {
                    archfiendHelmetData.year = HelmetCounts()
                    archfiendHelmetData.electionYear = net.sbo.mod.utils.game.Mayor.mayorElectedYear
                    archfiendHelmetData.session = HelmetCounts()
                }
                if (allProfiles) DATA_SAVER_EXECUTOR.execute { ProfileData.clearOtherHelmets(ProfileData.HELMET_YEAR, ProfileData.HELMET_SESSION) }
            }
            DataReset.Part.PAST_EVENTS -> {
                pastDianaEventsData.events = emptyList()
                if (allProfiles) DATA_SAVER_EXECUTOR.execute { ProfileData.clearOthers(ProfileData.PAST_EVENTS) }
            }
            DataReset.Part.DROP_COUNTERS -> {
                dianaStatsData = DianaStatsData()
                if (allProfiles) DATA_SAVER_EXECUTOR.execute { ProfileData.clearOthers(ProfileData.STATS) }
            }
            DataReset.Part.ACHIEVEMENTS -> {
                achievementsData.achievements?.clear()
                achievementsData.totalAchievements.clear()
                achievementsData.currentEventAchievements.clear()
                achievementsData.lastEventYear = -1
            }
            DataReset.Part.OVERLAYS -> overlayData = OverlayData()
            DataReset.Part.SOUNDS -> soundSettingsData = SoundSettingsData().apply { masterVolumeMigrated = true }
            DataReset.Part.PARTY_FINDER -> partyFinderConfigState = PartyFinderConfigState()
            DataReset.Part.THEMES -> moveThemesToBackup()
        }
        SboTimerManager.afterTrackerSwap()
        saveAllDataThreaded()
        net.sbo.mod.utils.overlay.OverlayManager.reloadPositions()
        DianaLoot.updateLines()
        DianaMobs.updateLines()
        DianaStats.updateLines()
        MagicFind.updateLines()
        CrownOfAvarice.updateLines()
        ArchfiendTracker.updateLines()
        SBO.logger.info("[sbo] Reset ${parts.joinToString()} on this PC${if (allProfiles) " for all profiles" else ""}")
    }

    /**
     * Resets the event tracker of every other SkyBlock profile like the one of the current profile. Save thread only, so
     * a save never writes half of the change.
     */
    private fun resetOtherEventTrackers() {
        val year = net.sbo.mod.utils.game.Mayor.mayorElectedYear
        ProfileData.othersOf(ProfileData.MAYOR).replaceAll { _, _ -> trackerTree(DianaTrackerMayorData(year = year)) }
    }

    /** Own theme files are not in the data backups, so they move into a folder of their own there. */
    private fun moveThemesToBackup() {
        val themes = SboFolder.shared.resolve("themes")
        if (!Files.isDirectory(themes)) return
        val target = backupDir().toPath().resolve("themes-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT)))
        Files.createDirectories(target.parent)
        Files.move(themes, target)
    }

    // === SKYBLOCK PROFILES ===

    /** A data object as JSON, the way it is saved for one profile. */
    internal fun trackerTree(data: Any): JsonObject = jsonTree(data).asJsonObject

    private fun profileFields() = this::class.java.declaredFields.filter {
        it.isAnnotationPresent(DataField::class.java) && ProfileData.isProfileFile(it.getAnnotation(DataField::class.java).fileName)
    }.onEach { it.isAccessible = true }

    /**
     * Loads Diana data once [SkyBlockProfile] confirms the profile ID. See [ProfileData].
     * A profile without Diana data of its own takes over the data from before the profiles, also when it
     * was loaded empty before, unless the player said it is not theirs. Bingo and Stranded profiles never take it
     * ([takesOldData] false), it waits for the next normal or Ironman profile. Null while SBO does not know yet, it calls
     * again once it does. Client thread only, like [switchAlphaData]: the save thread first writes the old profile and
     * then hands out the new one.
     */
    fun switchProfile(id: String, takesOldData: Boolean? = true) {
        // Repeated confirmations of the same profile should not repeat the migration prompt.
        val arrived = id != joinedProfile
        joinedProfile = id
        val old = ProfileData.current
        // Like an answer "Other profile": no data from before the profiles and no question there. Unless it already
        // has that data from a version that did not tell Bingo profiles apart, then the question still lets it go.
        if (takesOldData == false && id != sboData.oldDataQuestionProfile && sboData.notOldDataProfiles.add(id)) sboData.save()
        val fields = profileFields().associateBy { it.getAnnotation(DataField::class.java).fileName }
        // The data of a profile, the one that is loaded is in the fields and not among the others
        fun dataOf(profile: String, file: String): JsonObject? =
            if (profile == old) jsonTree(fields.getValue(file).get(this)).asJsonObject else ProfileData.othersOf(file)[profile]
        fun hasData(profile: String, files: Collection<String> = fields.keys) =
            files.any { file -> dataOf(profile, file)?.let { !ProfileData.isEmpty(file, it) } == true }
        val takeOver = takesOldData == true && id != ProfileData.UNASSIGNED && id !in sboData.notOldDataProfiles &&
            hasData(ProfileData.UNASSIGNED) && !hasData(id, fields.keys.filter(ProfileData::countsAsOwnData))
        if (id == old && !takeOver) {
            if (arrived) askAboutOldData(id)
            return
        }
        val tookOver = moveProfiles(keepOwn = takeOver) { _, _ -> Triple(old, id, if (takeOver) ProfileData.UNASSIGNED else id) }
        SBO.logger.info("[sbo] Diana data of SkyBlock profile $id loaded${if (tookOver) ", it took over the data from before the profiles" else ""}")
        if (tookOver && !Counters.isEmpty(dianaTrackerTotalData)) {
            sboData.oldDataQuestionProfile = id
            sboData.save()
        }
        if (arrived || tookOver) askAboutOldData(id)
    }

    /** The profile of the last SkyBlock join in this game, null before the first one. */
    private var joinedProfile: String? = null
    /** Only the newest question is sent, when the player went back and forth before it was due. */
    private var oldDataQuestion = 0

    /**
     * Asks about the Diana data from before the profiles, while the player did not answer yet which profile it belongs
     * to. The question names the profile that has it: on that profile the first button keeps it there, on another
     * profile without Diana data of its own it moves it there. It comes every time the player comes to a profile until
     * they answer, a little after the join, so it does not get lost between Hypixel's join messages. Every answer has
     * an undo, which asks again right away.
     *
     * Data from before the profiles that no profile took over, e.g. old files copied in after the player had tracked
     * on every profile, is asked about on each profile with trackers of its own: the first button adds it to them.
     */
    private fun askAboutOldData(id: String, delayMs: Long = 15_000) {
        val owner = sboData.oldDataQuestionProfile
        // No profile has it: the data waits for a profile, but the player came to every profile with trackers of its own
        fun waitsForThisProfile() = id !in sboData.notOldDataProfiles && hasOwnData() && hasOtherData(ProfileData.UNASSIGNED)
        if (owner.isEmpty() && !waitsForThisProfile()) return
        val question = ++oldDataQuestion
        TickScheduler.sleep(delayMs) {
            // Only while the player is still on that profile, the buttons act on the current one
            if (question != oldDataQuestion || ProfileData.current != id || sboData.oldDataQuestionProfile != owner || SBO.mc.player == null) return@sleep
            if (owner.isEmpty() && !waitsForThisProfile()) return@sleep
            if (owner.isNotEmpty() && id != owner && (id in sboData.notOldDataProfiles || hasOwnData() || !hasOtherData(owner))) return@sleep
            // Only the first click counts, and only on that profile
            var answered = false
            fun answer(action: () -> Unit) = ClickActionManager.registerAction {
                if (answered) return@registerAction
                if (ProfileData.current != id) return@registerAction Chat.chat("§6[SBO] §eJoin the profile you got this message on first.")
                answered = true
                action()
            }
            // The names Hypixel shows, like Papaya, once SBO saw them
            val here = profileName(id) ?: "this profile"
            val other = profileName(owner) ?: "the other profile"
            val onOwner = id == owner
            // The answer, with an undo that puts everything back and asks again
            fun done(text: String, undo: () -> Boolean) {
                var undone = false
                val action = ClickActionManager.registerAction {
                    if (undone) return@registerAction
                    if (ProfileData.current != id) return@registerAction Chat.chat("§6[SBO] §eSwitch back to $here to undo it.")
                    if (!undo()) return@registerAction Chat.chat("§6[SBO] §eThat can't be undone anymore, your trackers moved on since.")
                    undone = true
                    sboData.oldDataQuestionProfile = owner
                    sboData.save()
                    askAboutOldData(id, delayMs = 0)
                }
                Chat.chat(
                    Chat.textComponent("§6[SBO] §e$text "),
                    Chat.textComponent("§7[Undo]", "Takes your answer back and asks again.", "/__sbo_run_clickable_action $action"),
                )
            }
            if (owner.isEmpty()) {
                val add = answer {
                    val undo = addOldDataHere() ?: return@answer
                    done("Your old trackers are added to $here.", undo)
                }
                val notHere = answer {
                    sboData.notOldDataProfiles += id
                    sboData.save()
                    done("SBO won't ask on $here again. Your old trackers wait for your other profile.") { sboData.notOldDataProfiles -= id; true }
                }
                Chat.chat(
                    Chat.textComponent("§6[SBO] §eDiana trackers are now kept per SkyBlock profile. SBO found trackers from before that are on no profile yet. Do they belong to $here?\n"),
                    Chat.textComponent("§7[§aAdd to $here§7]", "Adds them to the trackers of this profile.", "/__sbo_run_clickable_action $add"),
                    Chat.textComponent(
                        " §7[§cOther profile§7]",
                        "Leaves them for your other profile and does not ask on this profile again.",
                        "/__sbo_run_clickable_action $notHere",
                    ),
                )
                return@sleep
            }
            fun keep(text: String) = answer {
                if (sboData.oldDataQuestionProfile == owner) sboData.oldDataQuestionProfile = ""
                sboData.save()
                done(text) { true }
            }
            val first = if (onOwner) keep("Your trackers stay on $here.") else answer {
                if (!moveOldDataHere(owner)) return@answer
                done("Your trackers are on $here now.") { moveOldDataBack(owner) }
            }
            val otherProfile = if (onOwner) answer {
                if (!releaseProfile()) return@answer
                done("Your trackers are no longer on $here. Switch to your main profile to move them there.") { takeOldDataBack() }
            } else answer {
                // Not asked on this profile again, and it does not take data from before the profiles
                sboData.notOldDataProfiles += id
                sboData.save()
                done("SBO won't ask on $here again. Your trackers stay on $other.") { sboData.notOldDataProfiles -= id; true }
            }
            val dontAsk = keep("Your trackers stay on ${if (onOwner) here else other}, SBO won't ask again.")
            Chat.chat(
                // Always the profile that has them, on another profile the first button moves them there
                Chat.textComponent("§6[SBO] §eDiana trackers are now kept per SkyBlock profile. Do your Diana trackers belong to ${profileName(owner) ?: "the profile they are on"}?\n"),
                Chat.textComponent(
                    "§7[§a${if (onOwner) "Keep on $here" else "Move to $here"}§7]",
                    if (onOwner) "Your trackers from before stay on this profile." else "Moves your trackers from before here, $other starts empty.",
                    "/__sbo_run_clickable_action $first",
                ),
                Chat.textComponent(
                    " §7[§cOther profile§7]",
                    if (onOwner) "Takes them off this profile. Your main profile gets them when you switch to it."
                    else "Leaves them on $other and does not ask on this profile again.",
                    "/__sbo_run_clickable_action $otherProfile",
                ),
                Chat.textComponent(
                    " §7[Don't ask again]",
                    "Leaves them on ${if (onOwner) "this profile" else other} and does not ask again.",
                    "/__sbo_run_clickable_action $dontAsk",
                ),
            )
        }
    }

    /** The name Hypixel shows for a SkyBlock profile, like Papaya. Null until SBO saw it in chat. */
    fun profileName(id: String): String? = sboData.profileNames[id]

    fun rememberProfileName(id: String, name: String) {
        if (sboData.profileNames[id] == name) return
        sboData.profileNames[id] = name
        sboData.save()
    }

    /** Whether the loaded profile has Diana data of its own, see [ProfileData.countsAsOwnData]. */
    private fun hasOwnData() = profileFields().any { field ->
        val file = field.getAnnotation(DataField::class.java).fileName
        ProfileData.countsAsOwnData(file) && !ProfileData.isEmpty(file, jsonTree(field.get(this)).asJsonObject)
    }

    /** Whether [profile], one that is not loaded, has Diana data of its own, see [ProfileData.countsAsOwnData]. */
    private fun hasOtherData(profile: String) = profileFields().any { field ->
        val file = field.getAnnotation(DataField::class.java).fileName
        ProfileData.countsAsOwnData(file) && ProfileData.othersOf(file)[profile]?.let { !ProfileData.isEmpty(file, it) } == true
    }

    /** Moves the Diana data from before the profiles from profile [from] to the loaded one, which has none of its own. */
    private fun moveOldDataHere(from: String): Boolean {
        if (hasOwnData()) {
            Chat.chat("§6[SBO] §eThis profile has Diana trackers of its own now, so nothing was moved.")
            return false
        }
        sboData.oldDataQuestionProfile = ""
        // The other profile does not take data from before the profiles again
        sboData.notOldDataProfiles += from
        moveProfiles(keepOwn = true) { old, _ -> Triple(old, old, from) }
        CloudSync.onProfilesChanged()
        return true
    }

    /**
     * Adds the Diana data from before the profiles to the loaded profile, which has data of its own (ProfileData.merge).
     * Returns the undo, null when no data waits for a profile anymore.
     */
    private fun addOldDataHere(): (() -> Boolean)? {
        if (!hasOtherData(ProfileData.UNASSIGNED)) {
            Chat.chat("§6[SBO] §eThose trackers are on another profile now, so nothing was added.")
            return null
        }
        val (own, old, added) = swapTrackers { fields, files ->
            val own = fields.map { trackerTree(it.get(this)) }
            val old = files.map { ProfileData.othersOf(it).remove(ProfileData.UNASSIGNED) }
            val loaded = files.indices.map { i ->
                gson.fromJson(old[i]?.let { ProfileData.merge(files[i], own[i], it) } ?: own[i], fields[i].type)
            }
            loaded to Triple(own, old, loaded.map(::trackerTree))
        }
        CloudSync.onProfilesChanged()
        return { takeOldDataOut(own, old, added) }
    }

    /**
     * Undo of addOldDataHere: the profile gets back what it had and the old data waits again, as long as the trackers
     * counted nothing since. Playtime does not count, the timers add it all the time.
     */
    private fun takeOldDataOut(own: List<JsonObject>, old: List<JsonObject?>, added: List<JsonObject>): Boolean {
        fun counts(tree: JsonObject) = tree.deepCopy().apply { getAsJsonObject("items")?.apply { remove("time"); remove("CoA Time") } }
        if (profileFields().map { trackerTree(it.get(this)) }.zip(added).any { (now, then) -> counts(now) != counts(then) }) return false
        swapTrackers { fields, files ->
            files.zip(old).forEach { (file, tree) -> tree?.let { ProfileData.othersOf(file)[ProfileData.UNASSIGNED] = it } }
            fields.zip(own).map { (field, tree) -> gson.fromJson(tree, field.type) } to Unit
        }
        CloudSync.onProfilesChanged()
        return true
    }

    /** Undo of moveOldDataHere: the loaded data goes back to [to], as long as that profile got nothing new since. */
    private fun moveOldDataBack(to: String): Boolean {
        if (hasOtherData(to)) return false
        sboData.notOldDataProfiles -= to
        moveProfiles { old, _ -> Triple(to, old, null) }
        return true
    }

    /** Hands the data of this profile on as data without a profile, the next profile without data of its own takes it over. */
    private fun releaseProfile(): Boolean {
        val files = profileFields().map { it.getAnnotation(DataField::class.java).fileName } - ProfileData.HELMET
        if (files.any { ProfileData.othersOf(it).containsKey(ProfileData.UNASSIGNED) }) {
            Chat.chat("§6[SBO] §eOther trackers are still waiting for a profile. Join the profile they belong to first.")
            return false
        }
        // This profile does not take them over again
        sboData.notOldDataProfiles += ProfileData.current
        sboData.oldDataQuestionProfile = ""
        moveProfiles { old, _ -> Triple(ProfileData.UNASSIGNED, old, null) }
        return true
    }

    /**
     * Undo of releaseProfile: the loaded profile takes the data back, as long as no other profile took it over since.
     */
    private fun takeOldDataBack(): Boolean {
        if (!hasOtherData(ProfileData.UNASSIGNED) || hasOwnData()) return false
        sboData.notOldDataProfiles -= ProfileData.current
        moveProfiles { old, _ -> Triple(old, old, ProfileData.UNASSIGNED) }
        return true
    }

    /**
     * Stores the current Diana data as profile `storeAs` and loads the data of `loadFrom` (null: empty data) for profile
     * `newId`. [pick] gets the current profile and the file names and returns those three. With [keepOwn] a file that
     * `loadFrom` has nothing in keeps what `newId` has, and the drop counters of both come together (ProfileData.merge).
     * What the Archfiend Helmet did is never from before the profiles, so it stays on the profile it was counted on. Only
     * what it did before SBO knew the profile goes to the one that takes the old data.
     * True when the loaded data came from the data without a profile.
     */
    private fun moveProfiles(keepOwn: Boolean = false, pick: (old: String, files: List<String>) -> Triple<String, String, String?>): Boolean =
        swapTrackers { fields, files ->
            val (storeAs, newId, loadFrom) = pick(ProfileData.current, files)
            val current = ProfileData.current
            files.zip(fields).forEach { (file, field) ->
                val tree = jsonTree(field.get(this)).asJsonObject
                val owner = if (file == ProfileData.HELMET) current else storeAs
                // Empty data without a profile is not worth keeping
                if (owner != ProfileData.UNASSIGNED || !ProfileData.isEmpty(file, tree)) ProfileData.othersOf(file)[owner] = tree
            }
            val trees = files.map { file ->
                val helmet = file == ProfileData.HELMET
                val from = if (helmet && loadFrom != ProfileData.UNASSIGNED) newId else loadFrom
                val taken = from?.let { ProfileData.othersOf(file).remove(it) }
                val own = ProfileData.othersOf(file)[newId]
                when {
                    !keepOwn && !helmet || own == null -> taken ?: JsonObject()
                    taken == null || ProfileData.isEmpty(file, taken) -> own
                    // The drop counters of both, like an answer "Add to this profile"
                    !ProfileData.countsAsOwnData(file) -> ProfileData.merge(file, own, taken)
                    else -> taken
                }
            }
            // The new profile is loaded now, an empty copy of it among the others would only come back later
            files.forEach { file -> ProfileData.othersOf(file).remove(newId) }
            ProfileData.current = newId
            sboData.lastProfileId = if (newId == ProfileData.UNASSIGNED) "" else newId
            fields.zip(trees).map { (field, tree) -> gson.fromJson(tree, field.type) } to (loadFrom == ProfileData.UNASSIGNED && newId != ProfileData.UNASSIGNED)
        }

    /**
     * Replaces the loaded Diana data with the data [change] returns for the profile fields. [change] runs on the data
     * saver thread, so the old data is written first, and its second value is what this function returns.
     */
    private fun <T> swapTrackers(change: (fields: List<Field>, files: List<String>) -> Pair<List<Any>, T>): T {
        val fields = profileFields()
        val files = fields.map { it.getAnnotation(DataField::class.java).fileName }
        dirtyConfigs.removeAll(fields.map { it.name.replaceFirstChar { c -> c.uppercase() } }.toSet() + "SboData")
        // The timers write their playtime into the trackers, so they have to move over to the new ones
        SboTimerManager.beforeTrackerSwap()
        val (loaded, result) = DATA_SAVER_EXECUTOR.submit<Pair<List<Any>, T>> { change(fields, files) }.get()
        fields.zip(loaded).forEach { (field, data) -> field.set(this, data) }
        SboTimerManager.afterTrackerSwap()
        fields.forEach { dirtyConfigs.add(it.name.replaceFirstChar { c -> c.uppercase() }) }
        dirtyConfigs.add("SboData")
        DianaLoot.updateLines()
        DianaMobs.updateLines()
        DianaStats.updateLines()
        MagicFind.updateLines()
        CrownOfAvarice.updateLines()
        return result
    }

    // === CLOUD SYNC ===

    /** Like [exportAll], as JSON trees, so callers can change and print them without parsing text again. */
    fun exportJson(): Map<String, JsonElement> = DataRegistry.entries.associate { entry ->
        @Suppress("UNCHECKED_CAST")
        val typedEntry = entry as ConfigEntry<Any>
        typedEntry.fileName to fileTree(typedEntry.getter(), typedEntry.fileName)
    }

    private fun exportAll(): Map<String, String> = DataRegistry.entries.associate { entry ->
        @Suppress("UNCHECKED_CAST")
        val typedEntry = entry as ConfigEntry<Any>
        typedEntry.fileName to fileTree(typedEntry.getter(), typedEntry.fileName).toString()
    }

    // Main thread only
    fun importAll(files: Map<String, String>) {
        // Other SkyBlock profiles of the imported Diana files, set together with the fields below
        val otherProfiles = mutableMapOf<String, Map<String, JsonObject>>()
        val parsed = this::class.java.declaredFields
            .asSequence()
            .filter { it.isAnnotationPresent(DataField::class.java) }
            .mapNotNull { field ->
                val fileName = field.getAnnotation(DataField::class.java).fileName
                val json = files[fileName] ?: return@mapNotNull null
                val value = when {
                    ProfileData.isProfileFile(fileName) -> {
                        val tree = JsonParser.parseString(json).asJsonObject
                        // Saved by SBO 0.8 or older: it only knows all profiles added up. Profiles on this PC stay as they are.
                        if (!ProfileData.hasProfiles(tree) && (ProfileData.othersOf(fileName).isNotEmpty() || ProfileData.current != ProfileData.UNASSIGNED)) {
                            return@mapNotNull null
                        }
                        val (mine, rest) = ProfileData.splitTree(tree, ProfileData.current)
                        otherProfiles[fileName] = rest
                        gson.fromJson(mine, field.type)
                    }
                    else -> gson.fromJson(json, field.type)
                } ?: throw JsonSyntaxException("${field.name} is empty")
                field to value
            }
            .toList()

        // Snapshot before the swap, the single thread executor backs it up before the next save
        val snapshot = exportAll()
        DATA_SAVER_EXECUTOR.execute { createBackup(dataDir, snapshot) }
        // The timers write their playtime into the trackers, so they have to move over to the restored ones
        SboTimerManager.beforeTrackerSwap()
        parsed.forEach { (field, value) ->
            field.isAccessible = true
            field.set(this, value)
        }
        otherProfiles.forEach { (fileName, rest) -> ProfileData.othersOf(fileName).apply { clear(); putAll(rest) } }
        SboTimerManager.afterTrackerSwap()
        saveAllDataThreaded()
    }

    // === BACKUP ===

    fun backupDir(): File = File(File(FabricLoader.getInstance().configDir.toFile(), dataDir), "backup")

    // snapshot: file name to json, null backs up the current data
    private fun createBackup(modName: String, snapshot: Map<String, String>? = null) {
        try {
            val modConfigDir = File(FabricLoader.getInstance().configDir.toFile(), modName)
            val backupDir = File(modConfigDir, "backup")

            backupDir.mkdirs()
            cleanupBrokenBackups(modName, backupDir)

            val timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT))
            val tempBackupDir = File(backupDir, "SBOBackup_$timestamp")
            tempBackupDir.mkdirs()

            if (snapshot != null) {
                snapshot.forEach { (fileName, json) -> File(tempBackupDir, fileName).writeText(json) }
            } else {
                DataRegistry.entries.forEach { entry ->
                    @Suppress("UNCHECKED_CAST")
                    val typedEntry = entry as ConfigEntry<Any>
                    saveToFolder(tempBackupDir, typedEntry.getter(), typedEntry.fileName)
                }
            }

            if (!tempBackupDir.exists() || tempBackupDir.listFiles()?.isEmpty() == true) {
                throw IOException("Backup temp directory not properly created")
            }

            val zipFile = File(backupDir, "SBOBackup_$timestamp.zip")
            val tempZipFile = File(backupDir, "SBOBackup_$timestamp.zip.part")

            try {
                zipFolder(tempBackupDir, tempZipFile)

                val isValid = tempZipFile.exists() && tempZipFile.length() > 0L

                if (isValid) {
                    if (zipFile.exists()) {
                        zipFile.delete()
                    }
                    try {
                        Files.move(
                            tempZipFile.toPath(),
                            zipFile.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE
                        )
                    } catch (_: AtomicMoveNotSupportedException) {
                        val success = tempZipFile.renameTo(zipFile)
                        if (!success) {
                            throw IOException("Failed to rename temp zip")
                        }
                    }
                } else {
                    SBO.logger.error("[$modName] Backup zip was invalid, deleting temp file.")
                    tempZipFile.delete()
                    return
                }
            } catch (e: Exception) {
                SBO.logger.error("[$modName] Zip creation failed, cleaning up temp zip.", e)
                tempZipFile.delete()
                return
            }

            tempBackupDir.deleteRecursively()
            SBO.logger.info("[$modName] Created new backup: ${zipFile.name}")

            val existingBackups = backupDir.listFiles { file ->
                file.isFile &&
                file.extension == "zip" &&
                file.length() > 0L
            }?.toList().orEmpty()
            if (existingBackups.size > MAX_BACKUPS) {
                val oldestBackup = existingBackups.minByOrNull { it.lastModified() }
                oldestBackup?.let {
                    it.delete()
                    SBO.logger.info("[$modName] Deleted old backup: ${it.name}")
                }
            }
        } catch (e: Exception) {
            SBO.logger.error("[$modName] Error creating backup:", e)
        }
    }

    private fun <T> saveToFolder(folder: File, data: T, fileName: String) {
        writeJsonAtomically(File(folder, fileName), fileTree(data as Any, fileName))
    }

    // === ATOMIC WRITE ===


    /**
     * Writes JSON data to a temporary file, then replaces the original file with it
     * only after the temp file has finished fully writing. Performs atomic move to avoid
     * data loss if crash or power loss during the move.
     * Includes retry logic to handle transient Windows lock errors (AV, indexing, etc.)
     */
    /** @return false when the file could not be written at all */
    private fun writeJsonAtomically(file: File, data: Any, allowDirectWrite: Boolean = true): Boolean {
        // write() records its content after this returns, any other write leaves the file unknown
        lastWritten.remove(file.path)
        val parentDirectory = file.parentFile

        parentDirectory.listFiles { candidate ->
            candidate.name.startsWith("${file.name}.") && candidate.name.endsWith(".tmp")
        }?.forEach(File::delete)

        val tempFile = Files.createTempFile(parentDirectory.toPath(), "${file.name}.", ".tmp")

        BufferedWriter(FileWriter(tempFile.toFile())).use { writer ->
            gson.toJson(data, writer)
        }

        val maxAttempts = 5

        for (attempt in 1..maxAttempts) {
            try {
                try {
                    Files.move(
                        tempFile,
                        file.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    // Hopefully no power loss or crash because non-atomic move here
                    // This code path won't be taken unless outdated OS, weird partition setup or OneDrive (lame)
                    Files.move(
                        tempFile,
                        file.toPath(),
                        StandardCopyOption.REPLACE_EXISTING
                    )
                }
                return true
            } catch (_: IOException) {
                // AccessDeniedException, FileSystemException etc. land here (Windows AV/indexing lock)
                if (attempt < maxAttempts) {
                    try {
                        Thread.sleep(50L * attempt)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                }
            }
        }

        // Give up after retries: try direct write as last resort (not atomic, but better than nothing)
        if (!allowDirectWrite) {
            SBO.logger.warn("[sbo] Could not replace ${file.name}, leaving the previous snapshot in place")
            Files.deleteIfExists(tempFile)
            return false
        }
        SBO.logger.warn("[sbo] Atomic move failed, attempting direct write for ${file.name}")
        try {
            BufferedWriter(FileWriter(file)).use { writer ->
                gson.toJson(data, writer)
            }
            SBO.logger.info("[sbo] Direct write succeeded for ${file.name}")
            return true
        } catch (e: IOException) {
            SBO.logger.error("[sbo] Direct write also failed for ${file.name}", e)
            return false
        } finally {
            // Clean up temp file regardless of direct write outcome
            try {
                Files.deleteIfExists(tempFile)
            } catch (_: IOException) {
            }
        }
    }

    // === ACHIEVEMENTS SPECIAL ===

    private fun loadAchievementsData(modName: String, fileName: String = "sbo_achievements.json"): AchievementsData {
        val modConfigDir = File(FabricLoader.getInstance().configDir.toFile(), modName)
        val dataFile = File(modConfigDir, fileName)
        val defaultData = AchievementsData()

        if (!dataFile.exists()) {
            SBO.logger.info("[$modName] sbo_achievements.json not found. Creating with default data.")
            writeJsonAtomically(dataFile, defaultData)
            return defaultData
        }

        return try {
            val typeToken = object : TypeToken<Map<String, Any>>() {}.type
            val rawData: Map<String, Any> = BufferedReader(FileReader(dataFile)).use { reader ->
                gson.fromJson(reader, typeToken)
            }

            val foundUnlockedIds = mutableSetOf<Int>()
            var needsMigration = false

            // migration 1: id keys ("1": true)
            for ((key, value) in rawData) {
                val id = key.toIntOrNull()
                if (id != null && value is Boolean && value) {
                    foundUnlockedIds.add(id)
                    needsMigration = true
                }
            }

            // migration 2: "unlocked" list ("unlocked": [1, 2, 3])
            val existingUnlockedList = (rawData["unlocked"] as? List<*>)?.mapNotNull {
                (it as? Number)?.toInt() ?: it.toString().toIntOrNull()
            }.orEmpty()

            if (existingUnlockedList.isNotEmpty()) {
                foundUnlockedIds.addAll(existingUnlockedList)
                needsMigration = true
            }

            // migration 3: "achievements" map ("achievements": { "10": true })
            val oldAchievementsMap = rawData["achievements"] as? Map<*, *>
            oldAchievementsMap?.forEach { (key, value) ->
                val id = key.toString().toIntOrNull()
                if (id != null && value == true) {
                    foundUnlockedIds.add(id)
                    needsMigration = true
                }
            }

            if (rawData.containsKey("totalAchievements")) {
                load(modName, fileName, AchievementsData::class.java) { AchievementsData() }
            } else if (needsMigration) {
                SBO.logger.info("[$modName] Legacy achievement format detected. Migrating...")

                val newAchievementsData = AchievementsData()
                foundUnlockedIds.forEach { id ->
                    newAchievementsData.totalAchievements[id] = 1
                }

                writeJsonAtomically(dataFile, newAchievementsData)
                SBO.logger.info("[$modName] Successfully migrated ${foundUnlockedIds.size} achievements.")
                newAchievementsData
            } else {
                load(modName, fileName, AchievementsData::class.java) { AchievementsData() }
            }
        } catch (e: Exception) {
            SBO.logger.error("[$modName] Error reading sbo_achievements.json, resetting to default data.", e)
            try {
                writeJsonAtomically(dataFile, defaultData)
            } catch (saveError: Exception) {
                SBO.logger.error("[$modName] Also failed to save default achievements data", saveError)
            }
            defaultData
        }
    }

    // === HELPER FUNCTIONS ===

    private fun zipFolder(folderToZip: File, zipFilePath: File) {
        ZipOutputStream(FileOutputStream(zipFilePath)).use { zos ->
            val basePath = folderToZip.toPath()

            folderToZip.walk().filter { it.isFile }.forEach { file ->
                val entryName = basePath.relativize(file.toPath()).toString()

                zos.putNextEntry(ZipEntry(entryName))

                FileInputStream(file).use { fis ->
                    fis.copyTo(zos)
                }

                zos.closeEntry()
            }
        }
    }

    private fun cleanupBrokenBackups(modName: String, backupDir: File) {
        val files = backupDir.listFiles() ?: return

        val grouped = files.groupBy { file ->
            when {
                file.name.endsWith(".zip") -> file.name.removeSuffix(".zip")
                file.name.endsWith(".zip.part") -> file.name.removeSuffix(".zip.part")
                file.isDirectory -> file.name
                else -> file.name
            }
        }

        grouped.forEach { (base, group) ->
            val zip = group.find { it.isFile && it.name == "$base.zip" }
            val part = group.find { it.isFile && it.name == "$base.zip.part" }
            val folder = group.find { it.isDirectory && it.name == base }

            val zipInvalid = zip != null && zip.length() == 0L
            val zipMissing = zip == null
            val folderExists = folder != null

            try {
                when {
                    part != null -> {
                        SBO.logger.warn("[$modName] Removing leftover .part for $base")
                        part.delete()
                    }

                    zipInvalid -> {
                        SBO.logger.warn("[$modName] Removing empty/corrupt zip for $base")
                        zip.delete()
                        if (folderExists) folder.deleteRecursively()
                    }

                    zipMissing && folderExists -> {
                        SBO.logger.warn("[$modName] Removing orphan folder for $base (no zip)")
                        folder.deleteRecursively()
                    }
                }
            } catch (e: Exception) {
                SBO.logger.error("[$modName] Failed cleanup for backup $base", e)
            }
        }
    }

    fun saveTrackerData() {
        save(::dianaTrackerTotalData)
        save(::dianaTrackerSessionData)
        save(::dianaTrackerMayorData)
    }
}

private val recoveryFileName = Regex("[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}\\.json")

internal fun pendingChainFiles(folder: File, onDelete: (File) -> Unit = {}): List<File> {
    @Suppress("NoWallClockTime") // File.lastModified() uses the system clock without TimeUtil’s NTP correction.
    val cutoff = System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(30)
    return folder.listFiles().orEmpty().filter { file ->
        if (!file.isFile || !recoveryFileName.matches(file.name)) return@filter false
        if (file.lastModified() >= cutoff) return@filter true
        if (file.delete()) onDelete(file)
        false
    }
}
