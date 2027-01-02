package net.sbo.mod.utils.data

import com.google.gson.JsonObject
import net.sbo.mod.config.Config
import net.fabricmc.loader.api.FabricLoader
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.TickScheduler
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import org.slf4j.LoggerFactory
import java.io.File
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.file.*
import java.nio.file.attribute.BasicFileAttributes
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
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
 *   .sbocustomizer-letters.json   the own looks of single letters of these presets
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
    private val temporaryName = Regex("sbo_tmp_[0-9]+")
    private val logger = LoggerFactory.getLogger("sbo")
    private val configDir: Path get() = FabricLoader.getInstance().configDir

    /** `config/sbo`, very old versions used `config/SBO`. */
    val root: Path by lazy { normalizeConfigDir(configDir) }

    /** The account whose files are loaded: the one SBO was started with, or the one an account switcher changed to. */
    @Volatile var uuid: String = ""
        private set

    /** Saved chunks of the Chunk Cache, the same for every account on this game: `config/sbo/chunk-cache`. */
    val chunkCache: Path get() = root.resolve(CHUNK_CACHE)

    /** Settings and own themes, the same for every account on this game: `config/sbo`. */
    val shared: Path get() = root

    /** Folder of the account whose files are loaded, `config/sbo/<uuid>`. */
    val account: Path get() = root.resolve(uuid)

    /** [account] relative to the config folder, for the data files and messages in chat. */
    val accountRelative: String get() = configDir.relativize(account).toString().replace(File.separatorChar, '/')

    /** Whether this account got a copy of the files of older versions. */
    fun ownsLegacyFiles(): Boolean = ownsLegacyFiles(root, uuid)

    internal fun ownsLegacyFiles(root: Path, uuid: String): Boolean =
        uuid in optionalUuids(accountFolders(root).resolve(COPIED))

    private fun optionalUuids(file: Path): Set<String> = if (Files.notExists(file)) emptySet() else uuidsIn(file)

    private fun uuidsIn(file: Path): Set<String> =
        Files.readAllLines(file).map { it.trim() }.filter { it.isNotEmpty() }.toSet()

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
    /** The setting presets, see Config.saveAs. */
    private const val PRESETS = "configs"
    const val CUSTOMIZER_PRESETS = "sbocustomizer.json"
    /** Hidden, because versions before it move every file they do not know out of this folder. They leave hidden ones alone. */
    const val CUSTOMIZER_LETTERS = ".sbocustomizer-letters.json"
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
        switchAccount()
        shareSettings(root)
    }

    /** Publish the new account only after its folder is ready. A failed switch keeps the previous save destination. */
    internal fun switchAccount() {
        val next = Player.accountUuid()
        migrate(root, next) { knownAccounts(root, FabricLoader.getInstance().gameDir) }
        uuid = next
    }

    // Files.list and Files.walk can wrap failures encountered while iterating.
    private inline fun cleanup(description: String, action: () -> Unit) {
        try {
            action()
        } catch (e: IOException) {
            logger.warn("[sbo] Could not $description", e)
        } catch (e: UncheckedIOException) {
            logger.warn("[sbo] Could not $description", e)
        }
    }

    /** A pending legacy copy must finish before the loaders can write defaults into its destination. */
    internal fun migrate(root: Path, uuid: String, knownAccounts: () -> Set<String>? = { emptySet() }): Path {
        Files.createDirectories(root)
        val target = root.resolve(uuid)
        val migration = accountFolders(root)
        val ready = directoryExists(target)
        if (ready || directoryExists(migration)) {
            // An established account or published archive does not depend on cleaning up leftovers.
            cleanup("tidy $root") { tidy(root, uuid, knownAccounts) }
        } else {
            tidy(root, uuid, knownAccounts)
        }
        if (ready) return target

        if (!directoryExists(migration) || uuid !in uuidsIn(migration.resolve(ACCOUNTS))) {
            return Files.createDirectory(target)
        }

        val copied = migration.resolve(COPIED)
        val owners = uuidsIn(copied)
        // A deleted account is a reset. Never replay an obsolete snapshot from the first migration.
        if (uuid in owners) return Files.createDirectory(target)
        copyLegacy(root, migration.resolve(FILES_ZIP), uuid)
        val temp = migration.resolve("$COPIED.tmp")
        Files.writeString(temp, (owners + uuid).joinToString("\n"))
        Files.move(temp, copied, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        return target
    }

    /**
     * Keeps config/sbo to what every account shares. Everything else there is from an SBO version before the account
     * folders and goes into a zip with a README in `migration-backups`. The first time those are the files the accounts
     * get their copy from, and who gets one is decided here, once. Files an older SBO writes there later (a downgrade)
     * belong to nobody and go into a folder of their own.
     */
    private fun tidy(root: Path, uuid: String, knownAccounts: () -> Set<String>?) {
        val old = legacyFiles(root)
        val migration = accountFolders(root)
        val oldLists = listOf(OLD_COPIED, OLD_ACCOUNTS).map { root.resolve(it) }.filterNot { Files.notExists(it) }
        if (Files.notExists(migration) && (oldLists.isNotEmpty() || !hasAccountFolders(root))) {
            val (accounts, copied) = when {
                // 0.8.1-beta.3 decided already and kept its lists in config/sbo
                oldLists.isNotEmpty() -> optionalUuids(root.resolve(OLD_ACCOUNTS)) to optionalUuids(root.resolve(OLD_COPIED))
                // A fresh install: this account counts as the one with the old files, e.g. for a cloud save from before
                old.isEmpty() -> emptySet<String>() to setOf(uuid)
                else -> {
                    val known = knownAccounts()
                    // No reliable owner: keep the original zip for manual recovery. Do not give
                    // another account the trackers just because it happened to log in first.
                    if (known == null) emptySet<String>() to emptySet()
                    else known.ifEmpty { setOf(uuid) } to emptySet()
                }
            }
            archive(root, migration, old, accountFoldersReadme(old.isNotEmpty(), date())) { dir ->
                Files.writeString(dir.resolve(ACCOUNTS), accounts.joinToString("\n"))
                Files.writeString(dir.resolve(COPIED), copied.joinToString("\n"))
            }
            cleanup("remove old migration lists") { oldLists.forEach { Files.deleteIfExists(it) } }
        } else if (old.isNotEmpty()) {
            val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT))
            archive(root, root.resolve(MIGRATIONS).resolve("leftovers-$time"), old, leftoversReadme(date()))
        }
    }

    private fun hasAccountFolders(root: Path): Boolean = Files.list(root).use { entries ->
        entries.anyMatch { ACCOUNT_FOLDER.matches(it.fileName.toString()) && directoryExists(it) }
    }

    /**
     * Makes [dir] with [files] as a zip and a README, then deletes the files from config/sbo. The folder is built next
     * to its place and only then renamed, so a crash never leaves one that looks done while the files are missing.
     */
    private fun archive(root: Path, dir: Path, files: List<Path>, readme: String, extra: (Path) -> Unit = {}) {
        val building = dir.resolveSibling("${dir.fileName}.making")
        if (directoryExists(building)) deleteRecursively(building)
        Files.createDirectories(building)
        if (files.isNotEmpty()) zip(root, files, building.resolve(FILES_ZIP))
        Files.writeString(building.resolve(README), readme.replace("\n", System.lineSeparator()))
        extra(building)
        Files.move(building, dir)
        cleanup("remove files already archived in $dir") {
            files.forEach { if (Files.isDirectory(it)) deleteRecursively(it) else Files.deleteIfExists(it) }
        }
        if (files.isNotEmpty()) logger.info("[sbo] Moved old SBO files into $dir")
    }

    private fun zip(root: Path, files: List<Path>, target: Path) {
        Files.newOutputStream(target).use { out ->
            ZipOutputStream(out).use { zos ->
                files.forEach { top ->
                    Files.walk(top).use { paths ->
                        paths.filter { Files.readAttributes(it, BasicFileAttributes::class.java).isRegularFile }.forEach { file ->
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
        if (directoryExists(copying)) deleteRecursively(copying)
        Files.createDirectory(copying)
        ZipFile(zip.toFile()).use { archive ->
            archive.entries().asSequence().filter { !it.isDirectory && !it.name.startsWith("backup/") }.forEach { entry ->
                val to = copying.resolve(entry.name).normalize()
                if (!to.startsWith(copying)) throw IOException("Invalid path in $zip: ${entry.name}")
                Files.createDirectories(to.parent)
                archive.getInputStream(entry).use { Files.copy(it, to) }
            }
        }
        Files.move(copying, root.resolve(uuid))
        logger.info("[sbo] Copied the SBO files from before the account folders into ${root.resolve(uuid)}")
    }

    private fun date(): String = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT))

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
    internal fun knownAccounts(root: Path, gameDir: Path): Set<String>? {
        val found = mutableSetOf<String>()
        var uncertain = false
        fun inspect(file: Path, vararg objects: String) {
            if (Files.notExists(file)) return
            try {
                val json = readObject(Files.readString(file)) { uncertain = true }
                if (objects.isEmpty()) {
                    for ((key, value) in json.entrySet()) {
                        if (value.isJsonPrimitive && value.asJsonPrimitive.isString) found += key.substringBefore(':')
                        else uncertain = true
                    }
                } else for (key in objects) {
                    val map = json.get(key) ?: continue
                    if (map is JsonObject) found.addAll(map.keySet()) else uncertain = true
                }
            } catch (e: IOException) {
                logger.warn("[sbo] Cannot identify accounts in $file", e)
                uncertain = true
            }
        }
        val store = gameDir.resolve(".sbo")
        try {
            if (directoryExists(store)) {
                Files.list(store).use { files ->
                    files.filter { it.fileName.toString().endsWith(".json") }.forEach { inspect(it) }
                }
            }
        } catch (e: Exception) {
            logger.warn("[sbo] Cannot list account stores in $store", e)
            uncertain = true
        }
        inspect(root.resolve("SboData.json"), "cloudSync", "customizerAccess", "badgeAccess")
        val ids = found.map { it.replace("-", "").lowercase() }.filter { ACCOUNT_FOLDER.matches(it) }.toSet()
        if (uncertain && ids.isEmpty()) {
            logger.warn("[sbo] Unknown legacy owner. Recover files manually from ${accountFolders(root)}")
            return null
        }
        return ids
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
            name == THEMES || name == CHUNK_CACHE || name.startsWith(CONFIG) || name == PRESETS || name == CUSTOMIZER_PRESETS ||
            ACCOUNT_FOLDER.matches(name.substringBefore('.'))

    /**
     * Settings and own themes were kept per account for a while. The newest settings of an account folder become the
     * shared ones when they are newer than those in config/sbo (an update, or an older version that ran in between),
     * and own themes are copied over unless a theme of that name is there already. Then they leave the account folders
     * for a zip in `migration-backups`, nothing reads them there anymore.
     */
    internal fun shareSettings(root: Path) = cleanup("share settings in $root") {
        val accounts = Files.list(root).use { dirs ->
            dirs.filter { ACCOUNT_FOLDER.matches(it.fileName.toString()) && directoryExists(it) }.toList()
        }
        val shared = root.resolve(CONFIG)
        fun valid(path: Path): Boolean = try {
            Config.parse(Files.readString(path))
            true
        } catch (_: java.nio.charset.CharacterCodingException) {
            false
        } catch (_: RuntimeException) {
            false
        }
        val newest = accounts.asSequence().map { it.resolve(CONFIG) }.filter(::regularFileExists).filter(::valid)
            .maxByOrNull { Files.getLastModifiedTime(it) }
        val exists = regularFileExists(shared)
        val healthy = exists && newest != null && valid(shared)
        if (newest != null && (!healthy || Files.getLastModifiedTime(newest) > Files.getLastModifiedTime(shared))) {
            if (exists) preserveOriginal(shared, if (healthy) "previous" else "corrupted")
            val temp = root.resolve("$CONFIG.migrating")
            Files.copy(newest, temp, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
            if (!valid(temp)) throw IOException("Invalid migrated settings in $temp")
            Files.move(temp, shared, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            logger.info("[sbo] Settings of $newest are now the settings of every account")
        }
        accounts.map { it.resolve(THEMES) }.filter(::directoryExists).forEach { themes ->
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
        if (settings.isEmpty()) return@cleanup
        val migrations = root.resolve(MIGRATIONS)
        val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT))
        val dir = migrations.resolve(ACCOUNT_SETTINGS).takeUnless { Files.exists(it) } ?: migrations.resolve("$ACCOUNT_SETTINGS-$time")
        Files.createDirectories(migrations)
        archive(root, dir, settings, accountSettingsReadme(date()))
    }

    /** An access error or a file blocking a directory must never be mistaken for a fresh install. */
    private fun directoryExists(path: Path): Boolean {
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return false
        if (!Files.readAttributes(path, BasicFileAttributes::class.java).isDirectory) throw NotDirectoryException(path.toString())
        return true
    }

    private fun regularFileExists(path: Path): Boolean {
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return false
        if (!Files.readAttributes(path, BasicFileAttributes::class.java).isRegularFile) throw IOException("Expected a file at $path")
        return true
    }

    /**
     * On a case-insensitive filesystem both spellings already reach the same data. Never move it out of the way.
     * On a case-sensitive filesystem a failed move or merge must stop startup before the loaders write defaults.
     */
    internal fun normalizeConfigDir(baseDir: Path): Path {
        val oldDir = baseDir.resolve("SBO")
        val newDir = baseDir.resolve("sbo")
        if (!directoryExists(oldDir)) {
            if (!directoryExists(newDir)) checkForStrandedData(baseDir, newDir)
        } else if (!directoryExists(newDir)) {
            Files.move(oldDir, newDir)
        } else if (!Files.isSameFile(oldDir, newDir)) {
            mergeDirectories(oldDir, newDir)
        }
        return newDir
    }

    /** Older releases could leave the entire installation here after a failed two-step rename. */
    private fun checkForStrandedData(baseDir: Path, newDir: Path) {
        Files.newDirectoryStream(baseDir, "sbo_tmp_*").use { entries ->
            for (entry in entries) {
                if (!temporaryName.matches(entry.fileName.toString())) continue
                if (!Files.readAttributes(entry, BasicFileAttributes::class.java).isDirectory) continue
                if (Files.newDirectoryStream(entry).use { it.iterator().hasNext() }) {
                    throw IOException("Found SBO data in $entry. Restore it to $newDir before starting SBO.")
                }
            }
        }
    }

    /** A partial merge can be retried. Keep conflicting files in the old directory and never overwrite either copy. */
    private fun mergeDirectories(from: Path, to: Path) {
        Files.walkFileTree(from, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.createDirectories(to.resolve(from.relativize(dir)))
                return FileVisitResult.CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                val target = to.resolve(from.relativize(file))
                if (regularFileExists(target)) {
                    logger.warn("[sbo] Skipping existing file: $target")
                } else {
                    Files.move(file, target)
                }
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                if (exc != null) throw exc
                try {
                    Files.delete(dir)
                } catch (_: DirectoryNotEmptyException) {
                    // Conflicting files stay in the old directory.
                }
                return FileVisitResult.CONTINUE
            }
        })
    }

    private fun deleteRecursively(dir: Path) {
        Files.walkFileTree(dir, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                if (exc != null) throw exc
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }
}
