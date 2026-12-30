package net.sbo.mod.settings.categories

import net.sbo.mod.config.Category
import net.sbo.mod.config.ObservableEntry
import net.sbo.mod.utils.data.AlphaData

object Debug : Category("Debug") {
    override val section = "SBO"
    override val sharedByDefault = false

    var alwaysInSkyblock by boolean(false) {
        this.name = literal("Always on Skyblock")
        this.description = literal("Always assumes you are on Hypixel and in Skyblock. §cDo not enable unless the detection does not work. §rDefault disabled.")
    }

    var debugOnlyMessages by boolean(false) {
        this.name = literal("Debug Only Messages")
        this.description = literal("Enable debug only messages for development purposes. §cDo not enable unless you are instructed to do so. §rDefault disabled.")
    }

    var chunkAndArrowDiagnostics by boolean(false) {
        this.name = literal("Chunk Cache and Arrow Guess Diagnostics")
        this.since = "0.9.0"
        this.description = literal("Log chunk installation timings and detailed Arrow Guess failures, including coordinates and particle samples. Enable only while troubleshooting.")
    }

    var startedChainDiagnostics by boolean(false) {
        this.name = literal("Started Chain Diagnostics")
        this.since = "0.9.0"
        this.description = literal("Include dig coordinates and candidate chains in the log when the started chain count would exceed seven.")
    }

    var showInternalStateWaypoints by boolean(false) {
        this.name = literal("Show Internal State Waypoints")
        this.description = literal("Show debug waypoints for burrows and arrow guesses that do not have a regular waypoint. §cDo not enable unless you are fine with debug waypoints. §rDefault disabled.")
    }

    var disableAutoTweaks by boolean(false) {
        this.name = literal("Disable Auto Tweaks")
        this.inverted = true
        this.description = literal("Disables automatic tweaks the mod makes for you to have a better experience. §cDo not enable this unless you know what you are doing. §rThis for example will disable automatic pq extreme switch for Diana solver quality. Default disabled meaning automatic tweaks will be done.")
    }

    var repeatableAchie by boolean(true) {
        this.name = literal("Enable Repeatable Achievements")
        this.description = literal("Allows you to unlock repeatable achievements for each new event. Default enabled.")
    }

    var separateAlphaData by ObservableEntry(boolean(true) {
            this.name = literal("Separate Alpha Data")
            this.description = literal("On the Alpha Network, trackers, stats, achievements and past events use their own copy (made from your main data the first time), so testing there never changes your real data. Cloud sync and backups pause while it is in use. Default enabled.")
        }
    ) { old, new ->
        if (old != new) AlphaData.check()
    }

    var sendBurrowSpots by boolean(true) {
        this.name = literal("Send Burrow Spots")
        this.description = literal("While SBO collects them, sends the blocks you dug a burrow from to the SBO server, which counts them per block for a map of where burrows spawn. Finished chains are sent with all their blocks in order. Only the blocks are sent, nothing about you is stored. Default enabled.")
    }

    var lootshareDisplayTest by boolean(false) {
        this.name = literal("Lootshare Display Test")
        this.description = literal("Shows the lootshare display without a party and on rare mobs you spawned yourself, for testing.")
    }
}
