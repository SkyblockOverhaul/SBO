package net.sbo.mod.settings

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import net.fabricmc.loader.api.FabricLoader
import net.sbo.mod.config.BooleanEntry
import net.sbo.mod.config.Category
import net.sbo.mod.config.Config
import net.sbo.mod.settings.categories.Burrows
import net.sbo.mod.settings.categories.ChatSettings
import net.sbo.mod.settings.categories.Drops
import net.sbo.mod.settings.categories.General
import net.sbo.mod.settings.categories.Performance
import net.sbo.mod.settings.categories.Privacy
import net.sbo.mod.settings.categories.RareMobs
import net.sbo.mod.settings.categories.Tools
import net.sbo.mod.settings.categories.Trackers
import java.nio.file.Files

// Moves the values of an older config.jsonc to where the settings are now, before the categories load it
internal object SettingsMigration {
    /** Version 10 imports HUD data on first activation once the account and GUI size are known. */
    const val VERSION = 10

    fun migrate(json: JsonObject) {
        val version = (json.get(Config.VERSION_KEY) as? JsonPrimitive)?.takeIf { it.isNumber }?.asInt ?: 0
        if (version < 1) toV1(json)
        if (version < 2) toV2(json)
        if (version < 3) toV3(json)
        if (version < 4) toV4(json)
        if (version < 5) toV5(json)
        if (version < 6) toV6(json)
        if (version < 7) toV7(json)
        if (version < 8) toV8(json)
        if (version < 9) toV9(json)
    }

    /**
     * The Spade category is gone, its settings are in Burrows now: Spade Guess and Find Max Chains under Guesses, the
     * others under Spade. A switched off group of Spade would switch off a whole group of Burrows, so its settings are
     * switched off one by one instead. The other way round works the same. Spade Guess joins the Guesses group of
     * Burrows. When Guesses was off and Spade Guess was on, Guesses is switched on and its old settings are switched
     * off one by one.
     */
    private fun toV9(json: JsonObject) {
        val disabled = (json.get(SPADE) as? JsonObject)?.get(Category.DISABLED_SUBS_KEY) as? JsonArray
        val spadeGuessOff = disabled != null && JsonPrimitive("Spade Guess") in disabled
        move(json, SPADE, Burrows.id, SPADE_SETTINGS)
        val burrows = json.get(Burrows.id) as? JsonObject ?: JsonObject().also { json.add(Burrows.id, it) }
        if (spadeGuessOff) {
            listOf("spadeGuess", "lookForMaxChains", "muteBuggedSpadeSounds").forEach { burrows.addProperty(it, false) }
        }
        val burrowsDisabled = burrows.get(Category.DISABLED_SUBS_KEY) as? JsonArray
        if (!spadeGuessOff && burrowsDisabled?.remove(JsonPrimitive(GUESSES)) == true) {
            OLD_GUESSES.forEach { burrows.addProperty(it, false) }
        }
        if (disabled != null && JsonPrimitive("Titles") in disabled) burrows.addProperty("spadeTitles", false)
        json.remove(SPADE)
    }

    /**
     * The Archfiend Helmet tracker got the tracker look settings. Who had every tracker in Legacy Look or with a
     * Background gets this one there too.
     */
    private fun toV8(json: JsonObject) {
        val trackers = json.get(Trackers.id) as? JsonObject ?: return
        val old = listOf("loot", "mobs", "stats", "coa", "chains", "lootshare").map(::JsonPrimitive)
        for (setting in listOf("legacyTrackers", "trackerBackground")) {
            val looks = trackers.get(setting) as? JsonArray ?: continue
            val added = JsonPrimitive("archfiend")
            if (old.all { it in looks } && added !in looks) looks.add(added)
        }
    }

    /**
     * Kill Time Message was split in two. It stays the party message. The chat line is now Kill Time Message of its own.
     * Who had it off does not get the chat line either.
     */
    private fun toV7(json: JsonObject) {
        val rareMobs = json.get(RareMobs.id) as? JsonObject ?: return
        if (rareMobs.boolean("sendKillTimeMessage") == false) rareMobs.addProperty("showKillTimeMessage", false)
    }

    /** Diana spam in Hide Messages became four groups. Who hid it before keeps every message hidden. */
    private fun toV6(json: JsonObject) {
        val hidden = (json.get(ChatSettings.id) as? JsonObject)?.get("hideMessages") as? JsonArray ?: return
        if (hidden.remove(JsonPrimitive("diana"))) DIANA_GROUPS.forEach(hidden::add)
    }

    /** Burrows per Hour moved from General to Privacy. */
    private fun toV5(json: JsonObject) {
        move(json, General.id, Privacy.id, listOf("bphSharing"))
    }

    /**
     * The categories were sorted into Diana, Quality of Life and SBO. Waypoints and Party Commands are gone,
     * Spade, Chat, Tools and Performance are new. Every setting kept its id and moves to its new category first.
     * Switched off groups move with their group. Then some settings got a switch of their own above them: Party
     * Commands, Low HP Alert, Spade Titles, Drop Announcer, Cocoon Alert and Waypoint Lines. Each switch is on when one
     * of its settings did something before, so nothing that worked stops. A setting the file does not have counts with
     * its default, like in a settings code that only holds changed values. Hide Own Coordinate Waypoints became
     * Coordinates in Hide Own Waypoints. The Curve Spade Guess is the only spade guess now, its switch is gone.
     */
    private fun toV4(json: JsonObject) {
        for ((from, to, ids) in MOVES) move(json, from, to, ids)
        for ((from, title, to, newTitle) in GROUP_MOVES) moveDisabledGroup(json, from, title, to, newTitle)
        REMOVED.forEach(json::remove)
        (json.get(Burrows.id) as? JsonObject)?.remove("curveSpadeGuess")
        addSwitch(json, ChatSettings, "partyCommands", COMMANDS)
        addSwitch(json, Burrows, "spadeTitles", listOf("showTitleWhenChainEnds", "showTitleWhenFailure"), at = SPADE)
        addSwitch(json, Drops, "dropAnnouncer", listOf("lootAnnouncerChat", "lootAnnouncerScreen", "lootAnnouncerParty"))
        addSwitch(json, RareMobs, "cocoonAlert", listOf("announceCocoon", "cocoonTitle"))
        addSwitch(json, Burrows, "waypointLines", listOf("guessAndBurrowLine", "inqLine"))
        (json.get(RareMobs.id) as? JsonObject)?.let { rareMobs ->
            val coordinates = rareMobs.remove("hideOwnCoordinateWaypoints")
            if ((coordinates as? JsonPrimitive)?.takeIf { it.isBoolean }?.asBoolean == true) {
                val hidden = rareMobs.get("hideOwnWaypoints") as? JsonArray ?: JsonArray().also { rareMobs.add("hideOwnWaypoints", it) }
                if (JsonPrimitive("coordinates") !in hidden) hidden.add("coordinates")
            }
            if (!rareMobs.has(LOW_HP_ALERT)) {
                val alertOn = HP_ALERTS.any { id -> rareMobs.number(id)?.let { it > 0.0 } == true }
                rareMobs.addProperty(LOW_HP_ALERT, alertOn)
            }
        }
    }

    /** Moves the settings [ids] from the category [from] to [to]. A setting [to] already has stays as it is. */
    private fun move(json: JsonObject, from: String, to: String, ids: List<String>) {
        val source = json.get(from) as? JsonObject ?: return
        val moving = ids.filter { source.has(it) }
        if (moving.isEmpty()) return
        val target = json.get(to) as? JsonObject ?: JsonObject().also { json.add(to, it) }
        for (id in moving) {
            val value = source.remove(id)
            if (!target.has(id)) target.add(id, value)
        }
    }

    /**
     * A group switched off in [from] under [title] is switched off in [to] under [newTitle]. A removed category keeps
     * its list until it is dropped, so one old group can go to two new ones.
     */
    private fun moveDisabledGroup(json: JsonObject, from: String, title: String, to: String, newTitle: String) {
        val disabled = (json.get(from) as? JsonObject)?.get(Category.DISABLED_SUBS_KEY) as? JsonArray ?: return
        if (JsonPrimitive(title) !in disabled) return
        if (from !in REMOVED) disabled.remove(JsonPrimitive(title))
        val target = json.get(to) as? JsonObject ?: JsonObject().also { json.add(to, it) }
        val targetDisabled = target.get(Category.DISABLED_SUBS_KEY) as? JsonArray ?: JsonArray().also { target.add(Category.DISABLED_SUBS_KEY, it) }
        if (JsonPrimitive(newTitle) !in targetDisabled) targetDisabled.add(newTitle)
    }

    /**
     * Sets the new [switch] of [category] on when one of the on/off settings [children] is on, a missing one with its
     * default. Left alone when the category is missing: then every child has its default and so does the switch.
     * [at] is the id the values are saved under when the settings are no longer in [category] there.
     */
    private fun addSwitch(json: JsonObject, category: Category, switch: String, children: List<String>, at: String = category.id) {
        val values = json.get(at) as? JsonObject ?: return
        if (values.has(switch)) return
        val defaults = category.entries.filterIsInstance<BooleanEntry>().associate { it.id to it.default }
        values.addProperty(switch, children.any { values.boolean(it) ?: defaults[it] ?: false })
    }

    private const val WAYPOINTS = "Waypoints"
    private const val SPADE = "Spade"
    private val SPADE_SETTINGS = listOf(
        "spadeGuess", "lookForMaxChains", "LookForMaxChainsColor", "muteBuggedSpadeSounds", "spadeTitles",
        "showTitleWhenChainEnds", "chainEndTitleDistance", "showTitleWhenFailure",
    )
    private const val GUESSES = "Guesses"
    private val OLD_GUESSES = listOf(
        "arrowGuess", "showArrowSubGuesses", "showTextOnSubGuess", "closeBurrowDetection", "avoidDeadMobHitbox",
    )
    private const val KEYBINDS = "Keybinds"
    private const val PARTY_COMMANDS = "Party Commands"
    private val REMOVED = listOf(WAYPOINTS, PARTY_COMMANDS)
    private const val LOW_HP_ALERT = "lowHpAlert"
    private val HP_ALERTS = listOf("hpAlert", "soundHpAlert")
    private val COMMANDS = listOf(
        "warpCommand", "allinviteCommand", "transferCommand", "moteCommand", "carrotCommand", "timeCommand", "tpsCommand",
        "dianaPartyCommands", "blockUser",
    )

    private data class Move(val from: String, val to: String, val ids: List<String>)

    private val MOVES = listOf(
        Move(Burrows.id, SPADE, SPADE_SETTINGS),
        Move(WAYPOINTS, Burrows.id, listOf(
            "waypointLines", "dianaLineWidth", "guessAndBurrowLine", "inqLine", "drawOptimalOrderLines", "OptimalOrderLineColor",
            "showBeaconBeam", "beamDistance", "lookAlike", "dynamicWaypointOpacity", "waypointOpacity", "waypointText",
            "waypointTextOpacity", "waypointTextShadow", "waypointTextScale", "showTimesDug", "showDistanceCutoff",
        )),
        Move(WAYPOINTS, RareMobs.id, listOf("RareMobColor", "hideOwnWaypoints", "hideOwnCoordinateWaypoints")),
        Move(WAYPOINTS, ChatSettings.id, listOf("patcherWaypoints", "OtherWaypointColor")),
        Move(PARTY_COMMANDS, ChatSettings.id, listOf("partyCommands") + COMMANDS),
        Move(General.id, ChatSettings.id, listOf("hideMessages", "assumeMuted", "phoenixAnnouncer")),
        Move(General.id, Tools.id, listOf(
            "fastAotv", "fastAotvDelay", "fastAotvJitter", "fastAotvEverywhere", "bobberOverlay", "legionOverlay", "pickuplogOverlay",
        )),
        Move(General.id, Performance.id, listOf(
            "hubChunkCache", "chunkCacheAreas", "chunkCacheWorkEverywhere", "chunkCacheHubIslandOnly", "chunkCacheRenderHubIslandOnly",
            "chunkCacheAboveServerOnly", "chunkCachePersistent",
        )),
    )

    private data class GroupMove(val from: String, val title: String, val to: String, val newTitle: String)

    private val GROUP_MOVES = listOf(
        GroupMove(Burrows.id, "Burrow Detection", Burrows.id, "Guesses"),
        GroupMove(Burrows.id, "Spade", SPADE, "Spade Guess"),
        GroupMove(Burrows.id, "Burrow Waypoint Customization", SPADE, "Titles"),
        GroupMove(WAYPOINTS, "Lines", Burrows.id, "Waypoints"),
        GroupMove(WAYPOINTS, "Beacon Beam", Burrows.id, "Waypoints"),
        GroupMove(WAYPOINTS, "Waypoint Look", Burrows.id, "Waypoint Look"),
        GroupMove(WAYPOINTS, "Other Waypoints", ChatSettings.id, "Chat Waypoints"),
        GroupMove(WAYPOINTS, "Other Waypoints", RareMobs.id, "Waypoints"),
        GroupMove(General.id, "Overlays", Tools.id, "Overlays"),
        GroupMove(General.id, "Chat", ChatSettings.id, "Chat"),
        GroupMove(General.id, "Items", Tools.id, "Items"),
        GroupMove(General.id, "Chunk Cache", Performance.id, "Chunk Cache"),
    )

    private fun JsonObject.boolean(id: String) = (get(id) as? JsonPrimitive)?.takeIf { it.isBoolean }?.asBoolean

    private fun JsonObject.number(id: String) = (get(id) as? JsonPrimitive)?.takeIf { it.isNumber }?.asDouble

    /**
     * The guess and burrow colors moved from Waypoints into Burrows' Burrow Waypoint Customization, which was the Guesses
     * sub. The Spade Guess Optimizer is gone, its color is Look For Max Chains' now.
     */
    private fun toV3(json: JsonObject) {
        val burrows = json.get(Burrows.id) as? JsonObject ?: JsonObject().also { json.add(Burrows.id, it) }
        (json.get(WAYPOINTS) as? JsonObject)?.let { waypoints ->
            for (id in MOVED_COLORS) waypoints.remove(id)?.let { if (!burrows.has(id)) burrows.add(id, it) }
        }
        burrows.remove("SpadeGuessOptimizerColor")?.let { if (!burrows.has("LookForMaxChainsColor")) burrows.add("LookForMaxChainsColor", it) }
        (burrows.get(Category.DISABLED_SUBS_KEY) as? JsonArray)?.let { disabled ->
            if (disabled.remove(JsonPrimitive("Guesses"))) disabled.add("Burrow Waypoint Customization")
        }
    }

    private val MOVED_COLORS = listOf("ClosestGuessColor", "OtherGuessColor", "SubGuessColor", "StartColor", "MobColor", "TreasureColor")

    /**
     * Takes the SBO keys over from options.txt into the Keybinds category. Until 0.7.3 they were Minecraft key mappings,
     * saved there as "key_<mapping>:<key>", and Minecraft drops them the next time it saves its options.
     */
    private fun toV2(json: JsonObject) {
        val options = FabricLoader.getInstance().gameDir.resolve("options.txt")
        val lines = runCatching { Files.readAllLines(options) }.getOrNull() ?: return
        val keybinds = json.get(KEYBINDS) as? JsonObject ?: JsonObject().also { json.add(KEYBINDS, it) }
        for (line in lines) {
            val mapping = line.substringBefore(':').removePrefix("key_")
            val id = OLD_KEY_MAPPINGS[mapping] ?: continue
            val key = line.substringAfter(':', "").trim()
            if (key.isNotEmpty() && !keybinds.has(id)) keybinds.addProperty(id, key)
        }
    }

    /** Old Minecraft key mapping name to the id of its setting, in the Keybinds category of then. */
    private val OLD_KEY_MAPPINGS = mapOf(
        "key.sbo-kotlin.guess_warp" to "guessWarpKey",
        "key.sbo-kotlin.rare_mob_warp" to "rareMobWarpKey",
        "key.sbo-kotlin.general_warp" to "generalWarpKey",
        "key.sbo-kotlin.send_coords" to "sendCoordsKey",
        "key.sbo-kotlin.sphinx_solver" to "sphinxSolverKey",
        "key.sbo-kotlin.clear_rare_mob_world_waypoints" to "clearRareMobWorldWaypointsKey",
    )

    // The Diana category was split into Burrows, Waypoints, Warps, Rare Mobs, Trackers and Drops.
    // Customization, Medal and QOL went into those and General. Every setting kept its id, so it is
    // found by id; dropdown values and the settings merged into one (message hiders, medal clips, price overrides) are converted.
    private fun toV1(json: JsonObject) {
        val values = HashMap<String, JsonElement>()
        for (name in OLD_SUB_SWITCHES.keys) {
            val old = json.remove(name) as? JsonObject ?: continue
            for ((id, value) in old.entrySet()) {
                if (id != Category.DISABLED_SUBS_KEY) values[id] = value
            }
            // The subs don't exist anymore, so their switched off settings are turned off themselves
            (old.get(Category.DISABLED_SUBS_KEY) as? JsonArray)?.forEach { title ->
                val ids = (title as? JsonPrimitive)?.takeIf { it.isString }?.let { OLD_SUB_SWITCHES[name]?.get(it.asString) }
                ids?.forEach { values[it] = JsonPrimitive(false) }
            }
        }
        if (values.isEmpty()) return

        fun on(id: String, default: Boolean) = (values[id] as? JsonPrimitive)?.takeIf { it.isBoolean }?.asBoolean ?: default

        // Dropdowns and multi selects saved enum names, their option ids are those names in lower case
        for (id in ENUM_SETTINGS) {
            values[id] = values[id]?.let(::lowercase) ?: continue
        }

        // Your own coordinate waypoints were the "normal" option of Hide Own Waypoints, now they are its "coordinates" option
        (values["hideOwnWaypoints"] as? JsonArray)?.let { hidden ->
            values["hideOwnWaypoints"] = JsonArray().apply { hidden.forEach { add(if (it == JsonPrimitive("normal")) JsonPrimitive("coordinates") else it) } }
        }

        if (HIDDEN_MESSAGES.keys.any { it in values }) {
            values["hideMessages"] = ids(HIDDEN_MESSAGES.filterKeys { on(it, false) }.values)
        }
        if (MEDAL_CLIPS.keys.any { it in values }) {
            values["medalClips"] = ids(MEDAL_CLIPS.filterKeys { on(it, true) }.values)
        }
        val price = when {
            on("ironmanOverrides", false) -> "npc_only"
            on("npcPriceOverrides", false) -> "npc_items"
            else -> null
        }
        price?.let { values["priceSource"] = JsonPrimitive(it) }

        // Until 0.7.2-beta.1 only the CoA tracker had the new look, with its own three settings; now they cover every tracker
        if ("legacyTrackers" !in values && on("coaTrackerLegacy", false)) values["legacyTrackers"] = ids(listOf("coa"))
        if ("trackerFont" !in values) {
            (values["coaTrackerFont"] as? JsonPrimitive)?.takeIf { it.isString }?.let { values["trackerFont"] = JsonPrimitive(it.asString.lowercase()) }
        }
        if ("trackerBackground" !in values && !on("coaTrackerBackground", true)) {
            values["trackerBackground"] = ids(listOf("loot", "mobs", "stats", "chains", "lootshare"))
        }

        for (category in Settings.children) {
            val target = json.get(category.id) as? JsonObject ?: JsonObject().also { json.add(category.id, it) }
            for (entry in category.entries) {
                if (!target.has(entry.id)) values[entry.id]?.let { target.add(entry.id, it) }
            }
        }
    }

    private fun ids(ids: Collection<String>) = JsonArray().apply { ids.forEach(::add) }

    private fun lowercase(value: JsonElement): JsonElement = when (value) {
        is JsonPrimitive if value.isString -> JsonPrimitive(value.asString.lowercase())
        is JsonArray -> JsonArray().apply { value.forEach { add(lowercase(it)) } }
        else -> value
    }

    private val ENUM_SETTINGS = listOf(
        "lootTracker", "mobTracker", "coaTracker", "lootSort", "mobSort", "statsSort", "trackerFont", "bazaarSettingDiana",
        "legacyTrackers", "trackerBackground", "allowedWarps", "ShareMobs", "ReceiveMobs", "NoShurikenMobs", "hideOwnWaypoints",
    )

    /** What Diana spam in Hide Messages became. */
    private val DIANA_GROUPS = listOf("spade", "warping", "burrows", "burrow_loot")

    // Old switch to the option of the setting that replaced it
    private val HIDDEN_MESSAGES = mapOf(
        "dianaMessageHider" to "diana",
        "hideAutoPetMSG" to "autopet",
        "hideImplosionMSG" to "implosion",
        "hideSacksMSG" to "sacks",
    )

    private val MEDAL_CLIPS = mapOf(
        "medalChimeraEnabled" to "chimera",
        "medalWoolEnabled" to "shimmering_wool",
        "medalBrainFoodEnabled" to "brain_food",
        "medalMinosRelicEnabled" to "minos_relic",
        "medalMantiCoreEnabled" to "manti_core",
        "medalFatefulStingerEnabled" to "fateful_stinger",
        "medalDaedalusStickEnabled" to "daedalus_stick",
        "medalBraidedGriffinFeatherEnabled" to "braided_griffin_feather",
        "medalMythologicalDyeEnabled" to "mythological_dye",
        "medalMythTheFishEnabled" to "myth_the_fish",
        "medalCrownOfGreedEnabled" to "crown_of_greed",
        "medalHiltOfRevelationsEnabled" to "hilt_of_revelations",
        "medalWashedUpSouvenirEnabled" to "washed_up_souvenir",
        "medalDwarfTurtleShelmetEnabled" to "dwarf_turtle_shelmet",
        "medalCrochetTigerPlushieEnabled" to "crochet_tiger_plushie",
        "medalAntiqueRemediesEnabled" to "antique_remedies",
        "medalCretanUrnEnabled" to "cretan_urn",
    )

    // The on/off settings in every old sub that could be switched off, by category and subtitle
    private val OLD_SUB_SWITCHES: Map<String, Map<String, List<String>>> = mapOf(
        "Diana" to mapOf(
            "Diana Burrows" to listOf("spadeGuess", "curveSpadeGuess", "highlightChainEnds", "showChainStep", "arrowGuess", "closeBurrowDetection"),
            "Diana Burrows Preferences" to listOf(
                "showArrowSubGuesses", "showTextOnSubGuess", "drawOptimalOrderLines", "showBeaconBeam", "showTitleWhenFailure",
                "showTitleWhenChainEnds", "muteBuggedSpadeSounds", "ongoingChainsDisplay", "simpleChainsOverlayMode",
            ),
            "Diana Warp" to listOf("showTitleWhenWarpAvailable", "dontWarpIfBurrowClose", "ignoreYLevel"),
            "Diana Tracker" to listOf(
                "assumeAllLS", "npcPriceOverrides", "ironmanOverrides", "excludeCoinsFromProfit", "hideUnobtainedItems", "combineLootLines",
                "statsTracker", "hideLsStats", "resetSessionOnGameRestart", "magicFindTracker", "fourEyedFish", "sendSinceMessage", "sendKillTimeMessage",
            ),
            "Diana Announcer" to listOf("lootAnnouncerChat", "hiltDropMessage", "lootAnnouncerScreen", "announceCrownOfGreed", "lootAnnouncerParty"),
            "Diana Waypoints" to listOf("guessAndBurrowLine", "inqLine"),
            "Rare Mobs" to listOf(
                "shareRareMob", "shareRareMobInPublicChat", "receiveRareMob", "scanWorldForRareMob", "HighlightRareMobs", "lootshareDisplay",
                "lootshareMessage", "lootshareDamageMessage", "lootsharePartyOverlay", "announceCocoon", "cocoonTitle", "noShurikenOverlay",
            ),
            "Other" to listOf("mythosMobHp", "sphinxSolver"),
        ),
        "General" to mapOf(
            "Overlays" to listOf("bobberOverlay", "legionOverlay"),
            "Waypoints" to listOf("patcherWaypoints"),
            "Accessibility" to listOf("assumeMuted"),
            "Achievements" to listOf("disableAchievements", "achievementsButton"),
            "Chunk Cache" to listOf("hubChunkCache", "chunkCacheWorkEverywhere", "chunkCacheHubIslandOnly", "chunkCacheRenderHubIslandOnly", "chunkCacheAboveServerOnly"),
        ),
        "Customization" to mapOf(
            "Waypoint Customization" to listOf("lookAlike", "dynamicWaypointOpacity", "waypointTextShadow", "showTimesDug"),
            "Warp Title Customization" to listOf("warpTitleAsSubtitle"),
        ),
        "Medal" to mapOf(
            // The clip switches all needed "Enable Medal Clips", so turning that off is enough and keeps the selected drops
            "Medal Clips" to listOf("medalEnabled"),
        ),
        "QOL" to emptyMap(),
    )
}
