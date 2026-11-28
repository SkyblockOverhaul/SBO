package net.sbo.mod.diana.guide

import kotlinx.serialization.KSerializer
import net.sbo.mod.SBOKotlin
import net.sbo.mod.partyfinder.OwnStats
import net.sbo.mod.partyfinder.api.PartyFinderApi
import net.sbo.mod.utils.data.LocalStore

/**
 * A value that is saved per account and SkyBlock profile in a file in .sbo, like a menu read of the guide. So it is
 * still there after a restart. The profile is the one Hypixel names in chat on every join. Before that the last
 * loaded value is kept and nothing is written to the file.
 *
 * @param fileName the file in .sbo
 * @param what what the value is for the log like "the Attribute Menu"
 */
internal class ProfileSaved<T>(fileName: String, private val serializer: KSerializer<T>, private val what: String) {
    private val store = LocalStore(fileName)
    private var loadedKey: String? = null

    @Volatile
    private var value: T? = null

    /** The value of the current profile. It is loaded from the file when the profile changed since the last call. */
    @Synchronized
    fun get(): T? {
        val key = key() ?: return value
        if (key == loadedKey) return value
        loadedKey = key
        value = store[key]?.let { text ->
            runCatching { PartyFinderApi.json.decodeFromString(serializer, text) }
                .onFailure { SBOKotlin.logger.warn("[SBO] Could not read the saved $what", it) }
                .getOrNull()
        }
        return value
    }

    /** Keeps [next] for this session and writes [toFile] to the file. [toFile] can leave out what should not last. */
    @Synchronized
    fun set(next: T, toFile: T = next) {
        value = next
        val key = key() ?: return
        loadedKey = key
        runCatching { store[key] = PartyFinderApi.json.encodeToString(serializer, toFile) }
            .onFailure { SBOKotlin.logger.warn("[SBO] Could not save $what", it) }
    }

    /** The account and profile the value belongs to. Null before Hypixel named the profile. */
    private fun key(): String? = OwnStats.profileId()?.let { "${OwnStats.uuid()}:${it.replace("-", "").lowercase()}" }
}
