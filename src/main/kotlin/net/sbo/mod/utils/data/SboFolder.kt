package net.sbo.mod.utils.data

import com.google.gson.JsonParser
import net.fabricmc.loader.api.FabricLoader
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.chat.Chat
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
import java.util.zip.ZipOutputStream

/**
 * Where SBO keeps its files.
 *
 * ```
 * config/sbo/
 *   sounds/              custom sound files, shared by all accounts on this PC
 *   *.json, config.jsonc, backup/, themes/...
 *                        the files of SBO versions before the account folders, left as they were (see migrate),
 *                        so an older SBO still finds them after a downgrade. Newer versions never write them.
 *   legacy-accounts.txt  the accounts that get a copy of those old files, one UUID per line
 *   legacy-owner.txt     the accounts that got their copy, one UUID per line
 *   <uuid>/              one folder per Minecraft account (UUID without dashes, lower case)
 *     config.jsonc       settings, see Settings
 *     *.json             trackers, achievements, overlays and the rest of the mod data, see DataManager
 *     alpha/             copies of the gameplay data while playing on the Alpha Network
 *     backup/            zipped backups of the data files
 *     themes/            own themes, see SboThemes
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

    /** Folder of the account whose files are loaded, `config/sbo/<uuid>`. */
    val account: Path get() = accountDir ?: root.resolve(uuid).also { accountDir = it }

    /** [account] relative to the config folder, for the data files and messages in chat. */
    val accountRelative: String get() = configDir.relativize(account).toString().replace(File.separatorChar, '/')

    /** Whether this account got a copy of the files of older versions, or uses config/sbo itself because its folder could not be made. */
    fun ownsLegacyFiles(): Boolean = account == root || ownsLegacyFiles(root, uuid)

    internal fun ownsLegacyFiles(root: Path, uuid: String): Boolean = uuid in owners(root)

    private fun owners(root: Path): Set<String> = uuidsIn(root.resolve(OWNER_FILE))

    private fun uuidsIn(file: Path): Set<String> =
        runCatching { Files.readAllLines(file).map { it.trim() }.filter { it.isNotEmpty() }.toSet() }.getOrDefault(emptySet())

    private fun addOwner(root: Path, uuid: String) {
        Files.writeString(root.resolve(OWNER_FILE), (owners(root) + uuid).joinToString("\n"))
    }

    /** Whether the logged in account is still the one whose files are loaded, account switcher mods can change it (see AccountSwitch). */
    fun sameAccount(): Boolean = runCatching { Player.accountUuid() == uuid }.getOrDefault(false)

    private var switchNoticeShown = false

    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) {
        if (switchNoticeShown || sameAccount()) return
        switchNoticeShown = true
        Chat.chat("§6[SBO] §eYou switched Minecraft accounts in a world. Go back to the main menu to load the SBO settings and data of this account. Until then SBO does not send your Diana stats or sync with the cloud.")
    }

    /** Stays in config/sbo for all accounts. */
    private const val SOUNDS = "sounds"
    private const val OWNER_FILE = "legacy-owner.txt"
    private const val LEGACY_ACCOUNTS = "legacy-accounts.txt"
    private val ACCOUNT_FOLDER = Regex("[0-9a-f]{32}")

    /**
     * Before the account folders everything was directly in `config/sbo`. Those files stay there as they are, so an
     * older SBO version still finds them after a downgrade, and the accounts that used them get a copy:
     * - only this account (or no account at all) used SBO on this PC before: it gets a copy at this start
     * - more accounts used SBO here ([knownAccounts]): every one of them gets a copy at its first start, even though
     *   the trackers were shared between them before
     * Accounts that never used SBO here start empty. Nothing in the account folders is changed by an older version, so
     * a downgrade and a new update lose nothing of the account data. Has to run before the settings and data load.
     */
    fun migrate() {
        uuid = Player.accountUuid()
        accountDir = migrate(root, uuid) { knownAccounts(root, FabricLoader.getInstance().gameDir) }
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
        if (Files.isDirectory(target)) return target
        return try {
            Files.createDirectories(root)
            // A copy that a crash left half done is made again
            root.resolve("$uuid.copying").takeIf { Files.exists(it) }?.let { deleteRecursively("sbo", it) }

            // The first start after the update decides who gets the old files, later starts only hand them out
            if (!Files.exists(root.resolve(OWNER_FILE))) {
                if (legacyFiles(root).isEmpty()) {
                    // A fresh install: nobody takes files that an older SBO writes here later
                    Files.writeString(root.resolve(OWNER_FILE), uuid)
                } else {
                    val known = knownAccounts()
                    backupLegacy(root)
                    Files.writeString(root.resolve(LEGACY_ACCOUNTS), (if ((known - uuid).isEmpty()) setOf(uuid) else known).joinToString("\n"))
                    Files.writeString(root.resolve(OWNER_FILE), "")
                }
            }
            if (uuid in uuidsIn(root.resolve(LEGACY_ACCOUNTS)) && uuid !in owners(root)) {
                // A failed copy starts this account empty, the old files stay in config/sbo for the next start
                runCatching { copyLegacy(root, uuid) }
                    .onSuccess { addOwner(root, uuid) }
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
     * Copied next to the account folder first, so a crash never leaves half a copy as the account's data. The old
     * backups stay in config/sbo/backup only.
     */
    private fun copyLegacy(root: Path, uuid: String) {
        val copying = root.resolve("$uuid.copying")
        Files.createDirectories(copying)
        legacyFiles(root).filter { it.fileName.toString() != "backup" }.forEach { top ->
            Files.walk(top).use { paths ->
                paths.forEach { from ->
                    val to = copying.resolve(root.relativize(from).toString())
                    if (Files.isDirectory(from)) Files.createDirectories(to) else Files.copy(from, to)
                }
            }
        }
        Files.move(copying, root.resolve(uuid))
        logger.info("[sbo] Copied the SBO files from before the account folders into ${root.resolve(uuid)}")
    }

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
     * which an older SBO never wrote.
     */
    private fun isShared(name: String) =
        name == SOUNDS || name == OWNER_FILE || name == LEGACY_ACCOUNTS || name.startsWith(".") ||
            ACCOUNT_FOLDER.matches(name.substringBefore('.'))

    /**
     * One zip of the old files in their backup folder, from before the first copy. Older backups are not zipped again.
     */
    private fun backupLegacy(root: Path) {
        val files = legacyFiles(root).filter { it.fileName.toString() != "backup" }
        val backupDir = Files.createDirectories(root.resolve("backup"))
        val timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
        Files.newOutputStream(backupDir.resolve("SBOBackup_$timestamp.zip")).use { out ->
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
