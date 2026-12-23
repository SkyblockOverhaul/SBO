package net.sbo.mod.diana.achievements

import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.sbo.mod.SBO.logger
import net.sbo.mod.SBO.mc
import net.sbo.mod.settings.categories.Privacy
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.SboFolder
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboModule
import net.sbo.mod.utils.game.World
import net.sbo.mod.utils.http.SboApi
import net.sbo.mod.utils.time.TimeUtil

/**
 * With Global Achievements on, sends the ids of the unlocked achievements on the first SkyBlock join after the game
 * starts and again when they change, at most every 30 seconds. The achievements window then shows for every
 * achievement the percentage of players who have it. Turning the setting off takes the account out of the global
 * numbers.
 */
@SboModule
object GlobalAchievements {
    /** Several unlocks in a row go out in one upload. */
    private const val UPLOAD_GAP_MS = 30_000L
    private const val RETRY_MS = 60_000L
    private const val STATS_MAX_AGE_MS = 10 * 60_000L

    data class Stats(val players: Int, val counts: Map<Int, Int>) {
        fun count(id: Int): Int = counts[id] ?: 0
        fun percent(id: Int): Double = if (players == 0) 0.0 else count(id) * 100.0 / players
    }

    var stats: Stats? = null
        private set
    private var statsAt = 0L
    private var statsLoading = false

    /** The ids of the last reported achievements per account since the game started. */
    private val sent = mutableMapOf<String, Set<Int>>()
    private var busy = false
    private var nextTryAt = 0L
    private var lastUploadAt = 0L

    // Client-thread updates replace the list so callbacks can unregister during notification.
    private var listeners = emptyList<() -> Unit>()

    val enabled: Boolean get() = Privacy.globalAchievements == Privacy.AchievementSharing.SHARE

    fun init() {
        Register.onTick(20) { tick() }
    }

    /** The listener runs on the client thread whenever the global unlocks per achievement are loaded. Returns the call that removes it again. */
    fun addListener(listener: () -> Unit): () -> Unit {
        listeners += listener
        return { listeners -= listener }
    }

    private fun tick(now: Long = TimeUtil.currentTimeMillis()) {
        if (busy || now < nextTryAt) return
        val account = SboFolder.uuid.takeIf { it.isNotEmpty() } ?: return
        if (!enabled) {
            if (DataManager.sboData.achievementsShared) unshare(account, now)
            return
        }
        if (!World.isInSkyblock()) return
        val last = sent[account]
        if (last != null && (now - lastUploadAt < UPLOAD_GAP_MS || matchesUnlockedIds(last))) return

        val unlocked = HashSet<Int>()
        forEachUnlockedId { unlocked.add(it) }
        upload(account, unlocked, now)
    }

    private fun matchesUnlockedIds(last: Set<Int>): Boolean {
        var count = 0
        forEachUnlockedId {
            if (it !in last) return false
            count++
        }
        // All current IDs were present. A smaller count means some were removed.
        return count == last.size
    }

    private inline fun forEachUnlockedId(action: (Int) -> Unit) {
        val registered = AchievementManager.achievements
        DataManager.achievementsData.totalAchievements.forEach { (id, total) ->
            if (total > 0 && id in registered) action(id)
        }
    }

    private fun upload(account: String, unlocked: Set<Int>, now: Long) {
        busy = true
        lastUploadAt = now
        SboApi.shareAchievements(unlocked.sorted())
            .toJsonObject { body ->
                mc.execute {
                    busy = false
                    if (body["Success"]?.jsonPrimitive?.booleanOrNull == true) {
                        sent[account] = unlocked
                        if (!DataManager.sboData.achievementsShared && SboFolder.uuid == account) {
                            DataManager.sboData.achievementsShared = true
                            DataManager.sboData.save()
                        }
                    } else {
                        logger.warn("[SBO] Global achievements upload refused: {}", body["Error"]?.jsonPrimitive?.contentOrNull)
                        nextTryAt = TimeUtil.currentTimeMillis() + RETRY_MS
                    }
                }
            }
            .error {
                mc.execute {
                    busy = false
                    nextTryAt = TimeUtil.currentTimeMillis() + RETRY_MS
                }
            }
    }

    private fun unshare(account: String, now: Long) {
        busy = true
        nextTryAt = now + RETRY_MS
        SboApi.unshareAchievements()
            .toJsonObject { body ->
                mc.execute {
                    busy = false
                    if (body["Success"]?.jsonPrimitive?.booleanOrNull == true && SboFolder.uuid == account) {
                        sent.remove(account)
                        DataManager.sboData.achievementsShared = false
                        DataManager.sboData.save()
                        nextTryAt = 0L
                    }
                }
            }
            .error { mc.execute { busy = false } }
    }

    /** Loads the global unlocks per achievement when they are missing or older than ten minutes, only while the setting is on. */
    fun refresh() {
        val now = TimeUtil.currentTimeMillis()
        if (!enabled || statsLoading || stats != null && now - statsAt < STATS_MAX_AGE_MS) return
        statsLoading = true
        SboApi.globalAchievements()
            .toJsonObject { body ->
                val players = body["players"]?.jsonPrimitive?.intOrNull
                val counts = runCatching {
                    body["achievements"]?.jsonObject?.mapNotNull { [id, count] ->
                        val key = id.toIntOrNull() ?: return@mapNotNull null
                        count.jsonPrimitive.intOrNull?.let { key to it }
                    }?.toMap()
                }.getOrNull()
                mc.execute {
                    statsLoading = false
                    if (players != null && counts != null) {
                        stats = Stats(players, counts)
                        statsAt = TimeUtil.currentTimeMillis()
                        listeners.forEach { it() }
                    }
                }
            }
            .error { mc.execute { statsLoading = false } }
    }
}
