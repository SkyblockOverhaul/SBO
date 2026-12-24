package net.sbo.mod.utils.hubcache

import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket
import java.util.UUID

internal val hubIslandFilter = HubIslandFilter()

/**
 * Packet and location changes run on the client thread. Serialize writers because config
 * callbacks run on the caller's thread. Chunk and mesh workers only read [active].
 */
internal class HubIslandFilter {
    private var areaEntry: UUID? = null
    private var inHub = false
    private var enabled = false

    @Volatile
    var active = false
        private set

    private fun refresh() {
        active = areaEntry != null && inHub && enabled
    }

    @Synchronized
    fun settingChanged(value: Boolean) {
        enabled = value
        refresh()
    }

    @Synchronized
    fun locationChanged(value: Boolean) {
        inHub = value
        refresh()
    }

    @Synchronized
    fun reset() = resetLocked()

    private fun resetLocked() {
        areaEntry = null
        active = false
    }

    @Synchronized
    fun remove(ids: List<UUID>) {
        val id = areaEntry ?: return
        if (id in ids) resetLocked()
    }

    // Don't wait for the four-tick tab rebuild to stop rejecting real chunk packets.
    // A conflicting area in the same packet takes precedence over a Hub line.
    @Synchronized
    fun update(entries: List<ClientboundPlayerInfoUpdatePacket.Entry>) {
        var confirmed = areaEntry
        for (entry in entries) {
            val line = entry.displayName()?.string?.trim()
            if (line == "Area: Hub") {
                confirmed = entry.profileId()
            } else if (line?.startsWith("Area: ") == true) {
                resetLocked()
                return
            } else if (entry.profileId() == confirmed) {
                confirmed = null
            }
        }
        if (confirmed != areaEntry) {
            areaEntry = confirmed
            refresh()
        }
    }
}
