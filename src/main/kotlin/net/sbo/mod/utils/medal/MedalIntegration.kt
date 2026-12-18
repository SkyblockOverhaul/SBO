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
import net.sbo.mod.utils.clips.Clips
import net.sbo.mod.utils.clips.ClipPart
import net.sbo.mod.utils.game.Mayor.mayorElectedYear
import net.sbo.mod.utils.http.createRefreshingHttpClient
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

    private fun eventId(drop: Drops.MedalDrop): String = when (drop) {
        Drops.MedalDrop.CHIMERA -> "1"
        Drops.MedalDrop.SHIMMERING_WOOL -> "2"
        Drops.MedalDrop.BRAIN_FOOD -> "3"
        Drops.MedalDrop.MINOS_RELIC -> "4"
        Drops.MedalDrop.MANTI_CORE -> "5"
        Drops.MedalDrop.FATEFUL_STINGER -> "6"
        Drops.MedalDrop.DAEDALUS_STICK -> "7"
        Drops.MedalDrop.BRAIDED_GRIFFIN_FEATHER -> "8"
        Drops.MedalDrop.MYTHOLOGICAL_DYE -> "9"
        Drops.MedalDrop.MYTH_THE_FISH -> "10"
        Drops.MedalDrop.CROWN_OF_GREED -> "11"
        Drops.MedalDrop.HILT_OF_REVELATIONS -> "12"
        Drops.MedalDrop.WASHED_UP_SOUVENIR -> "13"
        Drops.MedalDrop.DWARF_TURTLE_SHELMET -> "14"
        Drops.MedalDrop.CROCHET_TIGER_PLUSHIE -> "15"
        Drops.MedalDrop.ANTIQUE_REMEDIES -> "16"
        Drops.MedalDrop.CRETAN_URN -> "17"
        Drops.MedalDrop.LOOTING_7 -> "18"
    }
    private const val ACHIEVEMENT_EVENT_ID = "19"

    fun onDrop(drop: Drops.MedalDrop, part: ClipPart) = triggerEvent(event(drop, part))

    // Only while the Diana tracker runs, not for older drops
    fun onAchievement(achievement: Achievement) {
        if (!Drops.medalEnabled || !Drops.medalAchievementClips || !SboTimerManager.timerMayor.isRunning()) return
        if (!AchievementClipRule.clips(achievement)) return
        val part = ClipPart.achievement(achievement.name)
        triggerEvent(
            MedalEvent(
                eventId = ACHIEVEMENT_EVENT_ID,
                eventName = "[YEAR $mayorElectedYear] ${part.title}",
                displayName = part.title,
                drop = null,
                part = part,
                enabled = true,
                durationSeconds = Drops.medalClipDurationSeconds,
                captureDelayMs = Drops.medalCaptureDelayMs
            )
        )
    }

    private fun event(drop: Drops.MedalDrop, part: ClipPart) = MedalEvent(
        eventId = eventId(drop),
        eventName = "[YEAR $mayorElectedYear] ${part.title}",
        displayName = part.title,
        drop = drop,
        part = part,
        enabled = drop in Drops.medalClips,
        durationSeconds = Drops.medalClipDurationSeconds,
        captureDelayMs = Drops.medalCaptureDelayMs
    )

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

        val drops = when (clip?.lowercase()?.replace("-", "")?.replace("_", "")) {
            null, "", "all" -> Drops.MedalDrop.entries.sortedBy { eventId(it).toInt() }
            "chim", "chimera" -> listOf(Drops.MedalDrop.CHIMERA)
            "wool", "shimmeringwool" -> listOf(Drops.MedalDrop.SHIMMERING_WOOL)
            "bf", "food", "brainfood", "brainfoods" -> listOf(Drops.MedalDrop.BRAIN_FOOD)
            "relic", "minosrelic" -> listOf(Drops.MedalDrop.MINOS_RELIC)
            "core", "manti", "manticore", "manticoredrop" -> listOf(Drops.MedalDrop.MANTI_CORE)
            "stinger", "fatefulstinger" -> listOf(Drops.MedalDrop.FATEFUL_STINGER)
            "stick", "daedalus", "daedalusstick" -> listOf(Drops.MedalDrop.DAEDALUS_STICK)
            "braid", "braided", "feather", "braidedfeather", "braidedgriffinfeather" -> listOf(Drops.MedalDrop.BRAIDED_GRIFFIN_FEATHER)
            "dye", "mythologicaldye" -> listOf(Drops.MedalDrop.MYTHOLOGICAL_DYE)
            "fish", "myth", "myththefish" -> listOf(Drops.MedalDrop.MYTH_THE_FISH)
            "cog", "crown", "crownofgreed" -> listOf(Drops.MedalDrop.CROWN_OF_GREED)
            "hilt", "hiltofrevelations" -> listOf(Drops.MedalDrop.HILT_OF_REVELATIONS)
            "souvenir", "washedupsouvenir" -> listOf(Drops.MedalDrop.WASHED_UP_SOUVENIR)
            "shelmet", "dwarfturtleshelmet" -> listOf(Drops.MedalDrop.DWARF_TURTLE_SHELMET)
            "plushie", "crochettigerplushie" -> listOf(Drops.MedalDrop.CROCHET_TIGER_PLUSHIE)
            "remedies", "antiqueremedies" -> listOf(Drops.MedalDrop.ANTIQUE_REMEDIES)
            "urn", "cretanurn" -> listOf(Drops.MedalDrop.CRETAN_URN)
            "looting", "looting7", "lootingvii" -> listOf(Drops.MedalDrop.LOOTING_7)
            else -> {
                Chat.chat("§6[SBO] §cUsage: /sbotestmedalclip [chimera|wool|brainfood|relic|core|stinger|stick|braided|dye|fish|crown|hilt|souvenir|shelmet|plushie|remedies|urn|looting|all]")
                return
            }
        }

        val events = drops.map { event(it, Clips.part(it)) }
        SBO.logger.info("Sending Medal test clip request${if (events.size > 1) "s" else ""}: ${events.joinToString { it.eventName }}")
        events.forEach { triggerEvent(it, showSuccess = true) }
    }

    private fun triggerEvent(event: MedalEvent, showSuccess: Boolean = false) {
        if (!Drops.medalEnabled) return
        if (!event.enabled) return
        if (showSuccess) return send(event, showSuccess = true)

        if (!moment.add(event, event.captureDelayMs.toLong())) return
        moment.takeWhenClosed(merger) { send(merged(it), showSuccess = false) }
    }

    // Longer by the wait past the capture delay, so it starts as early before the drop as one sent right away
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
