package net.sbo.mod.settings.categories

import net.sbo.mod.config.Category
import net.sbo.mod.utils.waypoint.AdditionalHubWarps

object Warps : Category("Warps") {

    override val description = "Where the warp keys take you and when they warp."

    override val section = "Diana"

    init {
        sub {
            this.title = "Warp Targets"
        }
    }

    var allowedWarps by options(AdditionalHubWarps.WIZARD, AdditionalHubWarps.DA, AdditionalHubWarps.CASTLE) {
        this.name = literal("Warps")
        this.description = literal("Select the warps you want to be able to warp to with the guess and inquisitor warp keys.")
    }

    var groupNearbyBurrows by boolean(false) {
        this.name = literal("Group Nearby Burrows")
        this.recommended = true
        this.since = "0.8.1-beta.2"
        this.description = literal("The guess line and warp key go to the nearest burrow within 130 blocks. Farther away, they prefer burrows close together and burrows that waited long. Off always goes to the nearest one.")
    }

    var chainEndsLast by boolean(false) {
        this.name = literal("Save Last Burrow")
        this.recommended = true
        this.since = "0.8.1-beta.2"
        this.description = literal("Leaves the last burrow of a chain for after the burrows near it, if that adds at most 30 blocks. With no burrow close by, the spade then finds a new chain easier.")
    }

    var warpByTravelTime by boolean(false) {
        this.name = literal("Warp By Travel Time")
        this.recommended = true
        this.since = "0.8.1-beta.5"
        this.description = literal("The warp key warps when that gets you to the burrow faster than flying. SBO learns from your trips how fast you fly, also over hills and trees, and how long each warp takes you, /sbotravel shows it. Group Nearby Burrows then uses the same times. Off compares the distances with the settings below.")
    }

    var dontWarpIfBurrowClose by boolean(true) {
        this.name = literal("Don't Warp If Close")
        this.description = literal("The warp key does nothing while you are within 60 blocks of the burrow, guess or rare mob it would warp to.")
    }

    var dontWarpWhileCocooned by boolean(true) {
        this.name = literal("Don't Warp While Cocooned")
        this.since = "0.9.1-beta.1"
        this.description = literal("The warp keys do nothing until the rare mob you cocooned hatches, for 20 seconds at most. Only for rare mobs you spawned.")
    }

    var warpDiff by int(22) {
        this.range = 0..60
        this.slider = true
        this.name = literal("Warp Block Difference")
        dependsOff(::warpByTravelTime)
        this.description = literal("The additional block difference to consider when warping to a waypoint. (0 to disable)")
    }

    var ignoreYLevel by boolean(false) {
        this.name = literal("Ignore Height for Castle and Wizard")
        this.description = literal("Ignores height when picking the closest warp, for the Wizard and Castle warps that are high up.")
    }

    var badWarpDistance by int(0) {
        this.range = 0..150
        this.name = literal("Bad Warp Distance")
        dependsOff(::warpByTravelTime)
        this.description = literal("Picks a good warp over a bad one when the bad one is less than this many blocks closer. Example: Castle over Crypt, getting out of the Crypt is slow. 0 turns it off.")
    }

    init {
        sub {
            this.title = "Warp Title"
        }
    }

    var showTitleWhenWarpAvailable by boolean(true) {
        this.name = literal("Warp Title")
        this.recommended = true
        this.description = literal("Shows a title when warping is faster than flying. Wait a moment before you warp: it updates when closer burrows show up.")
    }

    var warpTitleAsSubtitle by boolean(false) {
        this.name = literal("As Subtitle")
        depends(::showTitleWhenWarpAvailable)
        this.description = literal("Shows the warp title as a subtitle instead of title, reducing its size on screen. This will also cause it to move down slightly.")
    }
}
