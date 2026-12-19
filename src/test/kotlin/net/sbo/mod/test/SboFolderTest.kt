package net.sbo.mod.test

import net.sbo.mod.utils.data.SboFolder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText

class SboFolderTest {
    @TempDir
    lateinit var root: Path

    private val accountA = "a".repeat(32)
    private val accountB = "b".repeat(32)

    private fun file(path: String, text: String = "{}") = root.resolve(path).apply {
        Files.createDirectories(parent)
        writeText(text)
    }

    /** The files an SBO version before the account folders leaves in config/sbo. */
    private fun oldInstall() {
        file("config.jsonc", "{\"General\":{}}")
        file("config.jsonc.bak")
        file("SboData.json", "{\"mobsSinceInq\":12}")
        file("dianaTrackerMayor.json", "{\"year\":528}")
        file("partyFinderConfigState.json")
        file("alpha/dianaTrackerMayor.json")
        file("backup/SBOBackup_20261101_120000.zip", "old backup")
        file("themes/mine.json")
        file("sounds/inq.ogg", "sound")
    }

    private fun names(dir: Path) = dir.listDirectoryEntries().map { it.name }.toSet()

    /** What stays in config/sbo for every account after the old files moved out. */
    private val sharedNames = setOf("config.jsonc", "config.jsonc.bak", "themes", "sounds", "migration-backups")

    private fun zipEntries(zip: Path) = ZipFile(zip.toFile()).use { file -> file.entries().toList().map { it.name }.toSet() }

    private val migration get() = root.resolve("migration-backups/account-folders")

    @Test
    fun `the first account gets a copy, the old files go into a zip with a readme`() {
        oldInstall()
        val used = SboFolder.migrate(root, accountA)

        val account = root.resolve(accountA)
        assertEquals(account, used)
        assertEquals(sharedNames + accountA, names(root))
        assertEquals("{\"mobsSinceInq\":12}", account.resolve("SboData.json").readText())
        assertEquals("{\"year\":528}", account.resolve("dianaTrackerMayor.json").readText())
        assertTrue(account.resolve("alpha/dianaTrackerMayor.json").exists())
        // Settings and own themes are the same for every account, they stay in config/sbo
        assertFalse(account.resolve("themes").exists())
        assertFalse(account.resolve("config.jsonc").exists())
        assertFalse(account.resolve("sounds").exists())
        // The old backups stay in the zip only
        assertFalse(account.resolve("backup").exists())
        assertTrue(SboFolder.ownsLegacyFiles(root, accountA))
        assertFalse(SboFolder.ownsLegacyFiles(root, accountB))

        // Everything an older SBO needs after a downgrade, unzipped next to the settings
        assertEquals(setOf("files.zip", "README.txt", "accounts.txt", "copied.txt"), names(migration))
        assertEquals(
            setOf(
                "SboData.json", "dianaTrackerMayor.json", "partyFinderConfigState.json", "alpha/dianaTrackerMayor.json",
                "backup/SBOBackup_20261101_120000.zip",
            ),
            zipEntries(migration.resolve("files.zip")),
        )
        assertTrue(migration.resolve("README.txt").readText().contains("Unzip files.zip into config/sbo"))
    }

    @Test
    fun `a downgrade and a new update lose nothing, the older version's files go into a folder of their own`() {
        oldInstall()
        SboFolder.migrate(root, accountA)
        file("$accountA/SboData.json", "{\"mobsSinceInq\":40}")

        // The older SBO plays on with its own files
        file("SboData.json", "{\"mobsSinceInq\":13}")
        file("dianaTrackerMayor.json", "{\"year\":529}")

        assertEquals(root.resolve(accountA), SboFolder.migrate(root, accountA))
        assertEquals("{\"mobsSinceInq\":40}", root.resolve(accountA).resolve("SboData.json").readText())
        assertEquals(sharedNames + accountA, names(root))
        val leftovers = root.resolve("migration-backups").listDirectoryEntries("leftovers-*").single()
        assertEquals(setOf("SboData.json", "dianaTrackerMayor.json"), zipEntries(leftovers.resolve("files.zip")))
        assertTrue(leftovers.resolve("README.txt").exists())
        // The first zip is untouched, it still holds the files from before the update
        assertTrue("dianaTrackerMayor.json" in zipEntries(migration.resolve("files.zip")))
    }

    @Test
    fun `a copy that crashed half way is made again`() {
        oldInstall()
        file("$accountA.copying/SboData.json", "half")

        SboFolder.migrate(root, accountA)

        assertEquals("{\"mobsSinceInq\":12}", root.resolve(accountA).resolve("SboData.json").readText())
        assertFalse(root.resolve("$accountA.copying").exists())
    }

    @Test
    fun `when more accounts used SBO here every one of them gets a copy, a new account starts empty`() {
        oldInstall()
        val accountC = "c".repeat(32)
        val known = { setOf(accountA, accountB) }

        SboFolder.migrate(root, accountB, known)
        SboFolder.migrate(root, accountA, known)
        SboFolder.migrate(root, accountC, known)

        for (account in listOf(accountA, accountB)) {
            val dir = root.resolve(account)
            assertEquals("{\"mobsSinceInq\":12}", dir.resolve("SboData.json").readText())
            assertEquals("{\"year\":528}", dir.resolve("dianaTrackerMayor.json").readText())
            assertTrue(SboFolder.ownsLegacyFiles(root, account))
        }
        assertTrue(root.resolve(accountC).listDirectoryEntries().isEmpty())
        assertFalse(SboFolder.ownsLegacyFiles(root, accountC))
        assertEquals(sharedNames + setOf(accountA, accountB, accountC), names(root))
    }

    @Test
    fun `the folders of 0_8_1-beta_3 move out of config sbo, a waiting account still gets its copy`() {
        // beta.3 left the old files in config/sbo, gave account A its copy and kept its lists there
        oldInstall()
        file("$accountA/SboData.json", """{"mobsSinceInq":30}""")
        file("legacy-accounts.txt", "$accountA\n$accountB")
        file("legacy-owner.txt", accountA)

        SboFolder.migrate(root, accountB)

        assertEquals(sharedNames + setOf(accountA, accountB), names(root))
        assertEquals("{\"mobsSinceInq\":12}", root.resolve(accountB).resolve("SboData.json").readText())
        assertEquals("{\"mobsSinceInq\":30}", root.resolve(accountA).resolve("SboData.json").readText())
        assertTrue(SboFolder.ownsLegacyFiles(root, accountA))
        assertTrue(SboFolder.ownsLegacyFiles(root, accountB))
    }

    @Test
    fun `a fresh install keeps only the shared files, its first account counts as the one with the old files`() {
        file("sounds/inq.ogg", "sound")

        SboFolder.migrate(root, accountA)
        SboFolder.migrate(root, accountB)

        assertEquals(setOf("sounds", "migration-backups", accountA, accountB), names(root))
        assertEquals(setOf("README.txt", "accounts.txt", "copied.txt"), names(migration))
        assertTrue(SboFolder.ownsLegacyFiles(root, accountA))
        assertFalse(SboFolder.ownsLegacyFiles(root, accountB))
    }

    @Test
    fun `accounts are found in the sbo store and the old SBO Data`(@TempDir gameDir: Path) {
        val store = Files.createDirectories(gameDir.resolve(".sbo"))
        store.resolve("sbo-auth.json").writeText("""{"$accountA":"key"}""")
        store.resolve("bestiary.json").writeText("""{"$accountB:0123456789abcdef0123456789abcdef":"{}"}""")
        store.resolve("guide-data.json").writeText("""{"data":"{}"}""")
        val c = "c".repeat(32)
        file("SboData.json", """{"cloudSync":{"$c":{}},"badgeAccess":{"dddddddd-dddd-dddd-dddd-dddddddddddd":true}}""")

        assertEquals(setOf(accountA, accountB, c, "d".repeat(32)), SboFolder.knownAccounts(root, gameDir))
    }

    @Test
    fun `deleting a migrated account starts empty without replaying the old archive`() {
        file("SboData.json", "legacy")
        val account = SboFolder.migrate(root, accountA)
        Files.delete(account.resolve("SboData.json"))
        Files.delete(account)

        assertEquals(account, SboFolder.migrate(root, accountA))
        assertTrue(names(account).isEmpty())
        assertTrue(SboFolder.ownsLegacyFiles(root, accountA))
        assertEquals(setOf("SboData.json"), zipEntries(migration.resolve("files.zip")))
        file("$accountA/SboData.json", "new progress")
        assertEquals("new progress", SboFolder.migrate(root, accountA).resolve("SboData.json").readText())
    }

    @Test
    fun `failed cleanup does not block a ready account or overwrite its data`() {
        file("$accountA/SboData.json", "progress")
        file("migration-backups", "blocked")
        val leftover = file("SboData.json", "old")
        val account = SboFolder.migrate(root, accountA)
        assertEquals("progress", account.resolve("SboData.json").readText())
        assertEquals("old", leftover.readText())
    }

    @Test
    fun `a failed archive does not create an empty account or redirect saves to the shared folder`() {
        oldInstall()
        val blocker = file("migration-backups", "blocked")
        assertThrows(IOException::class.java) { SboFolder.migrate(root, accountA) }
        assertFalse(root.resolve(accountA).exists())
        assertEquals("""{"mobsSinceInq":12}""", root.resolve("SboData.json").readText())

        Files.delete(blocker)
        val account = SboFolder.migrate(root, accountA)
        assertEquals("""{"mobsSinceInq":12}""", account.resolve("SboData.json").readText())
    }

    @Test
    fun `missing and corrupt archives keep a pending copy retryable`() {
        oldInstall()
        SboFolder.migrate(root, accountA) { setOf(accountA, accountB) }
        val zip = migration.resolve("files.zip")
        val saved = Files.readAllBytes(zip)
        Files.delete(zip)
        fun assertPending() {
            assertThrows(IOException::class.java) { SboFolder.migrate(root, accountB) }
            assertFalse(root.resolve(accountB).exists())
            assertFalse(SboFolder.ownsLegacyFiles(root, accountB))
        }
        assertPending()
        zip.writeText("broken")
        assertPending()
        Files.write(zip, saved)
        val account = SboFolder.migrate(root, accountB)
        assertEquals("""{"mobsSinceInq":12}""", account.resolve("SboData.json").readText())
        assertTrue(SboFolder.ownsLegacyFiles(root, accountB))
    }

    @Test
    fun `unreadable account lists cannot be treated as empty`() {
        oldInstall()
        SboFolder.migrate(root, accountA) { setOf(accountA, accountB) }
        Files.delete(migration.resolve("accounts.txt"))
        assertThrows(IOException::class.java) { SboFolder.migrate(root, accountB) }
        assertFalse(root.resolve(accountB).exists())
    }

    @Test
    fun `a stranded folder from an older failed rename prevents a fresh install`() {
        val data = file("sbo_tmp_3173695337144189902/SboData.json", "original")
        val failure = assertThrows(IOException::class.java) { SboFolder.normalizeConfigDir(root) }
        assertTrue(failure.message.orEmpty().contains(data.parent.toString()))
        assertEquals("original", data.readText())
        assertFalse(root.resolve("sbo").exists())
    }

    @Test
    fun `empty temporary folders do not block a fresh install`() {
        Files.createDirectory(root.resolve("sbo_tmp_12345"))
        val used = SboFolder.normalizeConfigDir(root)
        assertEquals(root.resolve("sbo"), used)
        assertEquals(used.resolve(accountA), SboFolder.migrate(used, accountA))
    }

    @Test
    fun `a blocked account folder never falls back to shared data`() {
        oldInstall()
        SboFolder.migrate(root, accountA) { setOf(accountA, accountB) }
        val blocker = file(accountB, "blocked")
        assertThrows(IOException::class.java) { SboFolder.migrate(root, accountB) }
        assertEquals("blocked", blocker.readText())
        assertFalse(root.resolve("SboData.json").exists())
        assertFalse(SboFolder.ownsLegacyFiles(root, accountB))
        Files.delete(blocker)
        val account = SboFolder.migrate(root, accountB)
        assertEquals("""{"mobsSinceInq":12}""", account.resolve("SboData.json").readText())
    }

    @Test
    fun `the same directory under both names is never moved`() {
        val old = file("SBO/marker.txt", "original").parent
        val lower = root.resolve("sbo")
        // On case-sensitive test hosts a symlink lets us exercise the same-file branch too.
        if (!lower.exists()) Files.createSymbolicLink(lower, old)
        val before = names(root)
        val used = SboFolder.normalizeConfigDir(root)
        assertEquals(before, names(root))
        assertTrue(Files.isSameFile(used, old))
        assertEquals("original", used.resolve("marker.txt").readText())
    }

    @Test
    fun `a single old folder moves only when the two names are distinct`() {
        file("SBO/marker.txt", "original")
        val expected = if (root.resolve("sbo").exists()) "SBO" else "sbo"
        repeat(2) {
            val used = SboFolder.normalizeConfigDir(root)
            assertEquals(setOf(expected), names(root))
            assertEquals("original", used.resolve("marker.txt").readText())
        }
    }

    @Test
    fun `a failed merge stops before loading and can be retried without replacing conflicts`() {
        val old = file("SBO/nested/data.json", "original")
        assumeTrue(!root.resolve("sbo").exists())
        val blocker = file("sbo/nested", "blocked")
        file("SBO/config.jsonc", "old")
        file("sbo/config.jsonc", "new")
        assertThrows(IOException::class.java) { SboFolder.normalizeConfigDir(root) }
        assertEquals("original", old.readText())

        Files.delete(blocker)
        val used = SboFolder.normalizeConfigDir(root)
        assertEquals("original", used.resolve("nested/data.json").readText())
        assertEquals("new", used.resolve("config.jsonc").readText())
        assertEquals("old", root.resolve("SBO/config.jsonc").readText())
    }

    @Test
    fun `failed settings migration leaves both copies intact`() {
        val shared = file("config.jsonc", "original")
        shared.toFile().setLastModified(1_000_000L)
        val newer = file("$accountA/config.jsonc", """{"newer":true}""")
        file("config.jsonc.migrating/blocked")

        SboFolder.shareSettings(root)
        assertEquals("original", shared.readText())
        assertEquals("""{"newer":true}""", newer.readText())
    }

    @Test
    fun `the newest settings of an account folder become the shared ones, own themes are copied over`() {
        file("config.jsonc", "{\"old\":1}").toFile().setLastModified(1_000_000L)
        file("$accountA/config.jsonc", "{\"a\":1}").toFile().setLastModified(2_000_000L)
        file("$accountB/config.jsonc", "{\"b\":1}").toFile().setLastModified(3_000_000L)
        file("$accountA/themes/mine.json", """{"from":"a"}""")
        file("$accountB/themes/mine.json", """{"from":"b"}""")
        file("themes/kept.json", "{}")

        SboFolder.shareSettings(root)
        assertEquals("{\"b\":1}", root.resolve("config.jsonc").readText())
        assertEquals("""{"old":1}""", root.resolve("config.jsonc.previous").readText())
        assertTrue(root.resolve("themes/kept.json").exists())
        assertTrue(root.resolve("themes/mine.json").exists())
        // The account folders' own ones go into a zip
        assertFalse(root.resolve("$accountA/config.jsonc").exists())
        assertFalse(root.resolve("$accountB/themes").exists())
        val zip = root.resolve("migration-backups/account-settings/files.zip")
        val entries = ZipFile(zip.toFile()).use { it.entries().toList().map { entry -> entry.name }.toSet() }
        assertEquals(
            setOf("$accountA/config.jsonc", "$accountB/config.jsonc", "$accountA/themes/mine.json", "$accountB/themes/mine.json"),
            entries,
        )
        assertTrue(root.resolve("migration-backups/account-settings/README.txt").exists())

        // Saved since: the shared settings are newer and stay
        file("config.jsonc", "{\"shared\":1}").toFile().setLastModified(4_000_000L)
        SboFolder.shareSettings(root)
        assertEquals("{\"shared\":1}", root.resolve("config.jsonc").readText())
    }

    @Test
    fun `invalid newest settings cannot replace healthy shared settings`() {
        val shared = file("config.jsonc", """{"shared":true}""")
        shared.toFile().setLastModified(1_000_000L)
        file("$accountA/config.jsonc", "{")
        SboFolder.shareSettings(root)
        assertEquals("""{"shared":true}""", shared.readText())
        val zip = root.resolve("migration-backups/account-settings/files.zip")
        assertTrue("$accountA/config.jsonc" in zipEntries(zip))
    }

    @Test
    fun `uncertain legacy ownership keeps the archive without assigning the current player`(@TempDir game: Path) {
        val store = Files.createDirectories(game.resolve(".sbo"))
        Files.write(store.resolve("broken.json"), byteArrayOf(-1))
        file("SboData.json", """{"coins":42}""")
        val target = SboFolder.migrate(root, accountA) { SboFolder.knownAccounts(root, game) }
        assertTrue(names(target).isEmpty())
        assertFalse(SboFolder.ownsLegacyFiles(root, accountA))
        assertTrue("SboData.json" in zipEntries(migration.resolve("files.zip")))
    }

    @Test
    fun `complete account IDs survive a truncated store`(@TempDir game: Path) {
        val store = Files.createDirectories(game.resolve(".sbo"))
        store.resolve("pets.json").writeText("""{"$accountB:profile":"{}","other":""")
        assertEquals(setOf(accountB), SboFolder.knownAccounts(root, game))
    }
}
