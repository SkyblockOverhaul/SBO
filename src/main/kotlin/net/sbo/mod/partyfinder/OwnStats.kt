package net.sbo.mod.partyfinder

import net.sbo.mod.SBOKotlin.logger
import net.sbo.mod.partyfinder.api.MemberView
import net.sbo.mod.partyfinder.api.PartyFinderApi
import net.sbo.mod.partyfinder.api.PfError
import net.sbo.mod.partyfinder.api.ProfileBody
import net.sbo.mod.utils.Player
import net.sbo.mod.utils.SboKey
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.ProfileData
import net.sbo.mod.utils.data.cloud.CloudSync
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.game.ScoreBoard
import net.sbo.mod.utils.game.TabList
import net.sbo.mod.utils.events.annotations.SboModule

/** The player's own stats per party target, for "can I join?". They come from PlayerStatsCache, every category in one request. */
@SboModule
object OwnStats {
    private val profileIdRegex = Regex("^Profile ID: ([0-9a-fA-F-]{32,36})$")
    private val profileNameRegex = Regex("""^(?:You are playing on profile|Your profile was changed to): (\w+)(?: \(.+\))?$""")
    /**
     * The symbol Bingo (Ⓑ) and Stranded (☀) profiles have after their name in the tab list ("Profile: Zucchini Ⓑ")
     * and after the sidebar title ("SKYBLOCK Ⓑ"), in changing colours. Hypixel's chat lines don't show it.
     */
    private val sideProfileMark = Regex("[Ⓑ☀]")
    /** How long SBO waits for the tab list to name the profile before it goes by the sidebar title. */
    private const val PROFILE_KIND_WAIT_TICKS = 20 * 10

    // The profile Hypixel named after the last join or switch, null before the first one
    private var profileId: String? = null
    /** The name of the profile (like Papaya), Hypixel sends it right before the profile ID. */
    private var profileName: String? = null

    /** The SkyBlock profile Hypixel named after the last join or switch. Null before the first one. */
    fun profileId(): String? = profileId

    fun uuid(): String = Player.getUUIDString().replace("-", "").ifEmpty { Player.accountUuid() }

    fun init() {
        // Hypixel names the profile after every SkyBlock join and every switch. Its API only shows a switch
        // after a while, so the mod sends the profile ID to the SBO server, which then knows about the switch right away.
        Register.onChatMessage(profileNameRegex, noFormatting = true) { _, match ->
            profileName = match.groupValues[1]
        }
        Register.onChatMessage(profileIdRegex, noFormatting = true) { _, match ->
            onProfileId(match.groupValues[1])
        }
    }

    private fun onProfileId(id: String) {
        val key = id.replace("-", "").lowercase()
        val name = profileName
        name?.let { DataManager.rememberProfileName(key, it) }
        profileName = null
        // Diana trackers, past events and drop counters are kept per profile. Whether this one may take the data from
        // before the profiles is only known once the tab list or the sidebar shows if it is a Bingo profile.
        DataManager.switchProfile(key, takesOldData = null)
        whenKindKnown(name) { side -> if (ProfileData.current == key) DataManager.switchProfile(key, takesOldData = !side) }
        // Cloud Sync compares the Diana data of this profile, so its first check waits for it
        CloudSync.onSkyBlockProfile()
        if (id.equals(profileId, ignoreCase = true)) return
        val switched = profileId != null
        profileId = id
        val reload = {
            if (switched) {
                clear()
                PartyPlayer.load()
            }
        }
        if (SboKey.get().isBlank()) return reload()
        PartyFinderApi.reportProfile(ProfileBody(id), onError = { error ->
            logger.warn("[SBO] Profile not sent: ${error.message}")
            reload()
        }) { reload() }
    }

    /**
     * Calls [callback] with whether the profile Hypixel just named [name] is a Bingo or Stranded one: once the tab list
     * names it, a tab line of the server before doesn't count. Without that line (players can hide it) after a while
     * by the sidebar title.
     */
    private fun whenKindKnown(name: String?, callback: (side: Boolean) -> Unit) {
        var waited = 0
        Register.onTick(5) { unregister ->
            waited += 5
            val tab = TabList.findInfo("Profile: ")?.removeFormatting()
            when {
                tab != null && (name == null || tab.startsWith(name)) -> callback(sideProfileMark.containsMatchIn(tab))
                waited >= PROFILE_KIND_WAIT_TICKS -> callback(sideProfileMark.containsMatchIn(ScoreBoard.getTitle().removeFormatting()))
                else -> return@onTick
            }
            unregister()
        }
    }

    fun clear() = PlayerStatsCache.forget(uuid())

    /** Party fields the stats depend on (e.g. the slayer tier), missing ones at their default. Empty for most targets. */
    fun statOptions(target: PartyTarget, options: Map<String, String> = emptyMap()): Map<String, String> =
        target.options.asSequence().filter { it.affectsStats }.associate { it.id to (options[it.id] ?: it.default) }

    fun cached(target: PartyTarget, options: Map<String, String> = emptyMap()): MemberView? =
        PlayerStatsCache.cached(uuid())?.member(target.partyType, target.subType, statOptions(target, options))

    private fun noStats() = PfError(PfError.NO_PROFILE, "No stats found")

    /** With force the backend loads from Hypixel again, at most every 5 minutes. */
    fun get(
        target: PartyTarget,
        options: Map<String, String> = emptyMap(),
        force: Boolean = false,
        onError: (PfError) -> Unit,
        callback: (MemberView) -> Unit
    ) {
        PlayerStatsCache.own(force, onError = onError) { stats ->
            stats.member(target.partyType, target.subType, statOptions(target, options))?.let(callback) ?: onError(noStats())
        }
    }

    /** Your own stats for every subcategory of "All". */
    fun getAll(targets: List<PartyTarget>, onError: (PfError) -> Unit, callback: (PartyTarget, MemberView) -> Unit) {
        PlayerStatsCache.own(onError = onError) { stats ->
            targets.forEach { target ->
                stats.member(target.partyType, target.subType, statOptions(target))?.let { callback(target, it) } ?: onError(noStats())
            }
        }
    }

    /** Your own stats for several parties, each party can have its own fields like the slayer tier. */
    fun getMany(
        wanted: List<Pair<PartyTarget, Map<String, String>>>,
        onError: (PartyTarget, Map<String, String>, PfError) -> Unit,
        callback: (PartyTarget, Map<String, String>, MemberView) -> Unit
    ) {
        PlayerStatsCache.own(onError = { error -> wanted.forEach { (target, options) -> onError(target, options, error) } }) { stats ->
            wanted.forEach { (target, options) ->
                stats.member(target.partyType, target.subType, statOptions(target, options))?.let { callback(target, options, it) }
                    ?: onError(target, options, noStats())
            }
        }
    }
}
