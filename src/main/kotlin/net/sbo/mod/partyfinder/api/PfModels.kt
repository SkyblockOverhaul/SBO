package net.sbo.mod.partyfinder.api

import kotlinx.serialization.Serializable
import net.sbo.mod.utils.MojangAuth
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

/** Error of a `/pf` call. Codes come from the backend, plus [PfError.NETWORK] and [PfError.BAD_RESPONSE] from the mod. */
@Serializable
data class PfError(
    val code: String = "UNKNOWN",
    val message: String = "",
    val problems: List<Problem> = emptyList()
) {
    companion object {
        const val NETWORK = "NETWORK"
        const val BAD_RESPONSE = "BAD_RESPONSE"
        const val REQS_NOT_MET = "REQS_NOT_MET"
        const val PARTY_FULL = "PARTY_FULL"
        const val PARTY_NOT_FOUND = "PARTY_NOT_FOUND"
        const val PARTY_TOO_OLD = "PARTY_TOO_OLD"
        const val CATEGORY_CLOSED = "CATEGORY_CLOSED"
        const val DEFINITIONS_OUTDATED = "DEFINITIONS_OUTDATED"
        const val INVALID_REQUEST = "INVALID_REQUEST"
        const val INVALID_KEY = "INVALID_KEY"
        const val NO_PROFILE = "NO_PROFILE"
        const val HYPIXEL_UNAVAILABLE = "HYPIXEL_UNAVAILABLE"
        const val RATE_LIMITED = "RATE_LIMITED"
        const val REPORT_NOT_ALLOWED = "REPORT_NOT_ALLOWED"
        const val INTERNAL_ERROR = "INTERNAL_ERROR"
        const val MOD_OUTDATED = "MOD_OUTDATED"
        const val TOO_SOON = "TOO_SOON"
        const val KEY_NOT_YOURS = MojangAuth.KEY_NOT_YOURS
        const val MOJANG_BUSY = MojangAuth.MOJANG_BUSY
    }
}

/** One failed requirement: [stat] is a stat id, `role` or `ironman`. */
@Serializable
data class Problem(
    val name: String = "",
    val stat: String = "",
    val have: JsonElement = JsonNull,
    val need: JsonElement = JsonNull,
    /** Own burrows per hour without a value: how much more playtime the running event needs before it shows one. */
    val playtimeLeftMs: Long? = null
)

// GET /pf/categories

@Serializable
data class CategoriesData(
    val version: String,
    val stats: List<StatDef> = emptyList(),
    val categories: List<CategoryDef> = emptyList()
)

@Serializable
data class StatDef(
    val id: String,
    val label: String = id,
    val info: String = "",
    /** exact, calculated, minimum or reported */
    val accuracy: String = "exact",
    /** number, flag, rarity, items or breakdown */
    val kind: String = "number",
    val unverifiedUpTo: Double? = null,
    /** Highest value a party can ask for */
    val max: Int? = null,
    val valueLabels: List<String> = emptyList(),
    /** Hypixel API settings the value needs, e.g. inventory */
    val apis: List<String> = emptyList()
)

enum class RequirementType(val id: String) {
    MIN("min"), FLAG("flag"), RARITY("rarity"), ANY_OF("anyOf");

    companion object {
        private val byId = entries.associateBy { it.id }
        fun fromId(id: String): RequirementType? = byId[id]
    }
}

@Serializable
data class ReqDef(
    val stat: String,
    /** min, flag, rarity or anyOf */
    val type: String,
    val choices: List<ItemChoice> = emptyList()
) {
    // Keep unknown server types intact when serializing the definition again.
    val requirementType: RequirementType? get() = RequirementType.fromId(type)
}

@Serializable
data class ItemChoice(
    val id: String,
    val label: String = id,
    val tiers: Boolean = false,
    val minLevel: Int? = null,
    // Base rarity ("LEGENDARY"), pets have none
    val rarity: String? = null,
    // Rarities a pet exists in, lowest first; with more than one the creator may ask for a minimum
    val rarities: List<String> = emptyList()
) {
    /** Field of a pick that holds its lowest tier or rarity, null when the creator can't choose one. */
    val minimumField: String? get() = if (tiers) "minTier" else if (rarities.size > 1) "minRarity" else null
}

@Serializable
data class PartyOption(
    val id: String,
    val label: String = id,
    val values: List<OptionValue> = emptyList(),
    val default: String = "",
    // Several values at once, sent as a comma separated list of ids
    val multiple: Boolean = false,
    // Stats read this field (e.g. the slayer tier), own stats are loaded per value
    val affectsStats: Boolean = false,
    // Hover text that says what the field means
    val info: String = ""
) {
    /** Picked value ids of a [multiple] field, in definition order. */
    fun picks(value: String?): List<String> {
        val picked = value.orEmpty().split(',')
        return values.map { it.id }.filter { it in picked }
    }
}

@Serializable
data class OptionValue(val id: String, val label: String = id)

@Serializable
data class RoleDef(
    val id: String,
    val label: String = id,
    /** How much one player of this role counts towards the roleWeightLimit of the subcategory, e.g. the eyes they place. */
    val weight: Int = 0
)

@Serializable
data class CategoryDef(
    val id: String,
    val label: String = id,
    val minSize: Int = 2,
    val maxSize: Int = 6,
    val reqs: List<ReqDef> = emptyList(),
    val display: List<String> = emptyList(),
    // Stats only the profile viewer shows
    val viewer: List<String> = emptyList(),
    val options: List<PartyOption> = emptyList(),
    val roles: List<RoleDef> = emptyList(),
    /** Most players per role, e.g. 1 for one player per Safari biome; null means no limit. */
    val roleLimit: Int? = null,
    /** Islands the party plays on, empty when not set. */
    val islands: List<String> = emptyList(),
    val subcategories: List<SubcategoryDef> = emptyList()
)

@Serializable
data class SubcategoryDef(
    val id: String,
    val label: String = id,
    val reqs: List<ReqDef> = emptyList(),
    val display: List<String> = emptyList(),
    val viewer: List<String> = emptyList(),
    val options: List<PartyOption> = emptyList(),
    /** Replaces the roles of the category when set. */
    val roles: List<RoleDef>? = null,
    val roleLimit: Int? = null,
    /** The highest total weight of all roles in one party, the leader's role included. */
    val roleWeightLimit: Int? = null,
    val maxSize: Int? = null,
    val event: String? = null,
    val open: Boolean = true,
    val opensAt: Long? = null,
    /** Parties can be created, also shortly before the event starts; null from older backends */
    val createOpen: Boolean? = null,
    /** Open according to the SkyBlock calendar alone, so the event surely runs. open can also cover bonus time around holidays. */
    val calendarOpen: Boolean = false,
    val calendarOpensAt: Long? = null,
    /** When that window ends, only set while it is open and the end is known. */
    val calendarClosesAt: Long? = null,
    // How this kind of party works, shown above the list and the create form
    val info: String? = null,
    /** Replaces the islands of the category when set. */
    val islands: List<String>? = null
)

// Party list and member stats

@Serializable
data class PartiesData(val parties: List<PartyView> = emptyList())

// Listed parties per party key ("fishing", "fishing/lava"), unfiltered
@Serializable
data class PartyCounts(val counts: Map<String, Int> = emptyMap())

@Serializable
data class PartyView(
    /** Leader uuid without dashes. */
    val id: String,
    val partyType: String,
    val subType: String = "",
    val partySize: Int = 6,
    val memberCount: Int = 1,
    val note: String = "",
    val createdAt: Long = 0,
    val reqs: Map<String, JsonElement> = emptyMap(),
    val options: Map<String, String> = emptyMap(),
    val roles: WantedRoles = WantedRoles(),
    val members: List<MemberView> = emptyList()
) {
    val leader: MemberView? get() = members.firstOrNull { it.uuid == id } ?: members.firstOrNull()

    /** Wanted roles nobody plays yet; a role wanted twice and taken once is open once. */
    val openRoles: List<String> get() {
        val open = roles.wanted.toMutableList()
        members.forEach { member -> member.role?.let { open.remove(it) } }
        return open
    }

    /** The party asks for roles and every one of them is taken, so nobody can join. */
    val rolesTaken: Boolean get() = roles.wanted.isNotEmpty() && openRoles.isEmpty()
}

/** A role listed twice is wanted for two players. */
@Serializable
data class WantedRoles(val wanted: List<String> = emptyList())

@Serializable
data class MemberView(
    val uuid: String,
    val name: String = "",
    val role: String? = null,
    val updatedAt: Long = 0,
    /** By stat id, `null` means no data. */
    val stats: Map<String, JsonElement> = emptyMap(),
    /** Stats the mod reported itself, e.g. `bph` with its scope. */
    val reported: Map<String, ReportedStat> = emptyMap()
)

/**
 * scope says which event the value is from. For the player's own burrows per hour without a value it is "waiting" and
 * playtimeLeftMs says how much more playtime the running event needs.
 */
@Serializable
data class ReportedStat(val scope: String = "", val playtimeLeftMs: Long? = null)

@Serializable
data class CheckData(
    val members: List<MemberView> = emptyList(),
    val problems: List<Problem> = emptyList(),
    /** Only filled when the request had subTypes, keyed by subcategory id. */
    val bySubType: Map<String, List<MemberView>> = emptyMap(),
    /** Only filled when the request had scopes, in the same order. An unknown subcategory gives null. */
    val byScope: List<List<MemberView>?> = emptyList()
)

// Request bodies

@Serializable
data class PartyBody(
    val partyType: String,
    val subType: String = "",
    val version: String = "",
    val uuids: List<String>,
    val partySize: Int,
    val note: String = "",
    val reqs: Map<String, JsonElement> = emptyMap(),
    val options: Map<String, String> = emptyMap(),
    val roles: RolesBody = RolesBody(),
    /** A failed update leaves the listing as it was. */
    val keepOnFail: Boolean? = null
)

@Serializable
data class RolesBody(
    val wanted: List<String> = emptyList(),
    val members: Map<String, String> = emptyMap()
)

@Serializable
data class CheckBody(
    val partyType: String,
    val subType: String = "",
    /** Exactly one of [uuids] and [names]; the backend only takes uuids with a key. */
    val uuids: List<String>? = null,
    val partyId: String? = null,
    val role: String? = null,
    val options: Map<String, String>? = null,
    val readcache: Boolean? = null,
    val names: List<String>? = null,
    /** Loads the stats for several subcategories at once, subType is ignored then. */
    val subTypes: List<String>? = null,
    /** Same as subTypes, but every entry can have its own options. */
    val scopes: List<CheckScope>? = null
)

@Serializable
data class CheckScope(val subType: String, val options: Map<String, String>? = null)

// POST /pf/player/stats and /pv/players/stats: every category of a player in one answer

/** Send either uuid or name. A uuid only works with a valid SBO key. */
@Serializable
data class OwnStatsBody(
    val uuid: String? = null,
    val name: String? = null,
    val refresh: Boolean? = null,
    val items: Boolean? = null,
    /** Loads this profile instead of the one the player is on, used by the profile viewer. */
    val profileId: String? = null
)

@Serializable
data class ProfileBody(val profileId: String)

/** Send either uuids or names, at most 5 players. */
@Serializable
data class ViewerStatsBody(
    val uuids: List<String>? = null,
    val names: List<String>? = null,
    val refresh: Boolean? = null,
    // Only works when requesting data for one player
    val items: Boolean? = null,
    val profileId: String? = null
)

@Serializable
data class ViewerStatsData(val players: List<PlayerStats> = emptyList(), val failed: List<StatsFailure> = emptyList())

@Serializable
data class StatsFailure(val uuid: String = "", val error: PfError = PfError())

@Serializable
data class PlayerStats(
    val uuid: String,
    val name: String = "",
    val profileName: String = "",
    val profileId: String = "",
    /** Every profile of the player, with all items. */
    val profiles: List<ProfileEntry> = emptyList(),
    val dataAt: Long = 0,
    // seconds
    val refreshIn: Int = 0,
    val skillAverage: Double? = null,
    val general: GeneralStats? = null,
    val networth: Networth? = null,
    // base64 gzipped JSON like Hypixel API
    val items: String? = null,
    // category, subcategory ("" without), stat id; with the default party options
    val stats: Map<String, Map<String, Map<String, JsonElement>>> = emptyMap(),
    // category > subcategory > option > option value > stat: stats that change with an option, e.g. the slayer tier
    val byOption: Map<String, Map<String, Map<String, Map<String, Map<String, JsonElement>>>>> = emptyMap(),
    val reported: Map<String, ReportedStat> = emptyMap(),
    val tracking: TrackingData? = null,
    /** Every Hypixel API setting the player turned off, e.g. inventory, skills, banking, vault. */
    val apisOff: List<String> = emptyList(),
    /** API part to when its data was loaded, for parts the player turned off after SBO last saw them. */
    val oldData: Map<String, Long> = emptyMap(),
    val stale: Boolean = false
) {
    /** The stats of one party target with its fields, like the member check returns them. */
    fun member(partyType: String, subType: String, options: Map<String, String> = emptyMap()): MemberView? {
        val base = stats[partyType]?.get(subType) ?: return null
        val changes = byOption[partyType]?.get(subType).orEmpty()
        val picked = options.entries.fold(base) { acc, [field, value] -> acc + changes[field]?.get(value).orEmpty() }
        return MemberView(uuid, name, stats = picked, reported = reported)
    }
}

/** Calculated with SkyHelper Networth. */
@Serializable
data class Networth(val total: Double = 0.0, val unsoulbound: Double = 0.0, val parts: Map<String, Double> = emptyMap())

@Serializable
data class LevelAndXp(val level: Int = 0, val xp: Double = 0.0)

/** One profile of a player. The game mode is normal, ironman, Stranded or bingo, null when the server does not know it. */
@Serializable
data class ProfileEntry(val id: String, val name: String, val gameMode: String? = null)

/** What the profile viewer shows. Coins are null when the API is off. */
@Serializable
data class GeneralStats(
    val sbLevel: Int = 0,
    val magicalPower: Int? = null,
    val skillAverage: Double? = null,
    // by skill in lowercase, null while the skills API is off
    val skills: Map<String, LevelAndXp>? = null,
    val catacombsLevel: Int = 0,
    val slayers: Map<String, LevelAndXp> = emptyMap(),
    val purse: Double? = null,
    val bank: Double? = null,
    val personalBank: Double? = null,
    val bestiaryMilestone: Int = 0,
    val hotmLevel: Int = 0
)

@Serializable
data class TrackingData(
    val tracking: Double = 0.0,
    val max: Double = 0.0,
    val sources: List<TrackingSource> = emptyList(),
    val unverifiedUpTo: Double? = null
)

@Serializable
data class TrackingSource(
    val id: String,
    val label: String = id,
    val info: String = "",
    val value: Double = 0.0,
    val max: Double = 0.0,
    val level: Int? = null,
    val maxLevel: Int? = null
)

@Serializable
internal data class StatsReportBody(
    val bph: BphReport,
    /**
     * Why the report was sent: "start" shortly after the game started, "scheduled" for the regular one, "hour" once a
     * profile has the playtime for a value, "leave" when the player leaves SkyBlock, "close" when the game closes and
     * "private" when the player stopped sharing.
     */
    val trigger: String,
)

@Serializable
data class RulesData(val intro: String = "", val rules: List<Rule> = emptyList(), val outro: String = "")

@Serializable
data class Rule(val title: String = "", val text: String = "")

/** [partyId] is the leader uuid, [reason] one of [ReportReason]. */
@Serializable
data class PartyReportBody(val partyId: String, val reason: String, val details: String? = null)

enum class ReportReason(val id: String, val label: String) {
    OFFENSIVE_NOTE("offensive_note", "Offensive note"),
    SELLING("selling", "Selling carries or services"),
    ADVERTISING("advertising", "Advertising"),
    FAKE_PARTY("fake_party", "Fake or misleading party"),
    OTHER("other", "Other");

    companion object {
        const val MIN_OTHER_DETAILS = 10
        const val MAX_DETAILS = 200
        fun of(id: String?) = entries.firstOrNull { it.id == id }
    }
}

/** The event record of the current mayor term, see EventRecord. Its burrows and playtime are the sum of all profiles. */
@Serializable
internal data class BphReport(
    val burrows: Long,
    val playtimeMs: Long,
    val mayorYear: Int,
    /** Another mod hooks into the Diana tracker or the event record. */
    val modified: Boolean,
    val mods: List<String> = emptyList(),
    /** Each SkyBlock profile's counts from the event record. */
    val eventRecord: List<BphRecordProfile> = emptyList(),
    /** False when the player stopped sharing, the report carries no burrows or playtime then. */
    val share: Boolean? = null,
)

/** One SkyBlock profile's counts of the event record for the current mayor term. */
@Serializable
internal data class BphRecordProfile(
    val id: String,
    val name: String? = null,
    val burrows: Long,
    val playtimeMs: Long,
    /** The burrows by the rarity of the summoned Griffin. */
    val griffin: Map<String, Long>? = null,
    /** The burrows that spawned a mob, by the rarity of the summoned Griffin. */
    val mobs: Map<String, Long>? = null,
)

/** The answer to a report, empty from servers that say nothing more. */
@Serializable
internal data class StatsReportAnswer(
    /** Report again after this many seconds instead of the normal pace, null for the normal pace. */
    val nextReportSeconds: Int? = null,
    /** Per profile id: the playtime still missing until the party finder shows a value, missing once it shows one. */
    val showsAfterMs: Map<String, Long> = emptyMap(),
    /** What the party finder shows for the profile the player is on, null for nothing. */
    val partyFinderBph: Int? = null,
)

/** The server's copy of the event record of the key's account for the current mayor term. */
@Serializable
internal data class EventRecordData(val mayorYear: Int = 0, val profiles: List<EventRecordCopy> = emptyList())

@Serializable
internal data class EventRecordCopy(val id: String, val burrows: Long = 0, val playtimeMs: Long = 0)
