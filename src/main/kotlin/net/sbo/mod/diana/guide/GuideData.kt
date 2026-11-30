package net.sbo.mod.diana.guide

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.world.item.ItemStack
import net.sbo.mod.SBOKotlin
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.partyfinder.api.PartyFinderApi
import net.sbo.mod.profileviewer.BuiltItem
import net.sbo.mod.profileviewer.DisplayItemStacks
import net.sbo.mod.utils.data.LocalStore
import net.sbo.mod.utils.http.SboApi
import net.sbo.mod.utils.time.TimeUtil

/** Who wrote the guide the window is built from. Shown under every tab. */
@Serializable
internal data class GuideCredit(
    val guide: String,
    val author: String,
    val support: String,
    val url: String,
    val discord: String,
    val questions: String
)

/**
 * One line of a progression step. When its check passes the line is struck through. A line without a check is an
 * explanation and never is.
 *
 * @property slots Loadout slot keys that all have to be there
 * @property items Skyblock ids of which the player has to own one
 * @property magicalPower the Magical Power from the SBO profile that has to be reached
 * @property enchant "slot:enchant:level" like "weapon:looting:7"
 * @property attributes "all" when every attribute has to be maxed
 * @property magicFind every Magic Find source of the guide that always counts has to be there
 * @property reforge Loadout slot keys whose item has to carry the reforge of the slot
 * @property recomb Loadout slot keys whose item has to be recombobulated
 * @property scroll Loadout slot keys whose item has to carry the power scroll of the slot
 * @property fragged Loadout slot keys whose item has to be the fragged one of the slot
 * @property enchants Loadout slot keys whose item has to carry every enchant of the slot at its level
 */
@Serializable
internal data class PathDetail(
    val text: String,
    val slots: List<String> = emptyList(),
    val items: List<String> = emptyList(),
    val magicalPower: Int? = null,
    val enchant: String? = null,
    val attributes: String? = null,
    val magicFind: Boolean = false,
    val reforge: List<String> = emptyList(),
    val recomb: List<String> = emptyList(),
    val scroll: List<String> = emptyList(),
    val fragged: List<String> = emptyList(),
    val enchants: List<String> = emptyList()
) {
    val checked: Boolean
        get() = slots.isNotEmpty() || items.isNotEmpty() || magicalPower != null || enchant != null || attributes != null ||
            magicFind || reforge.isNotEmpty() || recomb.isNotEmpty() || scroll.isNotEmpty() || fragged.isNotEmpty() ||
            enchants.isNotEmpty()
}

/**
 * One step of the progression.
 *
 * @property title the short name in the step bar
 * @property details what to get or do in this step, one sentence per line for players who just start with Diana
 */
@Serializable
internal data class PathStep(val title: String, val details: List<PathDetail> = emptyList())

@Serializable
internal data class GuidePath(val steps: List<PathStep>, val goal: String)

/**
 * An enchant the guide wants on the item of a slot.
 *
 * @property id the enchant as Hypixel stores it in the `enchantments` of the item
 * @property level the level the guide wants. Null when any level is fine
 * @property buy what to search on the bazaar for it like "Fateful Stinger" when the level comes from an item. The
 * enchant name when null
 */
@Serializable
internal data class GuideEnchant(
    val id: String,
    val name: String,
    val level: Int? = null,
    val ultimate: Boolean = false,
    val buy: String? = null
)

/**
 * The pet a pet slot wants.
 *
 * @property heldItem part of the id of the held item. "HEPHAESTUS" matches both the relic and the remedies
 */
@Serializable
internal data class GuidePet(val type: String, val tier: String, val heldItem: String)

/**
 * One slot of the Loadout tab.
 *
 * @property ids the Skyblock ids that count as having it. The first one is the one the guide means
 * @property icon the key in guide/items.json that is drawn when the player does not have it
 * @property badge a second small icon in the corner of the slot like the held item of a pet
 * @property price the Skyblock id that is priced when missing. The first id when null
 * @property buy what to search on the bazaar or the auction house when the slot name is not the item name
 * @property loreMagicFind the lore of the owned item says how much Magic Find it gives. Shown instead of the first gain
 * @property reforge the reforge the item should have like "Ancient". Several split by "|" when any of them is fine.
 * Null when any reforge is fine
 * @property reforgeHint how to pick between the reforges
 * @property recomb true when the item should be recombobulated
 * @property scroll the power scroll id the item should have like "SAPPHIRE_POWER_SCROLL"
 * @property fragged the Skyblock id of the fragged item like "STARRED_DAEDALUS_AXE". The item should be that one
 * @property fraggedHint what the fragged item adds, shown on hover
 * @property enchantsNote shown under the enchants like when they are not every enchant the item can have
 */
@Serializable
internal data class GuideSlot(
    val key: String,
    val group: String,
    val type: String,
    val name: String,
    val rarity: String,
    val ids: List<String> = emptyList(),
    val pet: GuidePet? = null,
    val icon: String,
    val badge: String? = null,
    val price: String? = null,
    val buy: String? = null,
    val loreMagicFind: Boolean = false,
    val gains: List<String> = emptyList(),
    val why: String? = null,
    val enchants: List<GuideEnchant> = emptyList(),
    val enchantsNote: String? = null,
    val fragged: String? = null,
    val fraggedHint: String? = null,
    val reforge: String? = null,
    val reforgeHint: String? = null,
    val recomb: Boolean = false,
    val scroll: String? = null
) {
    val priceId: String? get() = price ?: ids.firstOrNull()
}

@Serializable
internal data class TrackingScenario(val name: String, val value: String, val info: String? = null)

/**
 * The Tracking part of the guide. Its sources have the same fields as the Magic Find sources, [MfSource.mf] holds the
 * guide value as text.
 *
 * @property max the Tracking the guide reaches without the sources that only count some of the time
 */
@Serializable
internal data class GuideTracking(val max: Double, val sources: List<MfSource>, val scenarios: List<TrackingScenario>)

/**
 * How a guide pet rule is found in the Autopet menu. Every text only has to be part of the line in the menu.
 *
 * @property condition part of the line under "When:"
 * @property except part of the line under "Except if:" or null when the rule needs none
 */
@Serializable
internal data class RuleMatch(val condition: String, val pet: String, val heldItem: String? = null, val except: String? = null)

/**
 * A pet rule of the guide.
 *
 * @property unless the exception of the rule shown in a small line under the trigger
 * @property icon the key in guide/items.json of the pet
 * @property badge the key in guide/items.json of the held item
 */
@Serializable
internal data class PetRule(
    val `when`: String,
    val unless: String? = null,
    val pet: String,
    val rarity: String,
    val why: String? = null,
    val icon: String? = null,
    val badge: String? = null,
    val match: RuleMatch? = null
)

@Serializable
internal data class PetRuleGroup(val title: String, val hint: String? = null, val rules: List<PetRule>)

@Serializable
internal data class GuideLink(val label: String, val url: String)

/**
 * An SBO setting the text of a guide part talks about. A click opens the settings on it.
 *
 * @property id the id of the setting like "chainEndTitleDistance"
 */
@Serializable
internal data class GuideSettingLink(val label: String, val id: String)

/** A paragraph of the Technique tab with an optional heading bullet list video link and setting links. */
@Serializable
internal data class TechniquePart(
    val heading: String? = null,
    val text: String? = null,
    val bullets: List<String> = emptyList(),
    val link: GuideLink? = null,
    val settings: List<GuideSettingLink> = emptyList()
)

@Serializable
internal data class TechniqueSection(val title: String, val parts: List<TechniquePart>)

/**
 * A Magic Find source of the guide. It is checked in one of four ways: by its name in the /stats Magic Find pages
 * ([stats]) or by a Loadout slot ([slot]) or by an enchant on the item of a slot ([enchant]) or by an event task in
 * /sblevel ([task]).
 *
 * @property mf the guide value as text like "9 to 10"
 * @property value the guide value as number for sorting and coins per Magic Find
 * @property full the value of the source when it is maxed. A source the player has below it shows as partial like
 * a Pet Score of 11 out of 13. Null when any value counts as done
 * @property stats part of the source name in the /stats pages like "Magic Find · Attribute". Several names are split
 * by "|". With [exact] the whole name has to match. Sources without it and without a slot can not be checked
 * @property task part of an event task in /sblevel like "Diana's Favor". A perk with levels counts its part of [value]
 * @property scope the mob type the source only counts against like "Mythological" or "Elusive". Such a source is not in
 * the /stats total. It is added per mob in the Magic Find per mob part
 * @property item a Skyblock id. The source is there when the player has that item anywhere. It is read from the
 * profile with the accessory bag unless /stats was read later
 * @property price the Skyblock id that is priced when the source is missing
 * @property fixedPrice coins for a source that is not on the bazaar or the auction house like Divine Gift from Shen
 * @property priceNote where [fixedPrice] comes from, shown on hover
 * @property obtain a short word for how to get a source that has no price like "Brew" or "Carnival"
 * @property profileFirst the [api] value counts even when /stats was read later, because /stats shows only part of it
 * @property api the ids of the backend tracking sources like "goldenFleece" split by "|". Their values add up
 * @property pet a pet type like "GRIFFIN". The source is there when the player has it at [petTier] or higher
 * @property petHeld part of a held item id like "FOUR_EYED_FISH". The source is there when any pet holds it
 * @property skill a skill like "combat". With [skillLevel] the source is there from that level, read from the profile
 * @property maxLevel the highest level of a [task] perk. With it the perk level also comes from the SBO profile
 * @property attribute the key of a guide attribute like "cinderbat". Its price is the coins to max that attribute
 * @property buy what to search on the bazaar or the auction house when the name of the source is not the item name
 * @property grind the source is earned by playing and not bought
 * @property sometimes the source only counts some of the time and is left out of the total
 * @property from where a sometimes source comes from like "Mayor". Shown in place of "Guide" when it can not be read
 */
@Serializable
internal data class MfSource(
    val name: String,
    val group: String,
    val mf: String,
    val value: Double,
    val full: Double? = null,
    val stats: String? = null,
    val exact: Boolean = false,
    val slot: String? = null,
    val enchant: String? = null,
    val level: Int? = null,
    val task: String? = null,
    val scope: String? = null,
    val item: String? = null,
    val price: String? = null,
    val fixedPrice: Long? = null,
    val priceNote: String? = null,
    val obtain: String? = null,
    val from: String? = null,
    val buy: String? = null,
    val attribute: String? = null,
    val api: String? = null,
    val profileFirst: Boolean = false,
    val skill: String? = null,
    val pet: String? = null,
    val petTier: String? = null,
    val petHeld: String? = null,
    val skillLevel: Int? = null,
    val maxLevel: Int? = null,
    val grind: Boolean = false,
    val sometimes: Boolean = false
)

/** @property max the Magic Find the guide reaches in the menu outside Aatrox with a Looting VII weapon */
@Serializable
internal data class GuideMagicFind(val max: Double, val sources: List<MfSource>)

/**
 * An attribute the guide wants. It is leveled with shards of one Hunting shard.
 *
 * @property key the shard name as the backend sends it in `dianaAttributes` like "king_minos"
 * @property name the shard name like "King Minos"
 * @property attribute the attribute name in the Attribute Menu like "King of Greed"
 * @property priority "must" or "should" or "can"
 * @property rarity the rarity of the shard in lower case. It sets how many shards a level takes
 * @property bazaar the bazaar id of the shard for the price. Null for shards that are not on the bazaar
 * @property magicFindAgainst the mob type the attribute gives Magic Find against like "Mythological"
 * @property magicFindPerLevel the Magic Find per level against [magicFindAgainst]
 */
@Serializable
internal data class GuideAttribute(
    val key: String,
    val name: String,
    val attribute: String,
    val effect: String,
    val priority: String,
    val rarity: String,
    val bazaar: String? = null,
    val magicFindAgainst: String? = null,
    val magicFindPerLevel: Double = 0.0
)

/** A group of the attribute list of the guide like "Tracking". The note says what does not exist in the game. */
@Serializable
internal data class GuideAttributeGroup(val title: String, val note: String? = null, val list: List<GuideAttribute>)

/**
 * A Diana mob of the Mythological Creatures Bestiary.
 *
 * @property key the mob as the backend sends it in `dianaBestiary` like "minos_hunter"
 * @property name the mob name in the Bestiary menu
 * @property types the mob types like "Mythological" and "Elusive"
 * @property maxTier the highest Bestiary tier. Every tier gives [magicFindPerTier]
 */
@Serializable
internal data class GuideBestiaryMob(
    val key: String,
    val name: String,
    val types: List<String>,
    val maxTier: Int = 20,
    val magicFindPerTier: Double = 3.0
)

@Serializable
internal data class DianaGuide(
    val credit: GuideCredit,
    val path: GuidePath,
    val slots: List<GuideSlot>,
    val magicFind: GuideMagicFind,
    val attributes: List<GuideAttributeGroup> = emptyList(),
    val bestiary: List<GuideBestiaryMob> = emptyList(),
    val tracking: GuideTracking,
    val petRules: List<PetRuleGroup>,
    val technique: List<TechniqueSection>
)

/** How an icon from guide/items.json looks. Same as assets/sbo/ui/stats/items.json plus the color of leather armor. */
@Serializable
internal data class GuideItemLook(
    val item: String,
    val model: String? = null,
    val texture: String? = null,
    val color: Int? = null,
    val glint: Boolean = false
)

/**
 * The guide content and the item icons. The SBO backend serves them from its `guide` folder (GET /guide) so texts and
 * steps can change without a new mod. The last copy from the backend is kept in .sbo/guide-data.json for the next
 * start. Without it the copy in assets/sbo/guide is used. A copy this mod can not read is skipped and the one in use stays.
 * The dev client only uses the copy in assets/sbo/guide so a change there shows at once.
 *
 * The advice lives in the JSON and not in code. A guide update is a data change. The icons come from the Hypixel item
 * list (api.hypixel.net/v2/resources/skyblock/items). The `hypixel_skyblock:item/...` models only show with the Hypixel
 * resource pack. Without it the plain item is drawn.
 */
internal object GuideData {
    private const val CHECK_EVERY_MS = 30 * 60 * 1000L
    private const val STORE_KEY = "data"
    private val DEV = FabricLoader.getInstance().isDevelopmentEnvironment
    private val store = LocalStore("guide-data.json")

    /**
     * One full set of guide data.
     *
     * @property version the backend version. Null for the bundled copy
     */
    private class Loaded(val guide: DianaGuide, val looks: Map<String, GuideItemLook>, val version: String?)

    @Volatile
    private var loaded: Loaded? = null

    @Volatile
    private var checkedAt = 0L

    @Volatile
    private var fetching = false

    val guide: DianaGuide get() = current().guide

    private val looks: Map<String, GuideItemLook> get() = current().looks

    private val built = HashMap<String, BuiltItem>()

    /** The icon of an item the player may not own. Null without a world or for an unknown key. */
    fun icon(key: String): ItemStack? {
        built[key]?.let { return it.stack() }
        val look = looks[key] ?: return null
        val item = DisplayItemStacks.icon(look.item, look.texture, look.model, look.glint, look.color) ?: return null
        built[key] = item
        return item.stack()
    }

    /**
     * Asks the backend for a newer guide. Runs on start and when the guide opens, at most every few minutes unless
     * [force]. An unchanged guide only costs the version.
     */
    fun fetch(force: Boolean = false) {
        if (DEV) return
        val now = TimeUtil.currentTimeMillis()
        if (fetching || !force && now - checkedAt < CHECK_EVERY_MS) return
        fetching = true
        checkedAt = now
        SboApi.guide(current().version)
            .toJsonObject { body ->
                fetching = false
                if (body["Success"]?.jsonPrimitive?.booleanOrNull != true) return@toJsonObject
                if (body["unchanged"]?.jsonPrimitive?.booleanOrNull == true) return@toJsonObject
                val next = parse(body) ?: return@toJsonObject
                loaded = next
                mc.execute { built.clear() }
                runCatching { store[STORE_KEY] = body.toString() }
                    .onFailure { SBOKotlin.logger.warn("[SBO] Could not save the Diana guide data", it) }
                SBOKotlin.logger.info("[SBO] Diana guide data ${next.version} loaded from the backend")
            }
            .error {
                fetching = false
                SBOKotlin.logger.debug("[SBO] Diana guide data not loaded: ${it.message}")
            }
    }

    private fun current(): Loaded = loaded ?: synchronized(this) {
        loaded ?: ((if (DEV) null else saved()) ?: bundled()).also { loaded = it }
    }

    /** The last copy from the backend. */
    private fun saved(): Loaded? {
        val text = runCatching { store[STORE_KEY] }.getOrNull() ?: return null
        val body = runCatching { PartyFinderApi.json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
        return parse(body)
    }

    private fun bundled(): Loaded {
        val looks = runCatching { read<Map<String, GuideItemLook>>("/assets/sbo/guide/items.json") }
            .onFailure { SBOKotlin.logger.warn("[SBO] Could not read the Diana guide icons", it) }
            .getOrDefault(emptyMap())
        return Loaded(read("/assets/sbo/guide/diana.json"), looks, null)
    }

    /** The guide from an answer of GET /guide. Null when this mod can not read it. */
    private fun parse(body: JsonObject): Loaded? = runCatching {
        val guide = PartyFinderApi.json.decodeFromJsonElement<DianaGuide>(body["diana"]!!)
        val looks = PartyFinderApi.json.decodeFromJsonElement<Map<String, GuideItemLook>>(body["items"]!!)
        Loaded(guide, looks, body["version"]?.jsonPrimitive?.content)
    }.onFailure { SBOKotlin.logger.warn("[SBO] Could not read the Diana guide data from the backend", it) }.getOrNull()

    private inline fun <reified T> read(path: String): T {
        val text = GuideData::class.java.getResourceAsStream(path)!!.use { it.readBytes().decodeToString() }
        return PartyFinderApi.json.decodeFromString<T>(text)
    }
}
