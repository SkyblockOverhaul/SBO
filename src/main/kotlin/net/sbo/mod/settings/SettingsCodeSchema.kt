package net.sbo.mod.settings

import net.sbo.mod.config.CodeSchema

/**
 * Frozen schemas for compact [Settings] share codes.
 *
 * Schema 1 is frozen once shipped. Never edit, remove or reorder its parts, entries or dictionary.
 * New settings still export and import automatically through the string fallback, or can be added in a new schema id.
 */
internal object SettingsCodeSchema {
    private const val DICTIONARY_V1 =
        "coordinates inq manticore king sphinx off total event session default price_desc price_asc amount_desc amount_asc " +
            "custom year doubled deleted highest lowest instasell selloffer market npc_items npc_only minecraft inter loot " +
            "mobs stats coa chains lootshare archfiend chimera shimmering_wool brain_food looting_7 minos_relic manti_core " +
            "fateful_stinger daedalus_stick braided_griffin_feather mythological_dye myth_the_fish crown_of_greed " +
            "hilt_of_revelations washed_up_souvenir dwarf_turtle_shelmet crochet_tiger_plushie antique_remedies cretan_urn " +
            "back_to_back firsts rare_drops big_hauls everything_else spade warping burrows burrow_loot autopet implosion " +
            "sacks kill_combo charm cocoon mob_tp arrow_hint no_burrow blocks_in_way cooldown burrow_dug mob_dug defenders " +
            "griffin_feather mythos_fragment coins rift spiders_den share keep harpy lynx rare other filled_outline filled " +
            "outline corners nearest all castle wizard da stonks taylor museum crypt key.keyboard. key.mouse. key.keyboard.unknown"

    val V1: CodeSchema = CodeSchema.of(
        id = 1,
        parts = listOf(
            "Burrows|Guesses",
            "Burrows|Chains",
            "Burrows|Spade",
            "Burrows|Waypoints",
            "Burrows|Waypoint Look",
            "Warps|Warp Targets",
            "Warps|Warp Title",
            "Rare Mobs|Sharing",
            "Rare Mobs|Waypoints",
            "Rare Mobs|Highlight",
            "Rare Mobs|Player Opacity",
            "Rare Mobs|Lootshare",
            "Rare Mobs|Alerts",
            "Rare Mobs|Spawn Title",
            "Rare Mobs|Spawn Messages",
            "Rare Mobs|Sphinx",
            "Trackers|Trackers",
            "Trackers|Lines",
            "Trackers|Look",
            "Trackers|Prices",
            "Trackers|Tracking",
            "Drops|Announcer",
            "Drops|Custom Drop Messages",
            "Drops|Medal Clips",
            "Drops|OBS Replay Buffer",
            "Drops|Achievement Clips",
            "Chat|Chat",
            "Chat|Party Commands",
            "Chat|Chat Waypoints",
            "Tools|Items",
            "Tools|Century Cake",
            "Tools|Overlays",
            "Performance|Chunk Cache",
            "General|",
            "General|New Settings",
            "General|Achievements",
            "Privacy|",
            "Keybinds|Diana",
            "Keybinds|Loadouts",
            "Themes|Theme",
            "Themes|Window Size",
            "Themes|Background",
            "Themes|Loading",
            "Debug|",
        ),
        entries = mapOf(
            "Burrows" to listOf(
                "arrowGuess", "ClosestGuessColor", "OtherGuessColor", "showArrowSubGuesses", "SubGuessColor", "showTextOnSubGuess",
                "spadeGuess", "lookForMaxChains", "LookForMaxChainsColor", "closeBurrowDetection", "StartColor", "MobColor",
                "TreasureColor", "avoidDeadMobHitbox", "highlightChainEnds", "ChainEndColor", "showChainStep", "ongoingChainsDisplay",
                "simpleChainsOverlayMode", "muteBuggedSpadeSounds", "spadeTitles", "showTitleWhenChainEnds", "chainEndTitleDistance", "showTitleWhenFailure",
                "waypointLines", "dianaLineWidth", "guessAndBurrowLine", "inqLine", "drawOptimalOrderLines", "OptimalOrderLineColor",
                "showBeaconBeam", "beamDistance", "lookAlike", "dynamicWaypointOpacity", "waypointOpacity", "waypointText",
                "waypointTextOpacity", "waypointTextShadow", "waypointTextScale", "showTimesDug", "showDistanceCutoff",
            ),
            "Warps" to listOf(
                "allowedWarps", "groupNearbyBurrows", "chainEndsLast", "warpByTravelTime", "dontWarpIfBurrowClose", "warpDiff",
                "ignoreYLevel", "badWarpDistance", "showTitleWhenWarpAvailable", "warpTitleAsSubtitle",
            ),
            "Rare Mobs" to listOf(
                "shareRareMob", "shareRareMobInPublicChat", "ShareMobs", "receiveRareMob", "ReceiveMobs", "scanWorldForRareMob",
                "RareMobColor", "hideOwnWaypoints", "HighlightRareMobs", "filterDianaGhosts", "hideDianaGhosts", "simpleMobHighlight",
                "MinosInquisitorGlowColor", "ManticoreGlowColor", "KingMinosGlowColor", "SphinxGlowColor", "highlightLynx", "lynxGlowColor",
                "extraHighlight", "extraHighlightMobs", "ExtraHighlightColor", "extraHighlightStyle", "extraHighlightFill", "extraHighlightLineWidth",
                "extraHighlightTracers", "extraHighlightTracerWidth", "fadePlayersNearRareMobs", "fadedPlayerOpacity", "fadePlayersRange", "lootshareDisplay",
                "lootshareMessage", "lootshareDamageMessage", "lootshareText", "lootsharePartyOverlay", "everyoneLootsharedNotification", "lowHpAlert",
                "hpAlert", "soundHpAlert", "fireFreezeTimer", "fireFreezeAlert", "noShurikenOverlay", "NoShurikenMobs",
                "mythosMobHp", "rareMobSpawnTitle", "rareMobTitleFadeInTime", "rareMobTitleStayTime", "rareMobTitleFadeOutTime", "announceInqText",
                "announceMantiText", "announceKingText", "announceSphinxText", "showKillTimeMessage", "sendKillTimeMessage", "killTimerOverlay",
                "cocoonAlert", "announceCocoon", "cocoonTitle", "sphinxSolver",
            ),
            "Trackers" to listOf(
                "lootTracker", "lootPlaytimeInHours", "mobTracker", "coaTracker", "archfiendTracker", "archfiendMinPriceCoins",
                "archfiendItemLimit", "archfiendSort", "archfiendItemCoins", "archfiendCompactLoot", "archfiendResetSessionOnRestart", "statsTracker",
                "magicFindTracker", "hideUnobtainedItems", "combineLootLines", "hideLsStats", "lootSort", "mobSort",
                "statsSort", "legacyTrackers", "compactTrackers", "trackerFont", "trackerBackground", "trackerBackgroundOpacity",
                "trackerOutline", "priceSource", "bazaarSettingDiana", "excludeCoaFromProfit", "assumeAllLS", "fourEyedFish",
                "resetSessionOnGameRestart",
            ),
            "Drops" to listOf(
                "dropAnnouncer", "lootAnnouncerChat", "hiltDropMessage", "lootAnnouncerScreen", "announceCrownOfGreed", "lootAnnouncerParty",
                "announcedDrops", "sendSinceMessage", "customChimeraMessage", "customManticoreMessage", "customFatefulStingerMessage", "customBrainFoodMessage",
                "customLootingMessage", "customShimmeringWoolMessage", "medalEnabled", "medalClips", "medalClipDurationSeconds", "medalCaptureDelayMs",
                "medalAchievementClips", "obsEnabled", "obsClips", "obsAchievementClips", "obsSaveDelaySeconds", "obsFollowTracker",
                "obsStopAfterMinutes", "obsChatControls", "obsAddress", "achievementClipKinds",
            ),
            "Chat" to listOf(
                "hideMessages", "hideSpadeMessages", "hideBurrowMessages", "hideBurrowLootMessages", "assumeMuted", "resendRefusedMessages",
                "phoenixAnnouncer", "partyCommands", "warpCommand", "allinviteCommand", "transferCommand", "moteCommand",
                "carrotCommand", "timeCommand", "tpsCommand", "dianaPartyCommands", "blockUser", "patcherWaypoints",
                "OtherWaypointColor",
            ),
            "Tools" to listOf(
                "fastAotv", "fastAotvDelay", "fastAotvJitter", "fastAotvEverywhere", "preventRiftEntry", "blockedPortals",
                "cakeReminder", "cakeReminderOnJoin", "cakeReminderHourly", "bobberOverlay", "legionOverlay", "pickuplogOverlay",
            ),
            "Performance" to listOf(
                "hubChunkCache", "chunkCacheAreas", "chunkCacheWorkEverywhere", "chunkCacheHubIslandOnly", "chunkCacheRenderHubIslandOnly", "chunkCacheAboveServerOnly",
                "chunkCachePersistent", "chunkCacheBudgetMs",
            ),
            "General" to listOf(
                "toggleEverythingOff", "disableNewSettings", "disableAchievements", "achievementsButton",
            ),
            "Privacy" to listOf(
                "bphSharing", "globalAchievements",
            ),
            "Keybinds" to listOf(
                "guessWarpKey", "rareMobWarpKey", "generalWarpKey", "sendCoordsKey", "sphinxSolverKey", "clearRareMobWorldWaypointsKey",
                "dianaGuideKey", "loadoutKeybinds", "loadoutNextPageKey", "loadoutPreviousPageKey", "loadout1", "loadout2",
                "loadout3", "loadout4", "loadout5", "loadout6", "loadout7", "loadout8",
                "loadout9", "loadout10", "loadout11", "loadout12",
            ),
            "Themes" to listOf(
                "theme", "font", "uiScale", "backgroundBlur", "itemsLoading",
            ),
            "Debug" to listOf(
                "alwaysInSkyblock", "debugOnlyMessages", "chunkAndArrowDiagnostics", "startedChainDiagnostics", "showInternalStateWaypoints", "disableAutoTweaks",
                "repeatableAchie", "separateAlphaData", "sendBurrowSpots", "lootshareDisplayTest",
            ),
        ),
        dictionary = DICTIONARY_V1,
    )

    val CURRENT: CodeSchema = V1
    val ALL: Map<Int, CodeSchema> = mapOf(V1.id to V1)
}
