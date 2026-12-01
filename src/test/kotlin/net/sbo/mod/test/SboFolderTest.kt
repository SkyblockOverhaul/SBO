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

    /** Every old file and folder, as an older SBO left them. */
    private val oldNames = setOf(
        "config.jsonc", "config.jsonc.bak", "SboData.json", "dianaTrackerMayor.json", "partyFinderConfigState.json",
        "alpha", "backup", "themes", "sounds",
    )

    @Test
    fun `the first account gets a copy, the old files stay for a downgrade`() {
        oldInstall()
        val used = SboFolder.migrate(root, accountA)

        val account = root.resolve(accountA)
        assertEquals(account, used)
        assertEquals(oldNames + setOf("legacy-owner.txt", "legacy-accounts.txt", accountA), names(root))
        assertEquals("{\"mobsSinceInq\":12}", account.resolve("SboData.json").readText())
        assertEquals("{\"year\":528}", account.resolve("dianaTrackerMayor.json").readText())
        assertTrue(account.resolve("alpha/dianaTrackerMayor.json").exists())
        assertTrue(account.resolve("themes/mine.json").exists())
        assertTrue(account.resolve("config.jsonc.bak").exists())
        assertFalse(account.resolve("sounds").exists())
        // The old backups stay where the older SBO has them
        assertFalse(account.resolve("backup").exists())
        // What an older SBO reads after a downgrade is unchanged
        assertEquals("{\"mobsSinceInq\":12}", root.resolve("SboData.json").readText())
        assertTrue(SboFolder.ownsLegacyFiles(root, accountA))
        assertFalse(SboFolder.ownsLegacyFiles(root, accountB))

        // One zip of the old files next to the old backups, without the old backups
        val zips = root.resolve("backup").listDirectoryEntries("*.zip").map { it.name }
        assertEquals(2, zips.size)
        val newZip = root.resolve("backup").resolve(zips.single { it != "SBOBackup_20261101_120000.zip" })
        val entries = ZipFile(newZip.toFile()).use { zip -> zip.entries().toList().map { it.name }.toSet() }
        assertEquals(
            setOf(
                "config.jsonc", "config.jsonc.bak", "SboData.json", "dianaTrackerMayor.json",
                "partyFinderConfigState.json", "alpha/dianaTrackerMayor.json", "themes/mine.json",
            ),
            entries,
        )
    }

    @Test
    fun `a downgrade and a new update lose nothing of the account data`() {
        oldInstall()
        SboFolder.migrate(root, accountA)
        file("$accountA/SboData.json", "{\"mobsSinceInq\":40}")

        // The older SBO plays on with its own files
        file("SboData.json", "{\"mobsSinceInq\":13}")
        file("dianaTrackerMayor.json", "{\"year\":529}")

        assertEquals(root.resolve(accountA), SboFolder.migrate(root, accountA))
        assertEquals("{\"mobsSinceInq\":40}", root.resolve(accountA).resolve("SboData.json").readText())
        assertEquals("{\"mobsSinceInq\":13}", root.resolve("SboData.json").readText())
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
            assertTrue(dir.resolve("themes/mine.json").exists())
            assertTrue(SboFolder.ownsLegacyFiles(root, account))
        }
        assertTrue(root.resolve(accountC).listDirectoryEntries().isEmpty())
        assertFalse(SboFolder.ownsLegacyFiles(root, accountC))
        assertEquals("{\"mobsSinceInq\":12}", root.resolve("SboData.json").readText())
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
}
