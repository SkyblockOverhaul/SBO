package net.sbo.mod.utils.medal

import net.sbo.mod.SBOKotlin
import net.sbo.mod.settings.categories.Drops
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.data.DataManager.dianaTrackerMayorData
import net.sbo.mod.utils.game.Mayor.mayorElectedYear
import net.sbo.mod.utils.http.createRefreshingHttpClient
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CompletableFuture

object MedalIntegration {

    private const val PUBLIC_KEY = "pub_gm8PleBWBACgpFhYEZGohVHylz7WtPoN"
    private const val MEDAL_API_URL = "http://localhost:12665/api/v1/event/invoke"

    private val client = createRefreshingHttpClient {
        connectTimeout(Duration.ofSeconds(2))
    }

    private data class MedalEvent(
        val eventId: String,
        val eventName: String,
        val displayName: String,
        val enabled: Boolean,
        val durationSeconds: Int,
        val captureDelayMs: Int
    )

    private val chimeraEvent: MedalEvent
        get() = event(
            eventId = "1",
            dropName = "Chimera Drop",
            dropNumber = dianaTrackerMayorData.items.CHIMERA + dianaTrackerMayorData.items.CHIMERA_LS + 1,
            enabled = Drops.MedalDrop.CHIMERA in Drops.medalClips
        )

    private val woolEvent: MedalEvent
        get() = event(
            eventId = "2",
            dropName = "Shimmering Wool Drop",
            dropNumber = dianaTrackerMayorData.items.SHIMMERING_WOOL + dianaTrackerMayorData.items.SHIMMERING_WOOL_LS + 1,
            enabled = Drops.MedalDrop.SHIMMERING_WOOL in Drops.medalClips
        )

    private val brainFoodEvent: MedalEvent
        get() = event(
            eventId = "3",
            dropName = "Brainfood Drop",
            dropNumber = dianaTrackerMayorData.items.BRAIN_FOOD + dianaTrackerMayorData.items.BRAIN_FOOD_LS + 1,
            enabled = Drops.MedalDrop.BRAIN_FOOD in Drops.medalClips
        )

    private val minosRelicEvent: MedalEvent
        get() = event(
            eventId = "4",
            dropName = "Minos Relic Drop",
            dropNumber = dianaTrackerMayorData.items.MINOS_RELIC + 1,
            enabled = Drops.MedalDrop.MINOS_RELIC in Drops.medalClips
        )

    private val mantiCoreEvent: MedalEvent
        get() = event(
            eventId = "5",
            dropName = "Manti-core Drop",
            dropNumber = dianaTrackerMayorData.items.MANTI_CORE + dianaTrackerMayorData.items.MANTI_CORE_LS + 1,
            enabled = Drops.MedalDrop.MANTI_CORE in Drops.medalClips
        )

    private val fatefulStingerEvent: MedalEvent
        get() = event(
            eventId = "6",
            dropName = "Fateful Stinger Drop",
            dropNumber = dianaTrackerMayorData.items.FATEFUL_STINGER + dianaTrackerMayorData.items.FATEFUL_STINGER_LS + 1,
            enabled = Drops.MedalDrop.FATEFUL_STINGER in Drops.medalClips
        )

    private val daedalusStickEvent: MedalEvent
        get() = event(
            eventId = "7",
            dropName = "Daedalus Stick Drop",
            dropNumber = dianaTrackerMayorData.items.DAEDALUS_STICK + 1,
            enabled = Drops.MedalDrop.DAEDALUS_STICK in Drops.medalClips
        )

    private val braidedFeatherEvent: MedalEvent
        get() = event(
            eventId = "8",
            dropName = "Braided Griffin Feather Drop",
            dropNumber = dianaTrackerMayorData.items.BRAIDED_GRIFFIN_FEATHER + 1,
            enabled = Drops.MedalDrop.BRAIDED_GRIFFIN_FEATHER in Drops.medalClips
        )

    private val mythologicalDyeEvent: MedalEvent
        get() = event(
            eventId = "9",
            dropName = "Mythological Dye Drop",
            dropNumber = dianaTrackerMayorData.items.MYTHOLOGICAL_DYE + 1,
            enabled = Drops.MedalDrop.MYTHOLOGICAL_DYE in Drops.medalClips
        )

    private val mythTheFishEvent: MedalEvent
        get() = event(
            eventId = "10",
            dropName = "Myth the Fish Drop",
            dropNumber = dianaTrackerMayorData.items.MYTH_THE_FISH + 1,
            enabled = Drops.MedalDrop.MYTH_THE_FISH in Drops.medalClips
        )

    private val crownOfGreedEvent: MedalEvent
        get() = event(
            eventId = "11",
            dropName = "Crown of Greed Drop",
            dropNumber = dianaTrackerMayorData.items.CROWN_OF_GREED + 1,
            enabled = Drops.MedalDrop.CROWN_OF_GREED in Drops.medalClips
        )

    private val hiltOfRevelationsEvent: MedalEvent
        get() = event(
            eventId = "12",
            dropName = "Hilt of Revelations Drop",
            dropNumber = dianaTrackerMayorData.items.HILT_OF_REVELATIONS + 1,
            enabled = Drops.MedalDrop.HILT_OF_REVELATIONS in Drops.medalClips
        )

    private val washedUpSouvenirEvent: MedalEvent
        get() = event(
            eventId = "13",
            dropName = "Washed-up Souvenir Drop",
            dropNumber = dianaTrackerMayorData.items.WASHED_UP_SOUVENIR + 1,
            enabled = Drops.MedalDrop.WASHED_UP_SOUVENIR in Drops.medalClips
        )

    private val dwarfTurtleShelmetEvent: MedalEvent
        get() = event(
            eventId = "14",
            dropName = "Dwarf Turtle Shelmet Drop",
            dropNumber = dianaTrackerMayorData.items.DWARF_TURTLE_SHELMET + 1,
            enabled = Drops.MedalDrop.DWARF_TURTLE_SHELMET in Drops.medalClips
        )

    private val crochetTigerPlushieEvent: MedalEvent
        get() = event(
            eventId = "15",
            dropName = "Crochet Tiger Plushie Drop",
            dropNumber = dianaTrackerMayorData.items.CROCHET_TIGER_PLUSHIE + 1,
            enabled = Drops.MedalDrop.CROCHET_TIGER_PLUSHIE in Drops.medalClips
        )

    private val antiqueRemediesEvent: MedalEvent
        get() = event(
            eventId = "16",
            dropName = "Antique Remedies Drop",
            dropNumber = dianaTrackerMayorData.items.ANTIQUE_REMEDIES + 1,
            enabled = Drops.MedalDrop.ANTIQUE_REMEDIES in Drops.medalClips
        )

    private val cretanUrnEvent: MedalEvent
        get() = event(
            eventId = "17",
            dropName = "Cretan Urn Drop",
            dropNumber = dianaTrackerMayorData.items.CRETAN_URN + 1,
            enabled = Drops.MedalDrop.CRETAN_URN in Drops.medalClips
        )

    private val lootingEvent: MedalEvent
        get() = event(
            eventId = "18",
            dropName = "Looting 7 Drop",
            dropNumber = dianaTrackerMayorData.items.LOOTING_7 + dianaTrackerMayorData.items.LOOTING_7_LS + 1,
            enabled = Drops.MedalDrop.LOOTING_7 in Drops.medalClips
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

    private fun event(
        eventId: String,
        dropName: String,
        dropNumber: Int,
        enabled: Boolean
    ): MedalEvent {
        return MedalEvent(
            eventId = eventId,
            eventName = clipTitle(dropName, dropNumber),
            displayName = displayTitle(dropName, dropNumber),
            enabled = enabled,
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

        SBOKotlin.logger.info("Sending Medal test clip request${if (events.size > 1) "s" else ""}: ${events.joinToString { it.eventName }}")
        events.forEach { triggerEvent(it, showSuccess = true) }
    }

    private fun triggerEvent(event: MedalEvent, showSuccess: Boolean = false) {
        if (!Drops.medalEnabled) return
        if (!event.enabled) return


        val body = """
            {"eventId":"${event.eventId}","eventName":"${event.eventName}","triggerActions":["SaveClip"],"clipOptions":{"duration":${event.durationSeconds},"captureDelayMs":${event.captureDelayMs}}}
        """.trimIndent()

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
                    it.send(request, HttpResponse.BodyHandlers.discarding())
                }
                if (response.statusCode() == 200) {
                    if (showSuccess) Chat.chat("§6[SBO] §aClipping ${event.displayName}.")
                } else {
                    SBOKotlin.logger.warn("Medal clip failed for ${event.eventName}: HTTP ${response.statusCode()}")
                    Chat.chat("§6[SBO] §cFailed to clip. Medal may not be running.", true)
                }
            } catch (error: Exception) {
                SBOKotlin.logger.warn("Medal clip failed for ${event.eventName}", error)
                Chat.chat("§6[SBO] §cFailed to clip. Medal may not be running.", true)
            }
        }
    }
}
