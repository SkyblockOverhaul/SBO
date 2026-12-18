package net.sbo.mod.utils.data

import net.sbo.mod.utils.data.cloud.CloudSync

/**
 * Resets parts of the SBO data of this Minecraft account, from the Reset Data window (ResetDataGui, /sboresetdata).
 *
 * - Local: a backup of the data files comes first, Cloud Sync > Backups can load it again. Own themes move into the
 *   backup folder. Cloud Sync pauses its automatic uploads until the next Upload or Download, so the cloud save stays.
 * - Cloud: the whole cloud save is copied into the backup folder of this PC first, then deleted on the SBO server.
 * - Both: the parts are reset on this PC, then this PC's data is uploaded as the new cloud save.
 *
 * With the separate Alpha Network data loaded (see AlphaData) only its copies can be reset, on this PC. The main data
 * and the cloud save stay, and no backup is made.
 *
 * The Total tracker, the SBO key and the sign key are never reset.
 */
object DataReset {
    /** [inAlphaData]: the separate Alpha Network data has its own copy of it, see AlphaData. */
    enum class Part(val label: String, val description: String, val perProfile: Boolean = false, val inAlphaData: Boolean = perProfile) {
        SETTINGS("Settings", "Every setting in /sbo goes back to its default."),
        TRACKERS("Event and session tracker", "Loot, mobs and time of the current Diana event and of this session. The Total tracker stays.", perProfile = true),
        ARCHFIEND_HELMET("Archfiend Helmet tracker", "What the Archfiend Helmet doubled and deleted this SkyBlock year and this session. Its Total stays.", perProfile = true),
        PAST_EVENTS("Past events", "The list of your earlier Diana events.", perProfile = true),
        DROP_COUNTERS("Drop counters", "Mobs since Inquisitor, drops in a row and your best Magic Find.", perProfile = true),
        ACHIEVEMENTS("Achievements", "Your unlocked SBO achievements.", inAlphaData = true),
        OVERLAYS("Overlay positions", "Where the overlays are on your screen and how big they are."),
        SOUNDS("Sound settings", "Which sound plays for what and how loud. Your sound files stay."),
        PARTY_FINDER("Party Finder", "Saved parties, favorites, filters and blocked players."),
        THEMES("Own themes", "Your theme files move into the backup folder."),
    }

    enum class Where { PC, CLOUD, BOTH }

    /** The parts that can be reset right now: only the ones with an alpha copy while those are loaded. */
    fun available(): List<Part> = if (DataManager.alphaActive) Part.entries.filter { it.inAlphaData } else Part.entries

    /** Runs the reset. Client thread only. [allProfiles]: the parts with [Part.perProfile] for every SkyBlock profile. */
    fun run(parts: Set<Part>, allProfiles: Boolean, where: Where) {
        if (DataManager.alphaActive) {
            val alphaParts = parts.filter { it.inAlphaData }.toSet()
            if (alphaParts.isNotEmpty()) DataManager.resetParts(alphaParts, allProfiles)
            return
        }
        if (where != Where.CLOUD && parts.isNotEmpty()) DataManager.resetParts(parts, allProfiles)
        when (where) {
            Where.PC -> CloudSync.pauseAfterReset()
            Where.CLOUD -> CloudSync.backupAndDelete()
            Where.BOTH -> CloudSync.upload(force = true)
        }
    }
}
