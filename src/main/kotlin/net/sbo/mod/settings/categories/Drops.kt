package net.sbo.mod.settings.categories

import net.sbo.mod.config.Category
import net.sbo.mod.config.Option
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.diana.DropMessages
import net.sbo.mod.settings.previews.MessageKind
import net.sbo.mod.settings.previews.MessagePreview
import net.sbo.mod.settings.previews.MessageProps

object Drops : Category("Drops") {
    override val section = "Diana"
    override val description = "What happens when you drop something: chat and screen announcements, the drop messages and Medal clips."
    override val sharedByDefault = false

    enum class MedalDrop(override val label: String) : Option {
        CHIMERA("Chimera"),
        SHIMMERING_WOOL("Shimmering Wool"),
        BRAIN_FOOD("Brain Food"),
        LOOTING_7("Looting 7"),
        MINOS_RELIC("Minos Relic"),
        MANTI_CORE("Manti-core"),
        FATEFUL_STINGER("Fateful Stinger"),
        DAEDALUS_STICK("Daedalus Stick"),
        BRAIDED_GRIFFIN_FEATHER("Braided Griffin Feather"),
        MYTHOLOGICAL_DYE("Mythological Dye"),
        MYTH_THE_FISH("Myth the Fish"),
        CROWN_OF_GREED("Crown of Greed"),
        HILT_OF_REVELATIONS("Hilt of Revelations"),
        WASHED_UP_SOUVENIR("Washed-up Souvenir"),
        DWARF_TURTLE_SHELMET("Dwarf Turtle Shelmet"),
        CROCHET_TIGER_PLUSHIE("Crochet Tiger Plushie"),
        ANTIQUE_REMEDIES("Antique Remedies"),
        CRETAN_URN("Cretan Urn"),
    }

    /** The drops with a chat, title or party announce. The constant name is the item id. */
    enum class AnnounceDrop(override val label: String) : Option {
        CHIMERA("Chimera"),
        SHIMMERING_WOOL("Shimmering Wool"),
        BRAIN_FOOD("Brain Food"),
        LOOTING_7("Looting 7"),
        MINOS_RELIC("Minos Relic"),
        MANTI_CORE("Manti-core"),
        FATEFUL_STINGER("Fateful Stinger"),
        DAEDALUS_STICK("Daedalus Stick"),
        BRAIDED_GRIFFIN_FEATHER("Braided Griffin Feather"),
        MYTHOLOGICAL_DYE("Mythological Dye"),
        MYTH_THE_FISH("Myth the Fish"),
        CROWN_OF_GREED("Crown of Greed"),
        HILT_OF_REVELATIONS("Hilt of Revelations"),
    }

    init {
        sub {
            this.title = "Announcer"
        }
    }

    var dropAnnouncer by boolean(true) {
        this.name = literal("Drop Announcer")
        this.description = literal("Announces your rare drops in chat, on screen and in party chat. Pick where and which drops below.")
    }

    var lootAnnouncerChat by boolean(true) {
        this.name = literal("Chat")
        depends(::dropAnnouncer)
        this.description = literal("Announces relic/shelmet/plushie/remedies in chat.")
    }

    var hiltDropMessage by boolean(true) {
        this.name = literal("Hilt Drop Message")
        this.description = literal("Sends rare drop message for Hilt of Revelations, since Hypixel does not send one.")
    }

    var lootAnnouncerScreen by boolean(true) {
        this.name = literal("Screen")
        depends(::dropAnnouncer)
        this.description = literal("Announces chimera/stick/relic on screen.")
    }

    var announceCrownOfGreed by boolean(true) {
        this.name = literal("Crown of Greed Title")
        this.description = literal("Whether you want \"§6Crown Of Greed§r\" to appear on your screen when dropping one")
    }

    var lootAnnouncerParty by boolean(true) {
        this.name = literal("Party")
        depends(::dropAnnouncer)
        this.description = literal("Announces chimera/wool/stinger/food in party chat.")
    }

    var announcedDrops by options(AnnounceDrop.entries) {
        this.name = literal("Drops")
        depends(::dropAnnouncer)
        this.since = "0.8.1-beta.4"
        this.description = literal("The drops that get a chat, screen and party announce. Deselected drops are still tracked.")
    }

    var sendSinceMessage by boolean(true) {
        this.name = literal("Mobs Since Message")
        this.description = literal("Sends the chat Message with stat: [SBO] Took 120 Mobs to get a Minos Inquisitor!")
    }

    init {
        sub {
            this.title = "Custom Drop Messages"
            this.description = "Leave empty to use the default, the template icon inserts a template to start from and the reset icon clears the field. Use {mf} for Magic Find, {amount} for the drop amount this event, {since} for the mobs it took, {price} for the price, {percentage} for the drop/mob ratio and {lstext} for (LS) on lootshare drops. Colors can be used with & and a color code (stripped when announcing to party)."
        }
    }

    var customChimeraMessage: Array<String> by strings("") {
        this.template = "&6[SBO] &6&lRARE DROP! &dChimera! &b+{mf} ✯ Magic Find &b#{amount}"
        this.name = literal("Chimera")
        this.preview = { MessagePreview(MessageProps(MessageKind.DROP, ::customChimeraMessage)) }
        this.description = literal("{since}: inquisitor it took to drop the chim.")
    }

    var customManticoreMessage: Array<String> by strings("") {
        this.template = "&6[SBO] &6&lRARE DROP! &6Manti-Core! &b+{mf} ✯ Magic Find &b#{amount}"
        this.name = literal("Manti-core")
        this.preview = { MessagePreview(MessageProps(MessageKind.DROP, ::customManticoreMessage)) }
        this.description = literal("{since}: manti it took to drop the core.")
    }

    var customFatefulStingerMessage: Array<String> by strings("") {
        this.template = "&6[SBO] &6&lRARE DROP! &dFateful Stinger! &b+{mf} ✯ Magic Find &b#{amount}"
        this.name = literal("Fateful Stinger")
        this.preview = { MessagePreview(MessageProps(MessageKind.DROP, ::customFatefulStingerMessage)) }
        this.description = literal("{since}: manti it took to drop the stinger.")
    }

    var customBrainFoodMessage: Array<String> by strings("") {
        this.template = "&6[SBO] &6&lRARE DROP! &5Brain Food! &b+{mf} ✯ Magic Find &b#{amount}"
        this.name = literal("Brain Food")
        this.preview = { MessagePreview(MessageProps(MessageKind.DROP, ::customBrainFoodMessage)) }
        this.description = literal("{since}: sphinx it took to drop the food.")
    }

    var customLootingMessage: Array<String> by strings("") {
        this.template = "&6[SBO] &6&lRARE DROP! &dLooting 7! &b+{mf} ✯ Magic Find &b#{amount}"
        this.name = literal("Looting 7")
        this.preview = { MessagePreview(MessageProps(MessageKind.DROP, ::customLootingMessage)) }
        this.since = "0.8.0"
        this.description = literal("{since}: sphinx it took to drop the Looting 7 book.")
    }

    var customShimmeringWoolMessage: Array<String> by strings("") {
        this.template = "&6[SBO] &6&lRARE DROP! &6Shimmering Wool! &b+{mf} ✯ Magic Find &b#{amount}"
        this.name = literal("Shimmering Wool")
        this.preview = { MessagePreview(MessageProps(MessageKind.DROP, ::customShimmeringWoolMessage)) }
        this.description = literal("{since}: kings it took to drop the wool.")
    }

    init {
        button {
            title = "Send All Test Messages"
            text = "Send Test"
            description = "Sends a test message for all rare drop messages."
            onClick {
                if (DropMessages.checkCustomDropMessage("Chimera", 400, false).first) {
                    val drops = mutableListOf<String>()
                    if (customChimeraMessage.isNotEmpty()) drops.add("Chimera")
                    if (customBrainFoodMessage.isNotEmpty()) drops.add("Brain Food")
                    if (customLootingMessage.isNotEmpty()) drops.add("Looting")
                    if (customShimmeringWoolMessage.isNotEmpty()) drops.add("Wool")
                    if (customManticoreMessage.isNotEmpty()) drops.add("Core")
                    if (customFatefulStingerMessage.isNotEmpty()) drops.add("Stinger")

                    for (drop: String in drops) {
                        Chat.chat(
                            DropMessages.checkCustomDropMessage(drop, 400, false).second
                        )
                    }
                }
            }
        }
    }

    init {
        sub {
            this.title = "Medal Clips"
            this.description = "Saves Medal clips on Diana drops. Requires Medal to be running locally."
        }
    }

    var medalEnabled by boolean(false) {
        this.name = literal("Medal Clips")
        this.description = literal("Saves Medal clips on selected Diana drops")
    }

    // Was one Clip ... switch per drop
    var medalClips by options(MedalDrop.entries) {
        this.name = literal("Drops")
        this.since = "0.7.2-beta.2"
        depends(::medalEnabled)
        this.description = literal("The drops that save a Medal clip.")
    }

    var medalClipDurationSeconds by int(30) {
        this.range = 1..120
        this.slider = true
        this.name = literal("Length")
        depends(::medalEnabled)
        this.description = literal("How long Medal clips should be")
    }

    var medalCaptureDelayMs by int(10000) {
        this.range = 0..60000
        this.slider = true
        this.name = literal("Capture Delay")
        depends(::medalEnabled)
        this.description = literal("Delay before Medal captures clips")
    }
}
