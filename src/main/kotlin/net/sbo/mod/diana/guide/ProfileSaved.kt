package net.sbo.mod.diana.guide

import kotlinx.serialization.KSerializer
import net.sbo.mod.SBO
import net.sbo.mod.partyfinder.OwnStats
import net.sbo.mod.partyfinder.api.PartyFinderApi
import net.sbo.mod.utils.data.LocalStore
import net.sbo.mod.utils.data.SkyBlockProfile

/**
 * A value that is saved per account and SkyBlock profile in a file in .sbo, like a menu read of the guide. So it is
 * still there after a restart. Until SkyBlockProfile confirms the current profile, the last
 * loaded value is kept and nothing is written to the file.
 *
 * @param fileName the file in .sbo
 * @param what what the value is for the log like "the Attribute Menu"
 */
internal class ProfileSaved<T>(
    fileName: String,
    private val serializer: KSerializer<T>,
    private val what: String,
    private val store: LocalStore = LocalStore(fileName),
    private val writes: ProfileWrites = ProfileWrites.shared,
    private val key: () -> String? = { SkyBlockProfile.id?.let { "${OwnStats.uuid()}:$it" } },
) {
    init {
        store.validatePayload = { PartyFinderApi.json.decodeFromString(serializer, it) }
    }

    private var loadedKey: String? = null

    @Volatile
    private var value: T? = null

    /** The value of the current profile. It is loaded from the file when the profile changed since the last call. */
    @Synchronized
    fun get(): T? {
        val key = key() ?: return value
        if (key == loadedKey) return value
        loadedKey = key
        value = runCatching {
            writes.read(store, key)?.let { PartyFinderApi.json.decodeFromString(serializer, it) }
        }.onFailure { SBO.logger.warn("[SBO] Could not read the saved $what", it) }
            .getOrNull()
        return value
    }

    /** Keeps [next] for this session and writes [toFile] to the file. [toFile] can leave out what should not last. */
    @Synchronized
    fun set(next: T, toFile: T = next) {
        value = next
        // An unconfirmed update must not be mistaken for the last confirmed profile on return.
        loadedKey = key()
        val key = loadedKey ?: return
        runCatching { writes.save(store, key, PartyFinderApi.json.encodeToString(serializer, toFile)) }
            .onFailure { SBO.logger.warn("[SBO] Could not save $what", it) }
    }
}
