package net.sbo.mod.utils.version

import net.sbo.mod.utils.overlay.ToastKind
import net.sbo.mod.SBO
import net.sbo.mod.config.ModVersion
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.http.Http
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.overlay.HudToast

@SboModule
object UpdateChecker {
    private const val RECHECK_INTERVAL_HOURS = 8
    private const val RECHECK_INTERVAL_TICKS = 20 * 60 * 60 * RECHECK_INTERVAL_HOURS
    private const val MODRINTH_ID = "9lBqVbQF"
    private val VERSION_REGEX = Regex("""(\d+\.\d+\.\d+|\d+\.\d+)""")

    @Volatile
    private var availableUpdate: ModrinthVersion? = null
    val isUpdateAvailable: Boolean get() = availableUpdate != null

    @Volatile
    var isAheadOfLatestPublishedVersion = false
        private set

    private val PRE_RELEASE_REGEX = Regex("""(alpha|beta|rc|pre|snapshot)""", RegexOption.IGNORE_CASE)

    /** The Minecraft part at the end of a Modrinth version number, like `-26.3` or `-26.4.x` for a jar shared by several versions. */
    private val MC_SUFFIX_REGEX = Regex("""-\d+\.\d+(?:\.\w+)?$""")

    private fun String.extractCoreVersion(): String = VERSION_REGEX.find(this)?.value ?: this

    private fun String.isPreRelease(): Boolean = PRE_RELEASE_REGEX.containsMatchIn(this)

    /**
     * Compares two core versions like `0.8.1` part by part, missing parts count as 0.
     * Returns a negative number when [a] is older, 0 when equal and a positive number when newer.
     */
    private fun compareCore(a: String, b: String): Int {
        val pa = a.split('.').map { it.toIntOrNull() ?: 0 }
        val pb = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val diff = pa.getOrElse(i) { 0 } - pb.getOrElse(i) { 0 }
            if (diff != 0) return diff
        }
        return 0
    }

    private fun compareToPublishedVersion(local: String, published: String): Int {
        val localVersion = ModVersion.parse(local)
        val publishedVersion = ModVersion.parse(published.replace(MC_SUFFIX_REGEX, ""))
        if (localVersion != null && publishedVersion != null) return localVersion.compareTo(publishedVersion)

        val cmp = compareCore(local.extractCoreVersion(), published.extractCoreVersion())
        if (cmp != 0) return cmp
        return published.isPreRelease().compareTo(local.isPreRelease())
    }

    fun init() {
        check()
        Register.onTick(RECHECK_INTERVAL_TICKS) { check() }
    }

    fun check() {
        val mcVersion = SBO.mcVersion
        val url = "https://api.modrinth.com/v2/project/$MODRINTH_ID/version?game_versions=%5B%22$mcVersion%22%5D"

        SBO.logger.info("Update check started (MC: $mcVersion)")

        Http.sendGetRequest(url).toJson<List<ModrinthVersion>>(ignoreUnknownKeys = true) { versions ->
            val latestEntry = versions.firstOrNull()
            val comparison = latestEntry?.let { compareToPublishedVersion(SBO.version, it.versionNumber) } ?: 0
            isAheadOfLatestPublishedVersion = comparison > 0
            val update = latestEntry?.takeIf { comparison < 0 }
            availableUpdate = update
            if (update != null) {
                SBO.logger.info("Update found for $mcVersion: ${update.versionNumber}")
            }
        }.error {
            SBO.logger.error("Update check failed: ${it.message}")
        }
    }

    internal fun printUpdateMessage() {
        val update = availableUpdate ?: return
        val breakLine = Chat.getChatBreak(" ", "§a§m")

        val versionUrl = "https://modrinth.com/mod/skyblock-overhaul/version/${update.id}"

        HudToast.show("Outdated version, please update!", ToastKind.WARNING)

        Chat.chat(breakLine)
        Chat.clickableChat(
            "§6[SBO] §eUpdate available: §a${update.versionNumber} §b[Click]",
            "§eOpen Version on Modrinth"
        ) { SBO.openInBrowser(versionUrl) }
        Chat.chat(breakLine)
    }
}
