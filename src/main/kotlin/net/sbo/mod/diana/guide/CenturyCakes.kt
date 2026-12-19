package net.sbo.mod.diana.guide

import kotlinx.serialization.Serializable
import kotlinx.serialization.serializer
import net.sbo.mod.utils.data.SkyBlockProfile
import net.sbo.mod.utils.HypixelModApi
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.time.TimeUtil

/**
 * The last Century Cake the player ate for one stat.
 *
 * @property eatenAt when it was eaten, in epoch milliseconds
 * @property hours how long it lasts. Time offline counts too
 */
@Serializable
internal data class CakeRead(val eatenAt: Long, val hours: Int) {
    val endsAt: Long get() = eatenAt + hours * 3_600_000L
}

/**
 * Remembers when the player ate each Century Cake. Hypixel only says it in chat: "Yum! You gain +1✯ Magic Find for 48
 * hours!" or "Big Yum! You refresh ..." when the cake was still active. Saved per profile in .sbo/century-cakes.json.
 * Cakes eaten on the Alpha Network are ignored because its profiles are copies.
 */
@SboModule
internal object CenturyCakes {
    /** The /stats name of every Century Cake source, as the guide data writes it. */
    const val SOURCE = "Century Cake"

    private val EATEN = Regex("""^(?:Yum! You gain|Big Yum! You refresh) \+[0-9][0-9.,]*(.+?) for (\d+) hours!""")

    private val saved by lazy { ProfileSaved("century-cakes.json", serializer<Map<String, CakeRead>>(), "Century Cakes") }

    /** Cakes eaten before Hypixel named the profile, they are saved once it did. */
    private var early: Map<String, CakeRead> = emptyMap()

    fun init() {
        Register.onChatMessage(EATEN, noFormatting = true) { _, match ->
            if (HypixelModApi.isAlpha) return@onChatMessage
            val (stat, hours) = eaten(match.value) ?: return@onChatMessage
            val cake = stat to CakeRead(TimeUtil.currentTimeMillis(), hours)
            if (SkyBlockProfile.id != null) return@onChatMessage save(mapOf(cake))
            if (early.isEmpty()) saveEarlyOnceNamed()
            early += cake
        }
    }

    private fun save(cakes: Map<String, CakeRead>) = saved.set(saved.get().orEmpty() + cakes)

    private fun saveEarlyOnceNamed() {
        Register.onTick(20) { unregister ->
            if (SkyBlockProfile.id == null) return@onTick
            save(early)
            early = emptyMap()
            unregister()
        }
    }

    /** The last cake for a stat like "Magic Find". Null when SBO never saw one being eaten. */
    fun find(stat: String): CakeRead? = early[stat] ?: saved.get()?.get(stat)

    /** The stat without its symbol and the hours of a cake message without color codes. Null for any other message. */
    internal fun eaten(message: String): Pair<String, Int>? {
        val (stat, hours) = EATEN.find(message)?.destructured ?: return null
        return stat.trim { !it.isLetter() } to (hours.toIntOrNull() ?: return null)
    }
}
