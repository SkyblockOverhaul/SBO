package net.sbo.mod.profileviewer

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import net.sbo.mod.partyfinder.OwnStats
import net.sbo.mod.partyfinder.PartyCategories
import net.sbo.mod.partyfinder.PartyPlayer
import net.sbo.mod.partyfinder.PlayerStatsCache
import net.sbo.mod.partyfinder.api.GeneralStats
import net.sbo.mod.partyfinder.api.Networth
import net.sbo.mod.partyfinder.api.PfError
import net.sbo.mod.partyfinder.api.OwnStatsBody
import net.sbo.mod.partyfinder.api.PartyFinderApi
import net.sbo.mod.partyfinder.api.PlayerStats
import net.sbo.mod.partyfinder.api.ProfileEntry
import net.sbo.mod.partyfinder.api.ViewerStatsBody
import net.sbo.mod.partyfinder.api.TrackingData
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.SboKey
import java.util.concurrent.TimeUnit

internal data class ViewedProfile(
    val uuid: String,
    val name: String,
    // category, subcategory ("" without), stat id
    val stats: Map<String, Map<String, Map<String, JsonElement>>>,
    val tracking: TrackingData? = null,
    val profile: String? = null,
    val profileId: String? = null,
    val profiles: List<ProfileEntry> = emptyList(),
    val dataAt: Long? = null,
    val refreshAtNanos: Long? = null,
    val networth: Networth? = null,
    val skillAverage: Double? = null,
    val general: GeneralStats? = null,
    // category > subcategory > option > option value > stat: stats that change with an option, e.g. the Kuudra tier
    val byOption: Map<String, Map<String, Map<String, Map<String, Map<String, JsonElement>>>>> = emptyMap(),
    val items: PlayerItems? = null,
    val apisOff: List<String> = emptyList(),
    val oldData: Map<String, Long> = emptyMap()
) {
    constructor(player: PlayerStats, loadedAtNanos: Long) : this(
        uuid = player.uuid,
        name = player.name,
        stats = player.stats,
        tracking = player.tracking,
        profile = player.profileName.ifBlank { null },
        profileId = player.profileId.ifBlank { null },
        profiles = player.profiles,
        dataAt = player.dataAt.takeIf { it > 0 },
        refreshAtNanos = player.refreshIn.takeIf { it > 0 }?.let { loadedAtNanos + TimeUnit.SECONDS.toNanos(it.toLong()) },
        networth = player.networth,
        skillAverage = player.general?.skillAverage ?: player.skillAverage,
        general = player.general,
        byOption = player.byOption,
        items = ProfileViewerApi.items("${player.uuid}:${player.profileId}", player.items),
        apisOff = player.apisOff,
        oldData = player.oldData
    )

    fun anyStat(statId: String): JsonElement? = stats.values.asSequence().flatMap { it.values }.firstNotNullOfOrNull { it[statId] }

    /** Whether a missing value of this stat comes from an API setting the player turned off. */
    fun hiddenByApi(statId: String): Boolean = PartyCategories.stat(statId)?.apis.orEmpty().any { it in apisOff }

    val ironman: Boolean get() = (anyStat("ironman") as? JsonPrimitive)?.booleanOrNull == true

    val gameMode: String? get() = profiles.firstOrNull { it.id == profileId }?.gameMode

    fun refreshWaitMillis(): Long {
        val deadline = refreshAtNanos ?: return 0L
        val remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
        return remaining.takeIf { it >= 1000 } ?: 0L
    }
}

internal data class PerValue(val subType: String, val statId: String, val optionId: String)

internal object ViewerLayout {
    val HIDDEN_CATEGORIES = setOf("bestiary")
    val HIDDEN_STATS = setOf("frozenBlaze", "frozenWaterPungi", "safariTickets", "slayerLevel", "kuudraCompletions", "kuudraWave100", "dianaAttributes", "dianaBestiary", "dianaPerks")

    val TOP: Map<String, List<String>> = mapOf(
        "fishing" to listOf("trophyFisher", "trophyFishCaught", "bloodshotBelt")
    )

    val PER_VALUE: Map<String, List<PerValue>> = mapOf(
        "kuudra" to listOf(PerValue("waves", "kuudraHighestWave", "tier"))
    )

    val NO_SUBCATEGORIES = setOf("kuudra")
}

internal object ProfileViewerApi {
    const val MAX_OTHERS = 5

    private const val ITEMS_KEPT = 6

    private class UnpackedItems(val packed: String, val items: PlayerItems)

    /**
     * The last profiles by uuid and profile id, with their built stacks so going back to one shows the items right
     * away. Only a few, the stacks of a full storage take memory.
     */
    private val unpacked = LinkedHashMap<String, UnpackedItems>(16, 0.75f, true)

    fun items(key: String, packed: String?): PlayerItems? {
        packed ?: return null
        // The backend sends the same text as long as the items did not change
        synchronized(unpacked) { unpacked[key]?.takeIf { it.packed == packed }?.let { return it.items } }
        val items = PlayerItems.unpack(packed) ?: return null
        synchronized(unpacked) {
            unpacked[key]?.takeIf { it.packed == packed }?.let { return it.items }
            unpacked[key] = UnpackedItems(packed, items)
            while (unpacked.size > ITEMS_KEPT) unpacked.remove(unpacked.keys.first())
        }
        return items
    }

    private fun viewed(stats: PlayerStats) = ViewedProfile(stats, PlayerStatsCache.loadedAtNanos(stats.uuid) ?: System.nanoTime())

    fun cached(nameOrUuid: String): ViewedProfile? = PlayerStatsCache.cached(nameOrUuid)?.let(::viewed)

    /**
     * Always requests the stats from the backend, since it may have newer ones than the mod loaded earlier.
     * With fromCache, stats from the last 10 minutes are used instead.
     */
    fun player(name: String, refresh: Boolean, fromCache: Boolean = false, onError: (PfError) -> Unit, onDone: (ViewedProfile) -> Unit) {
        val own = name.equals(Player.getName() ?: Player.accountName(), ignoreCase = true) && OwnStats.uuid().isNotEmpty()
        if (own && refresh) PartyPlayer.reloadStats(onError) { onDone(viewed(it)) }
        else if (own) PlayerStatsCache.own(fromCache = fromCache, onError = onError) { onDone(viewed(it)) }
        else PlayerStatsCache.player(name, refresh, fromCache, items = true, onError = onError) { onDone(viewed(it)) }
    }

    /**
     * Loads another profile of the player. It stays out of PlayerStatsCache, because the party finder reads that cache
     * and needs the profile the player is on.
     */
    fun otherProfile(name: String, profileId: String, refresh: Boolean, onError: (PfError) -> Unit, onDone: (ViewedProfile) -> Unit) {
        val done = { stats: PlayerStats -> onDone(ViewedProfile(stats, System.nanoTime())) }
        val own = name.equals(Player.getName() ?: Player.accountName(), ignoreCase = true) && OwnStats.uuid().isNotEmpty()
        if (own && SboKey.get().isNotBlank()) {
            val body = OwnStatsBody(uuid = OwnStats.uuid(), refresh = refresh.takeIf { it }, items = true, profileId = profileId)
            return PartyFinderApi.ownStats(body, onError, done)
        }
        val body = ViewerStatsBody(names = listOf(name), refresh = refresh.takeIf { it }, items = true, profileId = profileId)
        PartyFinderApi.viewerStats(body, onError) { data ->
            data.players.firstOrNull()?.let(done) ?: onError(data.failed.firstOrNull()?.error ?: PfError(PfError.NO_PROFILE, "No stats found"))
        }
    }

    fun party(uuids: List<String>, onError: (PfError) -> Unit, onDone: (List<ViewedProfile>) -> Unit) =
        PlayerStatsCache.players(uuids.take(MAX_OTHERS), onError) { players -> onDone(players.map(::viewed)) }
}
