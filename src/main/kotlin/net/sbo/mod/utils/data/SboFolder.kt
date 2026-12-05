package net.sbo.mod.utils.data

import com.google.gson.JsonParser
import net.fabricmc.loader.api.FabricLoader
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.TickScheduler
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import org.slf4j.LoggerFactory
import java.io.File
import java.io.IOException
import java.nio.file.*
import java.nio.file.attribute.BasicFileAttributes
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Where SBO keeps its files.
 *
 * ```
 * config/sbo/
 *   sounds/              custom sound files, shared by all accounts on this PC
 *   config.jsonc         settings (/sbo config), the same for every account on this game, see Settings
 *   sbocustomizer.json   the five shared SBO Customizer presets and the selected slot
 *   themes/              own themes, the same for every account, see SboThemes
 *   chunk-cache/         saved chunks of the Chunk Cache, one folder per server, see ChunkCacheDisk
 *   migration-backups/   files SBO moved out of config/sbo, one folder per move, see tidy
 *     account-folders/   the files from before the account folders
 *       files.zip        those files as an older SBO left them, the accounts get their copy from here
 *       README.txt       how to get them back for a downgrade
 *       accounts.txt     the accounts that get a copy, one UUID per line
 *       copied.txt       the accounts that got it, one UUID per line
 *     leftovers-<time>/  files an older SBO wrote into config/sbo after the update (files.zip and README.txt)
 *     account-settings/  the settings and own themes the account folders had before they were shared again
 *                        (files.zip and README.txt), see shareSettings
 *   <uuid>/              one folder per Minecraft account (UUID without dashes, lower case)
 *     *.json             trackers, achievements, overlays and the rest of the mod data, see DataManager
 *     alpha/             copies of the gameplay data while playing on the Alpha Network
 *     backup/            zipped backups of the data files
 * ```
 *
 * A new account on the same PC starts like a fresh install, so its trackers, BPH reports and cloud save never mix
 * with the other accounts. The files of older versions go to the accounts that used SBO on this PC before, see
 * [migrate]. Small per account values that must not be shared through a config folder (SBO key, cloud keys) are in
 * `<game dir>/.sbo` instead, see LocalStore.
 */
object SboFolder {
    private val logger = LoggerFactory.getLogger("sbo")
    private val configDir: Path get() = FabricLoader.getInstance().configDir

    /** `config/sbo`, very old versions used `config/SBO`. */
    val root: Path by lazy { normalizeConfigDir("sbo", configDir, "SBO", "sbo", isCaseSensitive(configDir)) }

    /** The account whose files are loaded: the one SBO was started with, or the one an account switcher changed to. */
    @Volatile var uuid: String = ""
        private set

    /** Set by migrate(), it is config/sbo itself for this session when the account folder could not be made. */
    private var accountDir: Path? = null

    /** Saved chunks of the Chunk Cache, the same for every account on this game: `config/sbo/chunk-cache`. */
    val chunkCache: Path get() = root.resolve(CHUNK_CACHE)

    /** Settings and own themes, the same for every account on this game: `config/sbo`. */
    val shared: Path get() = root

    /** Folder of the account whose files are loaded, `config/sbo/<uuid>`. */
    val account: Path get() = accountDir ?: root.resolve(uuid).also { accountDir = it }

    /** [account] relative to the config folder, for the data files and messages in chat. */
    val accountRelative: String get() = configDir.relativize(account).toString().replace(File.separatorChar, '/')

    /** Whether this account got a copy of the files of older versions, or uses config/sbo itself because its folder could not be made. */
    fun ownsLegacyFiles(): Boolean = account == root || ownsLegacyFiles(root, uuid)

    internal fun ownsLegacyFiles(root: Path, uuid: String): Boolean = uuid in uuidsIn(accountFolders(root).resolve(COPIED))

    private fun uuidsIn(file: Path): Set<String> =
        runCatching { Files.readAllLines(file).map { it.trim() }.filter { it.isNotEmpty() }.toSet() }.getOrDefault(emptySet())

    private fun addUuid(file: Path, uuid: String) {
        Files.writeString(file, (uuidsIn(file) + uuid).joinToString("\n"))
    }

    /** Whether the logged in account is still the one whose files are loaded, account switcher mods can change it (see AccountSwitch). */
    fun sameAccount(): Boolean = runCatching { Player.accountUuid() == uuid }.getOrDefault(false)

    private var switchNoticeShown = false

    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) {
        if (switchNoticeShown || sameAccount()) return
        switchNoticeShown = true
        // Right at the world change there is no player yet to show the message to
        TickScheduler.sleep(NOTICE_DELAY_MS) {
            Chat.chat("§6[SBO] §eYou switched Minecraft accounts in a world. Go back to the main menu to load the SBO settings and data of this account. Until then SBO does not send your Diana stats or sync with the cloud.")
        }
    }

    private const val NOTICE_DELAY_MS = 5_000L

    /** Stays in config/sbo for all accounts. */
    private const val SOUNDS = "sounds"
    private const val CONFIG = "config.jsonc"
    const val CUSTOMIZER_PRESETS = "sbocustomizer.json"
    private const val THEMES = "themes"
    private const val CHUNK_CACHE = "chunk-cache"
    /** One folder per move of files out of config/sbo, each with the files as a zip and a README on getting them back. */
    private const val MIGRATIONS = "migration-backups"
    /** The move into the account folders, its zip is where the accounts get their copy of the old files from. */
    private const val ACCOUNT_FOLDERS = "account-folders"
    /** The settings and own themes of the account folders, from when they were kept per account. */
    private const val ACCOUNT_SETTINGS = "account-settings"
    private const val FILES_ZIP = "files.zip"
    private const val README = "README.txt"
    /** The accounts that get a copy of the old files and the accounts that got it, one UUID per line. */
    private const val ACCOUNTS = "accounts.txt"
    private const val COPIED = "copied.txt"
    /** Where 0.8.1-beta.3 kept those two lists, directly in config/sbo. */
    private const val OLD_COPIED = "legacy-owner.txt"
    private const val OLD_ACCOUNTS = "legacy-accounts.txt"
    private val ACCOUNT_FOLDER = Regex("[0-9a-f]{32}")

    private fun accountFolders(root: Path): Path = root.resolve(MIGRATIONS).resolve(ACCOUNT_FOLDERS)

    /**
     * Before the account folders everything was directly in `config/sbo`. Those files go into a zip in
     * `migration-backups/account-folders` (see [tidy]), and the accounts that used them get a copy:
     * - only this account (or no account at all) used SBO on this PC before: it gets a copy at this start
     * - more accounts used SBO here ([knownAccounts]): every one of them gets a copy at its first start, even though
     *   the trackers were shared between them before
     * Accounts that never used SBO here start empty. Nothing in the account folders is changed by an older version, so
     * a downgrade and a new update lose nothing of the account data. Has to run before the settings and data load.
     */
    fun migrate() {
        uuid = Player.accountUuid()
        accountDir = migrate(root, uuid) { knownAccounts(root, FabricLoader.getInstance().gameDir) }
        runCatching { shareSettings(root) }.onFailure { logger.error("[sbo] Could not move the settings of an account folder to config/sbo", it) }
    }

    /** Points to the folder of the account that is logged in now, handing out the old files like at a start. See AccountSwitch. */
    internal fun switchAccount() {
        uuid = Player.accountUuid()
        accountDir = migrate(root, uuid) { knownAccounts(root, FabricLoader.getInstance().gameDir) }
    }

    /**
     * Returns the folder this session uses: the account folder, or [root] itself when it could not be made.
     * [knownAccounts] are the accounts that used SBO on this PC before the account folders.
     */
    internal fun migrate(root: Path, uuid: String, knownAccounts: () -> Set<String> = { emptySet() }): Path {
        val target = root.resolve(uuid)
        return try {
            Files.createDirectories(root)
            // A failed clean up leaves the old files where they are, the next start tries again
            runCatching { tidy(root, uuid, knownAccounts) }.onFailure { logger.error("[sbo] Could not move the old SBO files out of config/sbo", it) }
            if (Files.isDirectory(target)) return target
            // A copy that a crash left half done is made again
            root.resolve("$uuid.copying").takeIf { Files.exists(it) }?.let { deleteRecursively("sbo", it) }

            val migration = accountFolders(root)
            if (uuid in uuidsIn(migration.resolve(ACCOUNTS)) && uuid !in uuidsIn(migration.resolve(COPIED))) {
                // A failed copy starts this account empty, the zip stays for the next start
                runCatching { copyLegacy(root, migration.resolve(FILES_ZIP), uuid) }
                    .onSuccess { addUuid(migration.resolve(COPIED), uuid) }
                    .onFailure {
                        logger.error("[sbo] Could not copy the old SBO files for this account, it starts empty", it)
                        root.resolve("$uuid.copying").takeIf { Files.exists(it) }?.let { dir ->
                            try {
                                deleteRecursively("sbo", dir)
                            } catch (e: IOException) {
                                logger.warn("[sbo] Could not delete the unfinished copy $dir, the next start tries again", e)
                            }
                        }
                    }
            }
            Files.createDirectories(target)
            target
        } catch (e: Exception) {
            if (Files.isDirectory(target)) return target
            logger.error("[sbo] Could not make the SBO folder of this account, using config/sbo for now", e)
            root
        }
    }

    /**
     * Keeps config/sbo to what every account shares. Everything else there is from an SBO version before the account
     * folders and goes into a zip with a README in `migration-backups`. The first time those are the files the accounts
     * get their copy from, and who gets one is decided here, once. Files an older SBO writes there later (a downgrade)
     * belong to nobody and go into a folder of their own.
     */
    private fun tidy(root: Path, uuid: String, knownAccounts: () -> Set<String>) {
        val old = legacyFiles(root)
        val migration = accountFolders(root)
        val oldLists = listOf(OLD_COPIED, OLD_ACCOUNTS).map { root.resolve(it) }.filter { Files.exists(it) }
        if (!Files.isDirectory(migration) && (oldLists.isNotEmpty() || !hasAccountFolders(root))) {
            val (accounts, copied) = when {
                // 0.8.1-beta.3 decided already and kept its lists in config/sbo
                oldLists.isNotEmpty() -> uuidsIn(root.resolve(OLD_ACCOUNTS)) to uuidsIn(root.resolve(OLD_COPIED))
                // A fresh install: this account counts as the one with the old files, e.g. for a cloud save from before
                old.isEmpty() -> emptySet<String>() to setOf(uuid)
                else -> {
                    val known = knownAccounts()
                    (if ((known - uuid).isEmpty()) setOf(uuid) else known) to emptySet()
                }
            }
            archive(root, migration, old, accountFoldersReadme(old.isNotEmpty(), date())) { dir ->
                Files.writeString(dir.resolve(ACCOUNTS), accounts.joinToString("\n"))
                Files.writeString(dir.resolve(COPIED), copied.joinToString("\n"))
            }
            oldLists.forEach { Files.deleteIfExists(it) }
        } else if (old.isNotEmpty()) {
            val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
            archive(root, root.resolve(MIGRATIONS).resolve("leftovers-$time"), old, leftoversReadme(date()))
        }
    }

    private fun hasAccountFolders(root: Path): Boolean = Files.list(root).use { entries ->
        entries.anyMatch { Files.isDirectory(it) && ACCOUNT_FOLDER.matches(it.fileName.toString()) }
    }

    /**
     * Makes [dir] with [files] as a zip and a README, then deletes the files from config/sbo. The folder is built next
     * to its place and only then renamed, so a crash never leaves one that looks done while the files are missing.
     */
    private fun archive(root: Path, dir: Path, files: List<Path>, readme: String, extra: (Path) -> Unit = {}) {
        val building = dir.resolveSibling("${dir.fileName}.making")
        if (Files.exists(building)) deleteRecursively("sbo", building)
        Files.createDirectories(building)
        if (files.isNotEmpty()) zip(root, files, building.resolve(FILES_ZIP))
        Files.writeString(building.resolve(README), readme.replace("\n", System.lineSeparator()))
        extra(building)
        Files.move(building, dir)
        files.forEach { if (Files.isDirectory(it)) deleteRecursively("sbo", it) else Files.deleteIfExists(it) }
        if (files.isNotEmpty()) logger.info("[sbo] Moved old SBO files into $dir")
    }

    private fun zip(root: Path, files: List<Path>, target: Path) {
        Files.newOutputStream(target).use { out ->
            ZipOutputStream(out).use { zos ->
                files.forEach { top ->
                    Files.walk(top).use { paths ->
                        paths.filter { Files.isRegularFile(it) }.forEach { file ->
                            zos.putNextEntry(ZipEntry(root.relativize(file).toString().replace(File.separatorChar, '/')))
                            Files.copy(file, zos)
                            zos.closeEntry()
                        }
                    }
                }
            }
        }
    }

    /**
     * Unpacked next to the account folder first, so a crash never leaves half a copy as the account's data. The old
     * backups stay in the zip only.
     */
    private fun copyLegacy(root: Path, zip: Path, uuid: String) {
        val copying = root.resolve("$uuid.copying")
        Files.createDirectories(copying)
        if (Files.exists(zip)) {
            ZipFile(zip.toFile()).use { archive ->
                archive.entries().asSequence().filter { !it.isDirectory && !it.name.startsWith("backup/") }.forEach { entry ->
                    val to = copying.resolve(entry.name).normalize()
                    if (!to.startsWith(copying)) return@forEach
                    Files.createDirectories(to.parent)
                    archive.getInputStream(entry).use { Files.copy(it, to) }
                }
            }
        }
        Files.move(copying, root.resolve(uuid))
        logger.info("[sbo] Copied the SBO files from before the account folders into ${root.resolve(uuid)}")
    }

    private fun date(): String = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))

    private fun accountFoldersReadme(withFiles: Boolean, date: String): String = if (withFiles) {
        """
        |On $date SBO gave every Minecraft account its own folder in config/sbo.
        |files.zip holds your SBO files from before that.
        |
        |To go back to an older SBO version:
        |1. Close Minecraft.
        |2. Unzip files.zip into config/sbo.
        |3. Start Minecraft with the older SBO version.
        |
        |Please leave this folder here, SBO still needs it.
        |""".trimMargin()
    } else {
        """
        |Since $date every Minecraft account has its own SBO folder in config/sbo.
        |There were no older SBO files on this PC, so there is nothing to restore.
        |
        |Please leave this folder here, SBO still needs it.
        |""".trimMargin()
    }

    private fun accountSettingsReadme(date: String): String =
        """
        |On $date SBO made the settings and own themes the same for every Minecraft account again.
        |files.zip holds the ones each account folder had before. The newest settings of them are in config/sbo now.
        |
        |To use them with an older SBO version that keeps settings per account:
        |1. Close Minecraft.
        |2. Unzip files.zip into config/sbo.
        |3. Start Minecraft with the older SBO version.
        |""".trimMargin()

    private fun leftoversReadme(date: String): String =
        """
        |On $date SBO found files of an older SBO version in config/sbo and moved them into files.zip.
        |Your account folders were not changed.
        |
        |To use these files with the older SBO version again:
        |1. Close Minecraft.
        |2. Unzip files.zip into config/sbo.
        |3. Start Minecraft with the older SBO version.
        |""".trimMargin()

    /**
     * Accounts that used SBO on this PC before the account folders: the ones in `<game dir>/.sbo` (SBO key, cloud keys,
     * saved menus per `uuid:profile`) and in the old SBO Data (cloud sync state and customizer access per account).
     */
    internal fun knownAccounts(root: Path, gameDir: Path): Set<String> {
        val found = mutableSetOf<String>()
        fun keysOf(file: Path, vararg objects: String) = runCatching {
            val json = JsonParser.parseString(Files.readString(file)).asJsonObject
            val maps = if (objects.isEmpty()) listOf(json) else objects.mapNotNull { json.getAsJsonObject(it) }
            maps.flatMap { it.keySet() }
        }.getOrDefault(emptyList())
        val store = gameDir.resolve(".sbo")
        if (Files.isDirectory(store)) {
            Files.list(store).use { files -> files.filter { it.fileName.toString().endsWith(".json") }.toList() }
                .forEach { file -> keysOf(file).forEach { found += it.substringBefore(':') } }
        }
        keysOf(root.resolve("SboData.json"), "cloudSync", "customizerAccess", "badgeAccess").forEach { found += it }
        return found.map { it.replace("-", "").lowercase() }.filter { ACCOUNT_FOLDER.matches(it) }.toSet()
    }

    private fun legacyFiles(root: Path): List<Path> = Files.list(root).use { files ->
        files.filter { !isShared(it.fileName.toString()) }.toList()
    }

    /**
     * Account folders and their unfinished copies are skipped too, and hidden files like the .DS_Store of macOS,
     * which an older SBO never wrote. The lists of 0.8.1-beta.3 move on their own.
     */
    private fun isShared(name: String) =
        name == SOUNDS || name == MIGRATIONS || name == OLD_COPIED || name == OLD_ACCOUNTS || name.startsWith(".") ||
        name == THEMES || name == CHUNK_CACHE || name.startsWith(CONFIG) ||
        name == CUSTOMIZER_PRESETS || name == "$CUSTOMIZER_PRESETS.before-presets" ||
        ACCOUNT_FOLDER.matches(name.substringBefore('.'))

    /**
     * Settings and own themes were kept per account for a while. The newest settings of an account folder become the
     * shared ones when they are newer than those in config/sbo (an update, or an older version that ran in between),
     * and own themes are copied over unless a theme of that name is there already. Then they leave the account folders
     * for a zip in `migration-backups`, nothing reads them there anymore.
     */
    internal fun shareSettings(root: Path) {
        if (!Files.isDirectory(root)) return
        val accounts = Files.list(root).use { dirs ->
            dirs.filter { Files.isDirectory(it) && ACCOUNT_FOLDER.matches(it.fileName.toString()) }.toList()
        }
        val sharedPresets = root.resolve(CUSTOMIZER_PRESETS)
        if (Files.notExists(sharedPresets)) {
            val latest = accounts.map { it.resolve(CUSTOMIZER_PRESETS) }.filter { Files.isRegularFile(it) }
                .maxByOrNull { Files.getLastModifiedTime(it) }
            if (latest != null) {
                val temp = Files.createTempFile(root, ".sbocustomizer-", ".tmp")
                try {
                    Files.copy(latest, temp, StandardCopyOption.REPLACE_EXISTING)
                    Files.move(temp, sharedPresets)
                } finally {
                    Files.deleteIfExists(temp)
                }
            }
        }
        val shared = root.resolve(CONFIG)
        val newest = accounts.map { it.resolve(CONFIG) }.filter { Files.isRegularFile(it) }.maxByOrNull { Files.getLastModifiedTime(it) }
        if (newest != null && (!Files.exists(shared) || Files.getLastModifiedTime(newest) > Files.getLastModifiedTime(shared))) {
            Files.copy(newest, shared, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
            logger.info("[sbo] Settings of $newest are now the settings of every account")
        }
        accounts.map { it.resolve(THEMES) }.filter { Files.isDirectory(it) }.forEach { themes ->
            Files.list(themes).use { files -> files.filter { Files.isRegularFile(it) }.toList() }.forEach { theme ->
                val target = root.resolve(THEMES).resolve(theme.fileName.toString())
                if (!Files.exists(target)) {
                    Files.createDirectories(target.parent)
                    Files.copy(theme, target)
                }
            }
        }
        val settings = accounts.flatMap { account ->
            Files.list(account).use { files ->
                files.filter { it.fileName.toString().let { name -> name.startsWith("config.") || name == THEMES } }.toList()
            }
        }
        if (settings.isEmpty()) return
        val migrations = root.resolve(MIGRATIONS)
        val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
        val dir = migrations.resolve(ACCOUNT_SETTINGS).takeUnless { Files.exists(it) } ?: migrations.resolve("$ACCOUNT_SETTINGS-$time")
        Files.createDirectories(migrations)
        archive(root, dir, settings, accountSettingsReadme(date()))
    }

    // === FOLDER NAME CASE ===

    private fun isCaseSensitive(baseDir: Path): Boolean {
        val tempDir = try {
            Files.createTempDirectory(baseDir, "case_test_")
        } catch (_: IOException) {
            return true
        }

        val fileName = "test_${System.nanoTime()}"
        val upper = tempDir.resolve(fileName.uppercase())
        val lower = tempDir.resolve(fileName.lowercase())

        return try {
            Files.createFile(upper)
            !Files.exists(lower)
        } catch (_: IOException) {
            true
        } finally {
            try { Files.deleteIfExists(upper) } catch (_: IOException) {}
            try { Files.deleteIfExists(lower) } catch (_: IOException) {}
            try { Files.deleteIfExists(tempDir) } catch (_: IOException) {}
        }
    }

    /**
     * Whether [dir] holds an entry with exactly this name, upper and lower case included. A folder listing gives the
     * names as they are on disk on every system, unlike resolving the path, which matches any case on Windows and macOS.
     */
    internal fun hasEntryNamed(dir: Path, name: String): Boolean =
        Files.isDirectory(dir) && Files.list(dir).use { entries -> entries.anyMatch { it.fileName.toString() == name } }

    internal fun normalizeConfigDir(modName: String, baseDir: Path, oldName: String, newName: String, caseSensitive: Boolean): Path {
        val oldDir = baseDir.resolve(oldName)
        val newDir = baseDir.resolve(newName)

        try {
            if (caseSensitive) {
                if (Files.isDirectory(oldDir)) {
                    Files.createDirectories(newDir)
                    val success = mergeDirectories(modName, oldDir, newDir)
                    cleanupIfSafe(modName, oldDir, success)
                    logger.info("[$modName] Merged config folder from $oldDir to $newDir (case-sensitive FS)")
                }
            } else {
                // Windows and macOS: "SBO" and "sbo" are the same folder. Only a folder that is really still called
                // "SBO" gets renamed, otherwise every start would move the whole folder away and back.
                if (hasEntryNamed(baseDir, oldName)) {
                    try {
                        if (Files.exists(newDir) && !Files.isSameFile(oldDir, newDir)) {
                            if (!Files.isDirectory(newDir)) {
                                logger.error("[$modName] Expected directory but found file: $newDir")
                                error("$newDir is a file but supposed to be a directory")
                            }
                            val success = mergeDirectories(modName, oldDir, newDir)
                            cleanupIfSafe(modName, oldDir, success)
                            logger.info("[$modName] Merged config folder from $oldDir to $newDir (case-insensitive FS)")
                        } else {
                            val tempDir = Files.createTempDirectory(baseDir, "${newName}_tmp_")
                            Files.delete(tempDir)
                            try {
                                Files.move(oldDir, tempDir)
                                Files.move(tempDir, newDir)
                                logger.info("[$modName] Renamed config folder from $oldDir to $newDir")
                            } catch (e: IOException) {
                                logger.error("[$modName] Failed during rename via temp dir", e)
                                if (Files.exists(tempDir)) {
                                    try {
                                        if (!Files.exists(oldDir)) {
                                            Files.move(tempDir, oldDir)
                                        } else {
                                            val rollbackSuccess = mergeDirectories(modName, tempDir, oldDir)
                                            if (rollbackSuccess && isEffectivelyEmpty(tempDir)) {
                                                deleteRecursively(modName, tempDir)
                                            } else {
                                                logger.warn("[$modName] Rollback incomplete, not deleting $tempDir")
                                            }
                                        }
                                    } catch (rollbackError: IOException) {
                                        logger.warn("[$modName] Rollback failed for $tempDir", rollbackError)
                                    }
                                }
                                throw e
                            }
                        }
                    } catch (e: IOException) {
                        logger.warn("[$modName] Failed to normalize case for $oldDir", e)
                    }
                }
            }
        } catch (e: IOException) {
            logger.error("[$modName] Failed to normalize config directory: ${e.message}", e)
        }

        return newDir
    }

    private fun mergeDirectories(modName: String, from: Path, to: Path): Boolean {
        var success = true

        Files.walkFileTree(from, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                val targetDir = to.resolve(from.relativize(dir))
                try {
                    Files.createDirectories(targetDir)
                } catch (e: IOException) {
                    logger.error("[$modName] Failed to create directory: $targetDir", e)
                    success = false
                }
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                val targetFile = to.resolve(from.relativize(file))
                try {
                    if (!Files.exists(targetFile)) {
                        Files.move(file, targetFile)
                    } else {
                        logger.warn("[$modName] Skipping existing file: $targetFile")
                    }
                } catch (e: IOException) {
                    logger.error("[$modName] Failed to move file: $file", e)
                    success = false
                }
                return FileVisitResult.CONTINUE
            }
        })

        return success
    }

    private fun isEffectivelyEmpty(dir: Path): Boolean {
        if (!Files.isDirectory(dir)) return true

        Files.newDirectoryStream(dir).use { stream ->
            for (path in stream) {
                if (!Files.isDirectory(path) || !isEffectivelyEmpty(path)) {
                    return false
                }
            }
        }

        return true
    }

    private fun deleteRecursively(modName: String, dir: Path) {
        Files.walkFileTree(dir, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                try {
                    Files.deleteIfExists(file)
                } catch (e: IOException) {
                    logger.error("[$modName] Failed to delete file: $file", e)
                }
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                try {
                    Files.deleteIfExists(dir)
                } catch (e: IOException) {
                    logger.error("[$modName] Failed to delete directory: $dir", e)
                }
                return FileVisitResult.CONTINUE
            }
        })
    }

    private fun cleanupIfSafe(modName: String, dir: Path, success: Boolean) {
        if (success) {
            if (isEffectivelyEmpty(dir)) {
                deleteRecursively(modName, dir)
                logger.info("[$modName] Cleaned up leftover $dir safely")
            } else {
                logger.info("[$modName] Migration succeeded but not cleaning up $dir due to leftover files.")
            }
        } else {
            logger.warn("[$modName] Migration failed, not deleting $dir")
        }
    }
}
