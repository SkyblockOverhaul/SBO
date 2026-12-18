package net.sbo.mod.test

import net.sbo.mod.utils.data.SboFolder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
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

    /** Windows and macOS (by default) do not tell "SBO" and "sbo" apart, Linux does and takes the other branch. */
    private fun caseInsensitive(dir: Path): Boolean {
        val probe = dir.resolve("Probe").apply { writeText("") }
        return dir.resolve("probe").exists().also { Files.delete(probe) }
    }

    @Test
    fun `an sbo folder is left alone, only a real SBO folder is renamed`(@TempDir config: Path) {
        assumeTrue(caseInsensitive(config))
        Files.createDirectories(config.resolve("sbo"))
        config.resolve("sbo/marker.txt").writeText("x")
        assertFalse(SboFolder.hasEntryNamed(config, "SBO"))
        assertTrue(SboFolder.hasEntryNamed(config, "sbo"))

        SboFolder.normalizeConfigDir("sbo", config, "SBO", "sbo", caseSensitive = false)

        assertEquals(setOf("sbo"), names(config))

        // A folder that is really called SBO becomes sbo with its files
        Files.move(config.resolve("sbo"), config.resolve("x"))
        Files.move(config.resolve("x"), config.resolve("SBO"))
        assertEquals(setOf("SBO"), names(config))
        SboFolder.normalizeConfigDir("sbo", config, "SBO", "sbo", caseSensitive = false)
        assertEquals(setOf("sbo"), names(config))
        assertEquals("x", config.resolve("sbo/marker.txt").readText())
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
}
