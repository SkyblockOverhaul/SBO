package net.sbo.mod.utils.game

import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong
import net.sbo.mod.SBO
import net.sbo.mod.diana.tracker.ArchfiendHelmet
import net.sbo.mod.overlays.DianaLoot
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.utils.OnDemandData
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
    /** The Diana items on the AH, from /ahItems. Every player loads them. */
    @Volatile private var priceDataAh: Map<String, Long> = emptyMap()
    private val AH_RETRY_NANOS = TimeUnit.MINUTES.toNanos(1)
    private var lastAhFetchNanos: Long? = null
    @Volatile private var priceDataBazaar: HypixelBazaarResponse? = null

    /** /ahItems/all allows one request per 30 minutes. */
    private val ALL_AH_REFRESH_NANOS = TimeUnit.MINUTES.toNanos(30)
    private val HELMET_RETRY_NANOS = TimeUnit.MINUTES.toNanos(5)
    private val HELMET_GRACE_NANOS = TimeUnit.MINUTES.toNanos(30)

    /**
     * The price of every AH item, only while the Archfiend Helmet needs it, see [ArchfiendHelmet.needsPrices]. Not with
     * NPC prices only, those come with the mod.
     */
    private val allAhPrices = OnDemandData(ALL_AH_REFRESH_NANOS, HELMET_RETRY_NANOS, HELMET_GRACE_NANOS, ::loadAllAhPrices)
    /** Hypixel's item list, only while the Archfiend Helmet needs it. Also with NPC prices only, for the ids and colors. */
    private val itemList = OnDemandData(null, HELMET_RETRY_NANOS, HELMET_GRACE_NANOS, ::loadItemList)

    /** @property idsByName item ids by their plain name in lower case, see [mapIdsByName]
     *  @property tiersById item rarities by id, like LEGENDARY */
    private class ItemList(val idsByName: Map<String, String>, val tiersById: Map<String, String>)

    fun init() {
        Register.onTick(20 * 60 * 5) {
            updateBazaarPrices()
        }

        Register.onTick(20 * 60 * 30) {
            updateAhPrices()
        }

        Register.onTick(20) {
            val needed = ArchfiendHelmet.needsPrices()
            allAhPrices.update(needed && !Trackers.npcOnlyPrices)
            itemList.update(needed)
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
    }

    private fun updateItemPriceInfo() {
        updateBazaarPrices()
        updateAhPrices()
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

    private fun updateAhPrices() {
        lastAhFetchNanos = System.nanoTime()
        SboApi.ahItems()
            .toJson<List<Map<String, Map<String, Long>>>>(true) { json ->
                priceDataAh = json.asSequence().flatMap { it.entries }.associate { it.key to it.value["price"]!! }
                DianaLoot.updateLines()
            }.error { error ->
                SBO.logger.error("Unexpected error while fetching AH item prices", error)
            }
    }

    /**
     * The average lowest BIN of the last 5 hours of every AH item, with the SBO key. An answer without an update time
     * comes before the server loaded the prices. It counts as failed, so the next try comes after the retry time and
     * not after 30 minutes. The server allows one load per 30 minutes (HTTP 429) and answers HTTP 503 while it has no
     * prices yet. Neither is an error.
     */
    private fun loadAllAhPrices(onLoaded: (Map<String, Long>) -> Unit) {
        SboApi.ahItemsAll()
            .toJson<AhItemsAllResponse>(true) { json ->
                if (json.updatedAt <= 0L) SBO.logger.info("The SBO server has no AH prices yet, trying again later")
                else onLoaded(json.items.mapValues { it.value.price.roundToLong() })
            }.error { error ->
                if (isTryLater(error)) SBO.logger.info("The prices of all AH items can not be loaded right now, trying again later: ${error.message}")
                else SBO.logger.error("Unexpected error while fetching the prices of all AH items", error)
            }
    }

    private fun isTryLater(error: Exception): Boolean =
        error.message.orEmpty().let { message -> listOf(429, 503).any { "(HTTP $it)" in message || "code: $it" in message } }

    /** So a drop can be priced by the name in its chat message. */
    private fun loadItemList(onLoaded: (ItemList) -> Unit) {
        Http.sendGetRequest("https://api.hypixel.net/v2/resources/skyblock/items")
            .toJson<HypixelItemsResponse>(true) { json ->
                val tiers = HashMap<String, String>(json.items.size * 2)
                json.items.forEach { item -> item.tier?.let { tiers[item.id] = it } }
                onLoaded(ItemList(mapIdsByName(json.items), tiers))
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
    fun idByName(name: String): String? = itemList.value?.idsByName?.get(normalizeName(name))

    /** The rarity of an item, like LEGENDARY. Null while unknown or not loaded. */
    fun tier(id: String): String? = itemList.value?.tiersById?.get(id)

    /** Whether the bazaar has [id] under exactly that id. */
    fun bazaarHas(id: String): Boolean = priceDataBazaar?.products?.containsKey(id) == true

    /** Whether the item is sold on the bazaar. Looting 7 is, under its new id. False before the bazaar was loaded. */
    fun onBazaar(sbId: String): Boolean {
        val products = priceDataBazaar?.products ?: return false
        return sbId == "LOOTING_7" || products.containsKey(sbId)
    }

    /**
     * The id the API lists a shard or dye under. That is SHARD_X or DYE_X for nearly all, but some items keep the word
     * at the end, like PRISMARINE_SHARD and TENTACLE_DYE. And the API splits some names into other words than the game:
     * "Cinderbat Shard" is SHARD_CINDER_BAT.
     */
    internal fun shardOrDyeId(sbId: String, apiIds: Set<String>): String {
        if (sbId in apiIds) return sbId
        val kind = sbId.substringAfterLast('_')
        val id = "${kind}_${sbId.substringBeforeLast('_')}"
        if (id in apiIds) return id
        val joined = id.replace("_", "")
        return apiIds.firstOrNull { it.startsWith("${kind}_") && it.replace("_", "") == joined } ?: id
    }

    /** The id the bazaar has an item under. Shards are there, dyes are on the AH. */
    private fun bazaarId(sbId: String): String = when {
        sbId == "CHIMERA" -> "ENCHANTMENT_ULTIMATE_CHIMERA_1"
        sbId == "LOOTING_7" -> "ENCHANTMENT_LOOTING_7"
        sbId.endsWith("_SHARD") -> shardOrDyeId(sbId, priceDataBazaar?.products?.keys.orEmpty())
        else -> sbId
    }

    /** The AH price of an item: the Diana list first, the list of all items is only there for the Archfiend Helmet. */
    private fun ahPrice(sbId: String): Long? {
        fun of(prices: Map<String, Long>) = prices[if (sbId.endsWith("_DYE")) shardOrDyeId(sbId, prices.keys) else bazaarId(sbId)]
        return of(priceDataAh) ?: allAhPrices.value?.let(::of)
    }

    fun getItemPrice(sbId: String, amount: Int = 1): Long {
        val id = bazaarId(sbId)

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
        val ahPrice = if (sbId == "LOOTING_7") 0.0 else ahPrice(sbId)?.toDouble() ?: 0.0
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
