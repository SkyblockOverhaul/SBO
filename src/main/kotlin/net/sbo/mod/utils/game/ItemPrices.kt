package net.sbo.mod.utils.game

import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong
import net.sbo.mod.SBO
import net.sbo.mod.overlays.ArchfiendTracker
import net.sbo.mod.overlays.DianaLoot
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.utils.data.AhItemsAllResponse
import net.sbo.mod.utils.data.HypixelBazaarResponse
import net.sbo.mod.utils.data.HypixelItem
import net.sbo.mod.utils.data.HypixelItemsResponse
import net.sbo.mod.utils.data.configs.npcSellValueMap
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.TickScheduler.sleep
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.WorldChangeEvent
import net.sbo.mod.utils.http.Http
import net.sbo.mod.utils.http.SboApi
import net.sbo.mod.utils.math.NumberUtil.formatNumber
import net.sbo.mod.utils.events.annotations.SboModule

/** Item prices from the bazaar, the auction house and NPCs. */
@SboModule
object ItemPrices {
    @Volatile private var priceDataAh: Map<String, Long> = emptyMap()
    // /ahItems/all allows one request per 30 minutes, so a failed load waits a bit before it tries again
    private val AH_RETRY_NANOS = TimeUnit.MINUTES.toNanos(5)
    private var lastAhFetchNanos: Long? = null
    @Volatile private var priceDataBazaar: HypixelBazaarResponse? = null

    /** Item ids by their plain name in lower case, from Hypixel's item list, see [mapIdsByName]. */
    @Volatile private var idsByName: Map<String, String> = emptyMap()
    /** Item rarities by id, like LEGENDARY. */
    @Volatile private var tiersById: Map<String, String> = emptyMap()
    private var lastItemsFetchNanos: Long? = null

    fun init() {
        Register.onTick(20 * 60 * 5) {
            updateBazaarPrices()
        }

        Register.onTick(20 * 60 * 30) {
            updateAhPrices()
        }

        // Workaround to not timeout on the first requests since there is a lot of work being done that steals CPU time from our HTTP threads during game startup. Wait after at least 1 second of virtual thread carrier threads being available, and runAsync's ForkJoinPool task queue to become empty to be able to run our task.
        sleep(1000) {
            CompletableFuture.runAsync {
                updateItemPriceInfo()
            }
        }
    }

    // AH prices load once at startup and then every 30 minutes, so a failed first load is retried on the next join
    @SboEvent
    fun onWorldChange(event: WorldChangeEvent) {
        val lastFetch = lastAhFetchNanos
        if (priceDataAh.isEmpty() && (lastFetch == null || System.nanoTime() - lastFetch > AH_RETRY_NANOS)) updateAhPrices()
        val lastItems = lastItemsFetchNanos
        if (idsByName.isEmpty() && (lastItems == null || System.nanoTime() - lastItems > AH_RETRY_NANOS)) updateItemNames()
    }

    private fun updateItemPriceInfo() {
        updateBazaarPrices()
        updateAhPrices()
        updateItemNames()
    }

    private fun updateBazaarPrices() {
        Http.sendGetRequest("https://api.hypixel.net/skyblock/bazaar?product")
            .toJson<HypixelBazaarResponse>(true) {
                priceDataBazaar = it
                DianaLoot.updateLines()
            }.error { error ->
                SBO.logger.error("Unexpected error while fetching Bazaar item prices", error)
            }
    }

    /** The average lowest BIN of the last 5 hours of every AH item, from /ahItems/all with the SBO key. */
    private fun updateAhPrices() {
        lastAhFetchNanos = System.nanoTime()
        SboApi.ahItemsAll()
            .toJson<AhItemsAllResponse>(true) { json ->
                priceDataAh = json.items.mapValues { it.value.price.roundToLong() }
                DianaLoot.updateLines()
                ArchfiendTracker.updateLines()
            }.error { error ->
                SBO.logger.error("Unexpected error while fetching AH item prices from /ahItems/all, using /ahItems", error)
                updateLegacyAhPrices()
            }
    }

    /** The old list without a key, only the Diana items. For when there is no SBO key or /ahItems/all fails. */
    private fun updateLegacyAhPrices() {
        SboApi.ahItems()
            .toJson<List<Map<String, Map<String, Long>>>>(true) { json ->
                if (priceDataAh.isNotEmpty()) return@toJson
                priceDataAh = json.asSequence().flatMap { it.entries }.associate { it.key to it.value["price"]!! }
                DianaLoot.updateLines()
                ArchfiendTracker.updateLines()
            }.error { error ->
                SBO.logger.error("Unexpected error while fetching AH item prices", error)
            }
    }

    /** Hypixel's item list, so a drop can be priced by the name in its chat message. Items rarely change, so once per start. */
    private fun updateItemNames() {
        lastItemsFetchNanos = System.nanoTime()
        Http.sendGetRequest("https://api.hypixel.net/v2/resources/skyblock/items")
            .toJson<HypixelItemsResponse>(true) { json ->
                val tiers = HashMap<String, String>(json.items.size * 2)
                json.items.forEach { item -> item.tier?.let { tiers[item.id] = it } }
                idsByName = mapIdsByName(json.items)
                tiersById = tiers
                ArchfiendTracker.updateLines()
            }.error { error ->
                SBO.logger.error("Unexpected error while fetching the SkyBlock item list", error)
            }
    }

    /** Some names are shared. Drops are never starred, so the normal item wins over its STARRED_ one, otherwise the first. */
    internal fun mapIdsByName(items: List<HypixelItem>): Map<String, String> {
        val names = HashMap<String, String>(items.size * 2)
        items.sortedBy { it.id.startsWith("STARRED_") }.forEach { names.putIfAbsent(normalizeName(it.name), it.id) }
        return names
    }

    private val formatting = Regex("§.")

    private fun normalizeName(name: String) = name.replace(formatting, "").trim().lowercase()

    /** The id of an item by its name as SkyBlock shows it, like "Enchanted Gold Ingot". Null while unknown or not loaded. */
    fun idByName(name: String): String? = idsByName[normalizeName(name)]

    /** The rarity of an item, like LEGENDARY. Null while unknown or not loaded. */
    fun tier(id: String): String? = tiersById[id]

    /** Whether the bazaar has [id] under exactly that id. */
    fun bazaarHas(id: String): Boolean = priceDataBazaar?.products?.containsKey(id) == true

    /** Whether the AH price list has [id]. */
    fun ahHas(id: String): Boolean = priceDataAh.containsKey(id)

    /** Whether the item is sold on the bazaar. Looting 7 is, under its new id. False before the bazaar was loaded. */
    fun onBazaar(sbId: String): Boolean {
        val products = priceDataBazaar?.products ?: return false
        return sbId == "LOOTING_7" || products.containsKey(sbId)
    }

    /**
     * The id the API lists a shard or dye under. That is SHARD_X or DYE_X for nearly all, but some items keep the word
     * at the end, like PRISMARINE_SHARD and TENTACLE_DYE.
     */
    internal fun shardOrDyeId(sbId: String, apiIds: Set<String>): String {
        if (sbId in apiIds) return sbId
        val kind = sbId.substringAfterLast('_')   // "SHARD"
        val id = "${kind}_${sbId.substringBeforeLast('_')}"   // "SHARD_WITHER"
        if (id in apiIds) return id
        // The API splits some names into other words than the game: "Cinderbat Shard" is SHARD_CINDER_BAT
        val joined = id.replace("_", "")
        return apiIds.firstOrNull { it.startsWith("${kind}_") && it.replace("_", "") == joined } ?: id
    }

    fun getItemPrice(sbId: String, amount: Int = 1): Long {
        val id = when {
            sbId == "CHIMERA" -> "ENCHANTMENT_ULTIMATE_CHIMERA_1"
            sbId == "LOOTING_7" -> "ENCHANTMENT_LOOTING_7"
            // Shards are on the bazaar, dyes on the AH
            sbId.endsWith("_SHARD") -> shardOrDyeId(sbId, priceDataBazaar?.products?.keys.orEmpty())
            sbId.endsWith("_DYE") -> shardOrDyeId(sbId, priceDataAh.keys)
            else -> sbId
        }

        val products = priceDataBazaar?.products
        // Hypixel moved Looting 7 to ENCHANTMENT_LOOTING_NEW_7, the old id is a leftover without orders.
        // Kept as fallback in case they rename the new one back.
        val bzProduct = if (sbId == "LOOTING_7") {
            listOf("ENCHANTMENT_LOOTING_NEW_7", id).mapNotNull { products?.get(it) }
                .firstOrNull { it.quick_status.buyPrice > 0 || it.quick_status.sellPrice > 0 }
        } else {
            products?.get(id)
        }
        val bazaarPrice = if (Trackers.bazaarSettingDiana == Trackers.BazaarPrice.INSTASELL) {
            bzProduct?.quick_status?.sellPrice ?: 0.0
        } else {
            bzProduct?.quick_status?.buyPrice ?: 0.0
        }

        // Looting 7 is bazaar only, its /ahItems entry is just for older mod versions and would override the bazaar setting
        val ahPrice = if (sbId == "LOOTING_7") 0.0 else priceDataAh[id]?.toDouble() ?: 0.0
        val npcPrice = npcSellValueMap[id]?.toDouble() ?: 0.0

        val preferNpc =
            Trackers.npcOnlyPrices || Trackers.priceSource == Trackers.PriceSource.NPC_ITEMS && (sbId == "CRETAN_URN" || sbId == "DWARF_TURTLE_SHELMET" || sbId == "ANTIQUE_REMEDIES" || sbId == "WASHED_UP_SOUVENIR" || sbId == "CROCHET_TIGER_PLUSHIE" || sbId == "HILT_OF_REVELATIONS")
        val bestMarketPrice = kotlin.math.max(bazaarPrice, ahPrice)
        val bestUnitPrice = if (npcPrice > bestMarketPrice || preferNpc) npcPrice else bestMarketPrice

        return (bestUnitPrice * amount).roundToLong()
    }

    fun getItemPriceFormatted(sbId: String, amount: Int = 1): String {
        val price = getItemPrice(sbId, amount)
        return formatNumber(price)
    }
}
