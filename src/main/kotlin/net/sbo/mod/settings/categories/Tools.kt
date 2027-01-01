package net.sbo.mod.settings.categories

import net.sbo.mod.SBO.mc
import net.sbo.mod.config.Category
import net.sbo.mod.config.Option
import net.sbo.mod.guis.ScreenBack
import net.sbo.mod.utils.overlay.OverlayEditScreen

object Tools : Category("Tools") {

    override val description = "Fast AOTV, Century Cake reminders and the overlays."

    override val section = "Quality of Life"
    override val sharedByDefault = false

    init {
        sub {
            this.title = "Items"
        }
    }

    var fastAotv by boolean(false) {
        this.name = literal("Fast AOTV")
        this.since = "0.8.0"
        this.description = literal("While you hold right click with an Aspect of the Void, it is used every few ticks instead of every 4. Never faster than spam clicking. Only in the hub with a Diana spade in your inventory, unless Outside the Hub is on. Idea from Nopo Mod. §c⚠ USE AT YOUR OWN RISK ⚠")
        this.warning = "Each use is sent to Hypixel like a right click, up to 10 a second. Hypixel could see that as an autoclicker."
    }

    // Never faster than 10 uses a second, what spam clicking reaches
    var fastAotvDelay by int(3) {
        this.range = 2..4
        this.slider = true
        this.name = literal("Use Delay")
        this.since = "0.8.0"
        depends(::fastAotv)
        this.description = literal("Ticks between uses (20 ticks are 1 second). 2 is about spam clicking, 4 is the Minecraft default.")
    }

    var fastAotvJitter by boolean(false) {
        this.name = literal("Tick Jitter")
        this.since = "0.8.1-beta.1"
        depends(::fastAotv)
        this.description = literal("Now and then a use takes a tick more or less, so the pace is not perfectly even. Never faster than 2 ticks, does nothing at 4.")
    }

    var fastAotvDisableWhileSneaking by boolean(true) {
        this.name = literal("Disable While Sneaking")
        this.since = "0.9.1-beta.1"
        depends(::fastAotv)
        this.description = literal("Use Minecraft's normal right-click delay while sneaking with an Aspect of the Void.")
    }

    var fastAotvEverywhere by boolean(false) {
        this.name = literal("Outside the Hub")
        this.since = "0.8.1-beta.5"
        depends(::fastAotv)
        this.description = literal("Fast AOTV works everywhere, not only in the hub with a Diana spade in your inventory.")
    }

    enum class HubPortal(override val label: String) : Option {
        RIFT("The Rift"),
        SPIDERS_DEN("Spider's Den"),
    }

    // Keep the original config key so existing players retain their on/off setting.
    var preventRiftEntry by boolean(false) {
        this.name = literal("Portal Blocker")
        this.since = "0.9.0"
        this.description = literal("Stops you from walking into selected Hub portals while you have a Diana spade. Only the Rift also blocks AOTV use. §c⚠ USE AT YOUR OWN RISK ⚠")
        this.warning = "It never presses a key for you, but it ignores your movement keys in front of a portal, and AOTV use at the Rift. This is a gray zone, Hypixel neither explicitly approves nor disallows it."
    }

    var blockedPortals by options(HubPortal.entries) {
        this.name = literal("Blocked Portals")
        this.since = "0.9.0"
        this.description = literal("Choose which portals to avoid. Only your movement keys are stopped, so with a lot of speed or a jump you can still slide in.")
        depends(::preventRiftEntry)
    }

    init {
        sub {
            this.title = "Century Cake"
        }
    }

    var cakeReminder by boolean(false) {
        this.name = literal("Century Cake Reminder")
        this.since = "0.8.1"
        this.description = literal("Reminds you in chat and with a toast when your Magic Find or Tracking Century Cake ran out.")
    }

    // Both without a since: Disable All New Settings would turn them off too, then the reminder does nothing once it is turned on
    var cakeReminderOnJoin by boolean(true) {
        this.name = literal("On Join")
        depends(::cakeReminder)
        this.description = literal("Reminds you when you join SkyBlock. Also when SBO does not know when you ate the cake.")
    }

    var cakeReminderHourly by boolean(true) {
        this.name = literal("Hourly")
        depends(::cakeReminder)
        this.description = literal("Reminds you when a cake runs out and then every hour until you eat a new one.")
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
                    ScreenBack.open { OverlayEditScreen().also { mc.gui.setScreen(it) } }
                }
            }
        }
    }
}
