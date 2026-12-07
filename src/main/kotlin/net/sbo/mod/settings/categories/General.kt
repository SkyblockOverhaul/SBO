package net.sbo.mod.settings.categories

import net.sbo.mod.config.Category
import net.sbo.mod.config.Option
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.guis.ResetDataGui
import net.sbo.mod.guis.SoundsGui
import net.sbo.mod.utils.overlay.OverlayEditScreen

object General : Category("General") {
    override val description = "Everything that isn't only for Diana: overlays, chat, achievements, sounds and the chunk cache."

    enum class HiddenMessage(override val label: String, override val description: String) : Option {
        DIANA("Diana spam", "The treasure arrow hint, ability cooldown, Warping..., blocks in the way, no burrow found, burrow defenders, burrow dug, Griffin Feather, Mythos Fragment and dug out coins messages."),
        AUTOPET("Autopet", "All autopet messages."),
        IMPLOSION("Implosion", "All implosion messages."),
        SACKS("Sacks", "All sack messages."),
        KILL_COMBO("Kill Combo", "The Kill Combo gain and expired messages."),
        LOOTSHARE("Lootshare", "Only hides the lootshare party messages of SBO users in chat. The lootshare party overlay still sees them and keeps working."),
        CHARM("Charm", "The CHARM shard messages of Diana mobs."),
        COCOON("Cocoon", "The CAUGHT cocoon messages."),
    }

    /** A choice without an off option, so Toggle Everything Off and Disable All New Settings leave it alone. */
    enum class BphSharing(override val label: String, override val description: String) : Option {
        SHARE("Share", "Your Diana burrows and playtime go to the SBO API, the party finder shows your burrows per hour."),
        KEEP("Don't share", "Nothing goes to the SBO API and the party finder shows no burrows per hour for you. Your trackers keep counting."),
    }

    var toggleEverythingOff by boolean(false) {
        this.name = literal("Toggle Everything Off")
        this.since = "0.8.1-beta.2"
        this.description = literal("Temporarily switches off boolean settings and modes with an Off option. Turn it off to resume using your saved settings.")
    }

    init {
        sub {
            this.title = "New Settings"
        }
    }

    var disableNewSettings by boolean(false) {
        this.name = literal("Disable All New Settings")
        this.inverted = true
        this.description = literal("New features that would be on right after an update start switched off instead. What's New at the top of the settings lists them, with what they do, so you can turn on the ones you want.")
    }

    init {
        sub {
            this.title = "Overlays"
        }
    }

    var bobberOverlay by boolean(false) {
        this.name = literal("Bobber Overlay")
        this.description = literal("Tracks the number of bobbers near you /sboguis to move the overlay.")
    }

    var legionOverlay by boolean(false) {
        this.name = literal("Legion Overlay")
        this.description = literal("Tracks the players near you for legion buff /sboguis to move the overlay.")
    }

    var pickuplogOverlay by boolean(false) {
        this.name = literal("Pickup Log Overlay")
        this.description = literal("Displays a pickup log in an overlay like sba. /sboguis to move the overlay.")
    }

    init {
        button {
            title = "Move GUI's"
            text = "Move GUI's"
            description = "Opens Move GUI's Menu, you can also use /sboguis to open it."
            onClick {
                mc.schedule {
                    mc.setScreen(OverlayEditScreen())
                }
            }
        }

        sub {
            this.title = "Chat"
        }
    }

    // Was one Hide ... Messages switch each
    var hideMessages by options<HiddenMessage> {
        this.name = literal("Hide Messages")
        this.since = "0.8.1-beta.4"
        this.description = literal("Chat messages to hide, hover an option for which ones.")
    }

    var assumeMuted by boolean(false) {
        this.name = literal("Assume Muted")
        this.description = literal("Assumes you are muted and instead of running /pc to send mod messages always prefers to send them client-side to yourself only.")
    }

    var phoenixAnnouncer by boolean(true) {
        this.name = literal("Phoenix Announcer")
        this.description = literal("Announces on screen when you drop a phoenix pet.")
    }

    init {
        sub {
            this.title = "Items"
        }
    }

    var fastAotv by boolean(false) {
        this.name = literal("Fast AOTV")
        this.since = "0.8.0"
        this.description = literal("While you hold right click with an Aspect of the Void, it is used every few ticks (set below) instead of Minecraft's default of every 4 ticks. Never faster than spam clicking and it stops when you let go. Only in the hub with a Diana spade in your inventory, unless Fast AOTV Everywhere is on. Easier on your hand. Idea from Nopo Mod. §c⚠ USE AT YOUR OWN RISK ⚠")
        this.warning = "Each use is sent to Hypixel like a right click, up to 10 a second. Hypixel could see that as an autoclicker."
    }

    // Never faster than 10 uses a second, what spam clicking reaches
    var fastAotvDelay by int(3) {
        this.range = 2..4
        this.slider = true
        this.name = literal("Fast AOTV Delay")
        this.since = "0.8.0"
        depends(::fastAotv)
        this.description = literal("Ticks between uses while holding right click (20 ticks = 1 second): 2 is 10 uses a second, about spam clicking, 4 is Minecraft's default.")
    }

    var fastAotvJitter by boolean(false) {
        this.name = literal("Tick Jitter")
        this.since = "0.8.1-beta.1"
        depends(::fastAotv)
        this.description = literal("Now and then a use takes a tick more or less than the delay above, so the pace isn't perfectly even. 2 ticks then is about 9-10 uses a second, 3 about 6-7. Never faster than 2 ticks. Does nothing on 4 ticks, Minecraft's default.")
    }

    var fastAotvEverywhere by boolean(false) {
        this.name = literal("Fast AOTV Everywhere")
        this.since = "0.8.1-beta.5"
        depends(::fastAotv)
        this.description = literal("Fast AOTV works everywhere, not only in the hub with a Diana spade in your inventory.")
    }

    init {
        sub {
            this.title = "Achievements"
        }
    }

    var disableAchievements by boolean(false) {
        this.name = literal("Disable Achievements")
        this.inverted = true
        this.description = literal("Disables the SBO Achievements. Note that, internally your achievements will still be tracked and unlocked, just that you won't be notified in chat, via a title, and a sound, when one unlocks, if this option is enabled.")
    }

    var achievementsButton by boolean(true) {
        this.name = literal("Achievements Button")
        this.description = literal("Shows the SBO Achievements button in the pause menu.")
    }

    init {
        sub {
            this.title = "Sounds"
        }

        button {
            title = "Sound Settings"
            text = "Configure"
            description = "Open the sound GUI: sounds, volumes, master volume and the sound folder."
            onClick {
                SoundsGui.open()
            }
        }

        sub {
            this.title = "Your Data"
        }

        button {
            title = "Reset Data"
            text = "Open"
            description = "Resets settings, trackers or other data on this PC, in the cloud or both. Also /sboresetdata."
            onClick {
                mc.schedule { ResetDataGui.open() }
            }
        }
    }

    var bphSharing by option(BphSharing.SHARE) {
        this.name = literal("Burrows per Hour")
        this.since = "0.8.1-beta.4"
        this.description = literal("Sends your Diana burrows and playtime to the SBO API so the party finder can show your burrows per hour.")
    }

    init {
        sub {
            this.title = "Chunk Cache"
        }
    }

    var hubChunkCache by boolean(true) {
        this.name = literal("Chunk Cache")
        this.description = literal("Keeps chunks after the server unloads them and keeps rendering them up to your render distance, so each chunk only loads once per session and arrow guesses see far away. Only in the areas below. Paused while Bobby is enabled, turn Bobby off to use this instead (starts from your next lobby).")
    }

    var chunkCacheAreas by strings("Hub") {
        this.name = literal("Chunk Cache Areas")
        depends(::hubChunkCache)
        this.description = literal("Areas to cache, one per line (or separated by commas). Write the name exactly as it shows after \"Area:\" in the tab list, e.g. Hub, The Park or Dwarven Mines; upper/lower case doesn't matter. Each area needs memory for every chunk you saw, until you disconnect. With Save Chunk Cache to Disk the saved chunks count too.")
    }

    var chunkCacheWorkEverywhere by boolean(false) {
        this.name = literal("Chunk Cache Work Everywhere")
        this.since = "0.7.2-beta.1"
        depends(::hubChunkCache)
        this.description = literal("Caches chunks in every SkyBlock area without listing each area above. Chunk Cache Areas is ineffective while this is enabled, since the cache works everywhere.")
    }

    var chunkCacheHubIslandOnly by boolean(true) {
        this.name = literal("Cache Hub Island Only")
        depends(::hubChunkCache)
        this.description = literal("Only limits caching while in the Hub: caches chunks of the Hub island itself, not the islands visible from it (The Park, Spider's Den, The Barn...). Other areas are unaffected and cache all chunks. Less memory and better performance in the Hub, but other islands stop rendering beyond the server's view distance. Within server view distance, they still render.")
    }

    var chunkCacheRenderHubIslandOnly by boolean(false) {
        this.name = literal("Render Hub Island Only")
        depends(::chunkCacheHubIslandOnly)
        this.description = literal("Only affects rendering while in the Hub: only renders chunks of the Hub island itself or overlapping chunks with parts connected to Hub. Other areas are unaffected. Will make large parts of other islands such as The Park, Spider's Den, The Barn etc. not render, improving performance. This is an addition on top of Cache Hub Island Only (needs it enabled), making it not render these chunks at all, even if the server sent them and you are in server view distance.")
    }

    var chunkCacheAboveServerOnly by boolean(false) {
        this.name = literal("Only Above Server Render Distance")
        depends(::hubChunkCache)
        this.description = literal("Only runs the Chunk Cache while your render distance is higher than the server's (Hypixel: 8). Below that it only helps right after switching lobbies, so this saves a bit of performance.")
    }

    var chunkCachePersistent by boolean(false) {
        this.name = literal("Save Chunk Cache to Disk")
        this.since = "0.8.1-beta.4"
        depends(::hubChunkCache)
        this.description = literal("Saves the cached chunks to config/sbo/chunk-cache when you disconnect or close the game, and loads them again the next time you join that area. Far chunks then show right away, even after a restart. Uses disk space and the same memory as the chunks you saw. Chunks the server sends always replace the saved ones.")
    }
}
