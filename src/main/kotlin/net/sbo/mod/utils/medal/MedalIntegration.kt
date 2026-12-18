package net.sbo.mod.utils.medal

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import net.sbo.mod.SBO
import net.sbo.mod.diana.achievements.Achievement
import net.sbo.mod.settings.categories.Drops
import net.sbo.mod.utils.SboTimerManager
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.clips.AchievementClipRule
import net.sbo.mod.utils.clips.ClipMoment
import net.sbo.mod.utils.clips.ClipPart
import net.sbo.mod.utils.data.DataManager.dianaTrackerMayorData
import net.sbo.mod.utils.game.Mayor.mayorElectedYear
import net.sbo.mod.utils.http.createRefreshingHttpClient
import net.sbo.mod.utils.obs.ObsReplayBuffer
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors

/**
 * Why Medal did not clip, null if it did. Medal answers HTTP 200 also when it refuses, with an errorCode like
 * INACTIVE_GAME when Minecraft isn't the game it records.
 */
internal fun medalRefusal(statusCode: Int, body: String?): String? {
    if (statusCode != 200) return "Medal may not be running (HTTP $statusCode)."
    val json = runCatching { JsonParser.parseString(body.orEmpty()).asJsonObject }.getOrNull() ?: return null
    // A JSON null counts as missing, asString would throw on it
    fun value(key: String) = json.get(key)?.takeUnless { it.isJsonNull }
    val code = value("errorCode")?.asString
    if (value("success")?.asBoolean != false && code == null) return null
    return when (code) {
        "INACTIVE_GAME" -> "Medal doesn't see Minecraft as the game it records. Is Minecraft open and detected in Medal?"
        else -> value("message")?.asString ?: code ?: "Medal refused it."
    }
}

object MedalIntegration {

    private const val PUBLIC_KEY = "pub_gm8PleBWBACgpFhYEZGohVHylz7WtPoN"
    private const val MEDAL_API_URL = "http://localhost:12665/api/v1/event/invoke"

    private val client = createRefreshingHttpClient {
        connectTimeout(Duration.ofSeconds(2))
    }

    private val moment = ClipMoment<MedalEvent>()
    private val merger = Executors.newSingleThreadScheduledExecutor { Thread(it, "SBO Medal").apply { isDaemon = true } }

    private data class MedalEvent(
        val eventId: String,
        val eventName: String,
        val displayName: String,
        /** The drop it is for, null for an achievement. */
        val drop: Drops.MedalDrop?,
        val part: ClipPart,
        val enabled: Boolean,
        val durationSeconds: Int,
        val captureDelayMs: Int
    )

    private val chimeraEvent: MedalEvent
        get() = event(
            eventId = "1",
            dropName = "Chimera Drop",
            dropNumber = dianaTrackerMayorData.items.CHIMERA + dianaTrackerMayorData.items.CHIMERA_LS + 1,
            drop = Drops.MedalDrop.CHIMERA
        )

    private val woolEvent: MedalEvent
        get() = event(
            eventId = "2",
            dropName = "Shimmering Wool Drop",
            dropNumber = dianaTrackerMayorData.items.SHIMMERING_WOOL + dianaTrackerMayorData.items.SHIMMERING_WOOL_LS + 1,
            drop = Drops.MedalDrop.SHIMMERING_WOOL
        )

    private val brainFoodEvent: MedalEvent
        get() = event(
            eventId = "3",
            dropName = "Brainfood Drop",
            dropNumber = dianaTrackerMayorData.items.BRAIN_FOOD + dianaTrackerMayorData.items.BRAIN_FOOD_LS + 1,
            drop = Drops.MedalDrop.BRAIN_FOOD
        )

    private val minosRelicEvent: MedalEvent
        get() = event(
            eventId = "4",
            dropName = "Minos Relic Drop",
            dropNumber = dianaTrackerMayorData.items.MINOS_RELIC + 1,
            drop = Drops.MedalDrop.MINOS_RELIC
        )

    private val mantiCoreEvent: MedalEvent
        get() = event(
            eventId = "5",
            dropName = "Manti-core Drop",
            dropNumber = dianaTrackerMayorData.items.MANTI_CORE + dianaTrackerMayorData.items.MANTI_CORE_LS + 1,
            drop = Drops.MedalDrop.MANTI_CORE
        )

    private val fatefulStingerEvent: MedalEvent
        get() = event(
            eventId = "6",
            dropName = "Fateful Stinger Drop",
            dropNumber = dianaTrackerMayorData.items.FATEFUL_STINGER + dianaTrackerMayorData.items.FATEFUL_STINGER_LS + 1,
            drop = Drops.MedalDrop.FATEFUL_STINGER
        )

    private val daedalusStickEvent: MedalEvent
        get() = event(
            eventId = "7",
            dropName = "Daedalus Stick Drop",
            dropNumber = dianaTrackerMayorData.items.DAEDALUS_STICK + 1,
            drop = Drops.MedalDrop.DAEDALUS_STICK
        )

    private val braidedFeatherEvent: MedalEvent
        get() = event(
            eventId = "8",
            dropName = "Braided Griffin Feather Drop",
            dropNumber = dianaTrackerMayorData.items.BRAIDED_GRIFFIN_FEATHER + 1,
            drop = Drops.MedalDrop.BRAIDED_GRIFFIN_FEATHER
        )

    private val mythologicalDyeEvent: MedalEvent
        get() = event(
            eventId = "9",
            dropName = "Mythological Dye Drop",
            dropNumber = dianaTrackerMayorData.items.MYTHOLOGICAL_DYE + 1,
            drop = Drops.MedalDrop.MYTHOLOGICAL_DYE
        )

    private val mythTheFishEvent: MedalEvent
        get() = event(
            eventId = "10",
            dropName = "Myth the Fish Drop",
            dropNumber = dianaTrackerMayorData.items.MYTH_THE_FISH + 1,
            drop = Drops.MedalDrop.MYTH_THE_FISH
        )

    private val crownOfGreedEvent: MedalEvent
        get() = event(
            eventId = "11",
            dropName = "Crown of Greed Drop",
            dropNumber = dianaTrackerMayorData.items.CROWN_OF_GREED + 1,
            drop = Drops.MedalDrop.CROWN_OF_GREED
        )

    private val hiltOfRevelationsEvent: MedalEvent
        get() = event(
            eventId = "12",
            dropName = "Hilt of Revelations Drop",
            dropNumber = dianaTrackerMayorData.items.HILT_OF_REVELATIONS + 1,
            drop = Drops.MedalDrop.HILT_OF_REVELATIONS
        )

    private val washedUpSouvenirEvent: MedalEvent
        get() = event(
            eventId = "13",
            dropName = "Washed-up Souvenir Drop",
            dropNumber = dianaTrackerMayorData.items.WASHED_UP_SOUVENIR + 1,
            drop = Drops.MedalDrop.WASHED_UP_SOUVENIR
        )

    private val dwarfTurtleShelmetEvent: MedalEvent
        get() = event(
            eventId = "14",
            dropName = "Dwarf Turtle Shelmet Drop",
            dropNumber = dianaTrackerMayorData.items.DWARF_TURTLE_SHELMET + 1,
            drop = Drops.MedalDrop.DWARF_TURTLE_SHELMET
        )

    private val crochetTigerPlushieEvent: MedalEvent
        get() = event(
            eventId = "15",
            dropName = "Crochet Tiger Plushie Drop",
            dropNumber = dianaTrackerMayorData.items.CROCHET_TIGER_PLUSHIE + 1,
            drop = Drops.MedalDrop.CROCHET_TIGER_PLUSHIE
        )

    private val antiqueRemediesEvent: MedalEvent
        get() = event(
            eventId = "16",
            dropName = "Antique Remedies Drop",
            dropNumber = dianaTrackerMayorData.items.ANTIQUE_REMEDIES + 1,
            drop = Drops.MedalDrop.ANTIQUE_REMEDIES
        )

    private val cretanUrnEvent: MedalEvent
        get() = event(
            eventId = "17",
            dropName = "Cretan Urn Drop",
            dropNumber = dianaTrackerMayorData.items.CRETAN_URN + 1,
            drop = Drops.MedalDrop.CRETAN_URN
        )

    private val lootingEvent: MedalEvent
        get() = event(
            eventId = "18",
            dropName = "Looting 7 Drop",
            dropNumber = dianaTrackerMayorData.items.LOOTING_7 + dianaTrackerMayorData.items.LOOTING_7_LS + 1,
            drop = Drops.MedalDrop.LOOTING_7
        )

    private val allEvents: List<MedalEvent>
        get() = listOf(
            chimeraEvent,
            woolEvent,
            brainFoodEvent,
            minosRelicEvent,
            mantiCoreEvent,
            fatefulStingerEvent,
            daedalusStickEvent,
            braidedFeatherEvent,
            mythologicalDyeEvent,
            mythTheFishEvent,
            crownOfGreedEvent,
            hiltOfRevelationsEvent,
            washedUpSouvenirEvent,
            dwarfTurtleShelmetEvent,
            crochetTigerPlushieEvent,
            antiqueRemediesEvent,
            cretanUrnEvent,
            lootingEvent
        )

    fun saveChimeraClip() = triggerEvent(chimeraEvent)

    fun saveWoolClip() = triggerEvent(woolEvent)

    fun saveBrainFoodClip() = triggerEvent(brainFoodEvent)

    fun saveMinosRelicClip() = triggerEvent(minosRelicEvent)

    fun saveMantiCoreClip() = triggerEvent(mantiCoreEvent)

    fun saveFatefulStingerClip() = triggerEvent(fatefulStingerEvent)

    fun saveDaedalusStickClip() = triggerEvent(daedalusStickEvent)

    fun saveBraidedFeatherClip() = triggerEvent(braidedFeatherEvent)

    fun saveMythologicalDyeClip() = triggerEvent(mythologicalDyeEvent)

    fun saveMythTheFishClip() = triggerEvent(mythTheFishEvent)

    fun saveCrownOfGreedClip() = triggerEvent(crownOfGreedEvent)

    fun saveHiltOfRevelationsClip() = triggerEvent(hiltOfRevelationsEvent)

    fun saveWashedUpSouvenirClip() = triggerEvent(washedUpSouvenirEvent)

    fun saveDwarfTurtleShelmetClip() = triggerEvent(dwarfTurtleShelmetEvent)

    fun saveCrochetTigerPlushieClip() = triggerEvent(crochetTigerPlushieEvent)

    fun saveAntiqueRemediesClip() = triggerEvent(antiqueRemediesEvent)

    fun saveCretanUrnClip() = triggerEvent(cretanUrnEvent)

    fun saveLootingClip() = triggerEvent(lootingEvent)

    /** A clip of [achievement] if it is rare enough, only while the Diana tracker runs (not for older drops). */
    fun saveAchievementClip(achievement: Achievement) {
        ObsReplayBuffer.onAchievement(achievement)
        if (!Drops.medalEnabled || !Drops.medalAchievementClips || !SboTimerManager.timerMayor.isRunning()) return
        if (!AchievementClipRule.clips(achievement)) return
        triggerEvent(
            MedalEvent(
                eventId = "19",
                eventName = "[YEAR $mayorElectedYear] Achievement ${achievement.name}",
                displayName = "Achievement ${achievement.name}",
                drop = null,
                part = ClipPart.achievement(achievement.name),
                enabled = true,
                durationSeconds = Drops.medalClipDurationSeconds,
                captureDelayMs = Drops.medalCaptureDelayMs
            )
        )
    }

    private fun event(
        eventId: String,
        dropName: String,
        dropNumber: Int,
        drop: Drops.MedalDrop
    ): MedalEvent {
        return MedalEvent(
            eventId = eventId,
            eventName = clipTitle(dropName, dropNumber),
            displayName = displayTitle(dropName, dropNumber),
            drop = drop,
            part = ClipPart.drop(dropName, dropNumber),
            enabled = drop in Drops.medalClips,
            durationSeconds = Drops.medalClipDurationSeconds,
            captureDelayMs = Drops.medalCaptureDelayMs
        )
    }

    private fun clipTitle(dropName: String, dropNumber: Int): String = "[YEAR $mayorElectedYear] $dropName #$dropNumber"

    private fun displayTitle(dropName: String, dropNumber: Int): String = "$dropName #$dropNumber"

    /** The clip names /sbotestmedalclip completes, [testClip] takes more spellings of each. */
    val CLIP_NAMES = listOf(
        "all", "chimera", "wool", "brainfood", "relic", "core", "stinger", "stick", "braided", "dye", "fish", "crown",
        "hilt", "souvenir", "shelmet", "plushie", "remedies", "urn", "looting",
    )

    fun testClip(clip: String?) {
        if (!Drops.medalEnabled) {
            Chat.chat("§6[SBO] §cMedal Clips are disabled. Enable them before testing.")
            return
        }

        val events = when (clip?.lowercase()?.replace("-", "")?.replace("_", "")) {
            null, "", "all" -> allEvents
            "chim", "chimera" -> listOf(chimeraEvent)
            "wool", "shimmeringwool" -> listOf(woolEvent)
            "bf", "food", "brainfood", "brainfoods" -> listOf(brainFoodEvent)
            "relic", "minosrelic" -> listOf(minosRelicEvent)
            "core", "manti", "manticore", "manticoredrop" -> listOf(mantiCoreEvent)
            "stinger", "fatefulstinger" -> listOf(fatefulStingerEvent)
            "stick", "daedalus", "daedalusstick" -> listOf(daedalusStickEvent)
            "braid", "braided", "feather", "braidedfeather", "braidedgriffinfeather" -> listOf(braidedFeatherEvent)
            "dye", "mythologicaldye" -> listOf(mythologicalDyeEvent)
            "fish", "myth", "myththefish" -> listOf(mythTheFishEvent)
            "cog", "crown", "crownofgreed" -> listOf(crownOfGreedEvent)
            "hilt", "hiltofrevelations" -> listOf(hiltOfRevelationsEvent)
            "souvenir", "washedupsouvenir" -> listOf(washedUpSouvenirEvent)
            "shelmet", "dwarfturtleshelmet" -> listOf(dwarfTurtleShelmetEvent)
            "plushie", "crochettigerplushie" -> listOf(crochetTigerPlushieEvent)
            "remedies", "antiqueremedies" -> listOf(antiqueRemediesEvent)
            "urn", "cretanurn" -> listOf(cretanUrnEvent)
            "looting", "looting7", "lootingvii" -> listOf(lootingEvent)
            else -> {
                Chat.chat("§6[SBO] §cUsage: /sbotestmedalclip [chimera|wool|brainfood|relic|core|stinger|stick|braided|dye|fish|crown|hilt|souvenir|shelmet|plushie|remedies|urn|looting|all]")
                return
            }
        }

        SBO.logger.info("Sending Medal test clip request${if (events.size > 1) "s" else ""}: ${events.joinToString { it.eventName }}")
        events.forEach { triggerEvent(it, showSuccess = true) }
    }

    private fun triggerEvent(event: MedalEvent, showSuccess: Boolean = false) {
        // Not for /sbotestmedalclip, /sbotestobsclip tests OBS
        if (!showSuccess && event.drop != null) ObsReplayBuffer.onDrop(event.drop, event.part)
        if (!Drops.medalEnabled) return
        if (!event.enabled) return
        if (showSuccess) return send(event, showSuccess = true)

        // The whole moment makes one clip, sent when it closes without a delay
        if (!moment.add(event, event.captureDelayMs.toLong())) return
        moment.takeWhenClosed(merger) { send(merged(it), showSuccess = false) }
    }

    // Named and filed after the first drop, see ClipPart.title. Longer by the wait past the capture delay, so it starts
    // as early before the drop as one sent right away
    private fun merged(moment: ClipMoment.Closed<MedalEvent>): MedalEvent {
        val events = moment.items
        val lead = events.firstOrNull { it.drop != null } ?: events.first()
        val title = ClipPart.title(events.map { it.part })
        val extraSeconds = ((moment.openMs - lead.captureDelayMs).coerceAtLeast(0) + 500) / 1000
        return lead.copy(
            eventName = "[YEAR $mayorElectedYear] $title", displayName = title,
            durationSeconds = lead.durationSeconds + extraSeconds.toInt(), captureDelayMs = 0,
        )
    }

    private fun send(event: MedalEvent, showSuccess: Boolean) {
        val body = JsonObject().apply {
            addProperty("eventId", event.eventId)
            addProperty("eventName", event.eventName)
            add("triggerActions", JsonArray().apply { add("SaveClip") })
            add("clipOptions", JsonObject().apply {
                addProperty("duration", event.durationSeconds)
                addProperty("captureDelayMs", event.captureDelayMs)
            })
        }.toString()

        CompletableFuture.runAsync {
            try {
                val request = HttpRequest.newBuilder()
                    .uri(URI.create(MEDAL_API_URL))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("publicKey", PUBLIC_KEY)
                    .timeout(Duration.ofSeconds(3))
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build()

                val response = client.useClient {
                    it.send(request, HttpResponse.BodyHandlers.ofString())
                }
                val refusal = medalRefusal(response.statusCode(), response.body())
                if (refusal == null) {
                    if (showSuccess) Chat.chat("§6[SBO] §aClipping ${event.displayName}.")
                } else {
                    SBO.logger.warn("Medal clip failed for ${event.eventName}: HTTP ${response.statusCode()} ${response.body()}")
                    Chat.chat("§6[SBO] §cMedal did not clip ${event.displayName}: $refusal", !showSuccess)
                }
            } catch (error: Exception) {
                SBO.logger.warn("Medal clip failed for ${event.eventName}", error)
                Chat.chat("§6[SBO] §cFailed to clip. Medal may not be running.", true)
            }
        }
    }
}
