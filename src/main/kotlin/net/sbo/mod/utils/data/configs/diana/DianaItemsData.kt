package net.sbo.mod.utils.data.configs.diana

import com.google.gson.annotations.SerializedName
import kotlin.reflect.full.memberProperties

internal const val ARCHFIEND_DOUBLED_KEY = "Archfiend Doubled"
internal const val ARCHFIEND_DELETED_KEY = "Archfiend Deleted"
internal const val ARCHFIEND_GAINED_KEY = "Archfiend Gained Coins"
internal const val ARCHFIEND_LOST_KEY = "Archfiend Lost Coins"
internal const val ARCHFIEND_DOUBLED_ITEMS_KEY = "Archfiend Doubled Items"
internal const val ARCHFIEND_DELETED_ITEMS_KEY = "Archfiend Deleted Items"
internal const val ARCHFIEND_GAINED_ITEMS_KEY = "Archfiend Gained Coins Per Item"
internal const val ARCHFIEND_LOST_ITEMS_KEY = "Archfiend Lost Coins Per Item"
internal const val ARCHFIEND_DOUBLED_UNPRICED_KEY = "Archfiend Doubled Without Price"
internal const val ARCHFIEND_DELETED_UNPRICED_KEY = "Archfiend Deleted Without Price"

@Suppress("PropertyName")
data class DianaItemsData(
    @SerializedName("coins") var COINS: Long = 0,
    @SerializedName("Griffin Feather") var GRIFFIN_FEATHER: Int = 0,
    @SerializedName("Mythos Fragment") var MYTHOS_FRAGMENT: Int = 0,
    @SerializedName("Crown of Greed") var CROWN_OF_GREED: Int = 0,
    @SerializedName("Washed-up Souvenir") var WASHED_UP_SOUVENIR: Int = 0,
    @SerializedName("Shimmering Wool") var SHIMMERING_WOOL: Int = 0,
    @SerializedName("Shimmering Wool Ls") var SHIMMERING_WOOL_LS: Int = 0,
    @SerializedName("Manti-core") var MANTI_CORE: Int = 0,
    @SerializedName("Manti-core Ls") var MANTI_CORE_LS: Int = 0,
    @SerializedName("Chimera") var CHIMERA: Int = 0,
    @SerializedName("ChimeraLs") var CHIMERA_LS: Int = 0,
    @SerializedName("Brain Food") var BRAIN_FOOD: Int = 0,
    @SerializedName("Brain Food LS") var BRAIN_FOOD_LS: Int = 0,
    @SerializedName("Looting 7") var LOOTING_7: Int = 0,
    @SerializedName("Looting 7 LS") var LOOTING_7_LS: Int = 0,
    @SerializedName("Fateful Stinger") var FATEFUL_STINGER: Int = 0,
    @SerializedName("Fateful Stinger Ls") var FATEFUL_STINGER_LS: Int = 0,
    @SerializedName("Braided Griffin Feather") var BRAIDED_GRIFFIN_FEATHER: Int = 0,
    @SerializedName("Daedalus Stick") var DAEDALUS_STICK: Int = 0,
    @SerializedName("CRETAN_URN") var CRETAN_URN: Int = 0,
    @SerializedName("DWARF_TURTLE_SHELMET") var DWARF_TURTLE_SHELMET: Int = 0,
    @SerializedName("ANTIQUE_REMEDIES") var ANTIQUE_REMEDIES: Int = 0,
    @SerializedName("CROCHET_TIGER_PLUSHIE") var CROCHET_TIGER_PLUSHIE: Int = 0,
    @SerializedName("ENCHANTED_ANCIENT_CLAW") var ENCHANTED_ANCIENT_CLAW: Int = 0,
    @SerializedName("ANCIENT_CLAW") var ANCIENT_CLAW: Int = 0,
    @SerializedName("MINOS_RELIC") var MINOS_RELIC: Int = 0,
    @SerializedName("ENCHANTED_GOLD") var ENCHANTED_GOLD: Int = 0,
    @SerializedName("Hilt of Revelations") var HILT_OF_REVELATIONS: Int = 0,
    @SerializedName("Total Burrows") var TOTAL_BURROWS: Int = 0,
    @SerializedName("scavengerCoins") var SCAVENGER_COINS: Long  = 0,
    @SerializedName("fishCoins") var FISH_COINS: Long  = 0,
    @SerializedName("time") var TIME: Long = 0,
    @SerializedName("KING_MINOS_SHARD") var KING_MINOS_SHARD: Int = 0,
    @SerializedName("SPHINX_SHARD") var SPHINX_SHARD: Int = 0,
    @SerializedName("MINOTAUR_SHARD") var MINOTAUR_SHARD: Int = 0,
    @SerializedName("CRETAN_BULL_SHARD") var CRETAN_BULL_SHARD: Int = 0,
    @SerializedName("HARPY_SHARD") var HARPY_SHARD: Int = 0,
    @SerializedName("MINOS_HUNTER_SHARD") var MINOS_HUNTER_SHARD: Int = 0,
    @SerializedName("MYTHOLOGICAL_DYE") var MYTHOLOGICAL_DYE: Int = 0,
    @SerializedName("MYTH_THE_FISH") var MYTH_THE_FISH: Int = 0,
    @SerializedName("CoA Coins") var COA_COINS: Long = 0,
    @SerializedName("COA Start Coins") var CURRENT_COA_START_COINS: Long = -1,
    @SerializedName("CoA Time") var COA_TIME: Long = -1,
    @SerializedName("CoA Maxed") var COA_MAXED: Int = 0,
    @SerializedName("Shuriken") var FAKE_SHURIKEN: Int = 0,
    @SerializedName(ARCHFIEND_DOUBLED_KEY) var ARCHFIEND_DOUBLED: Int = 0,
    @SerializedName(ARCHFIEND_DELETED_KEY) var ARCHFIEND_DELETED: Int = 0,
    @SerializedName(ARCHFIEND_GAINED_KEY) var ARCHFIEND_GAINED: Long = 0,
    @SerializedName(ARCHFIEND_LOST_KEY) var ARCHFIEND_LOST: Long = 0,
    /** How often the Archfiend Helmet doubled and deleted each item, by the name in its message. */
    @SerializedName(ARCHFIEND_DOUBLED_ITEMS_KEY) var ARCHFIEND_DOUBLED_ITEMS: MutableMap<String, Int> = mutableMapOf(),
    @SerializedName(ARCHFIEND_DELETED_ITEMS_KEY) var ARCHFIEND_DELETED_ITEMS: MutableMap<String, Int> = mutableMapOf(),
    /** The coins that made and cost, by item. */
    @SerializedName(ARCHFIEND_GAINED_ITEMS_KEY) var ARCHFIEND_GAINED_ITEMS: MutableMap<String, Long> = mutableMapOf(),
    @SerializedName(ARCHFIEND_LOST_ITEMS_KEY) var ARCHFIEND_LOST_ITEMS: MutableMap<String, Long> = mutableMapOf(),
    /** How many of an item still have to be added to those coins, its price was not loaded yet when it dropped. */
    @SerializedName(ARCHFIEND_DOUBLED_UNPRICED_KEY) var ARCHFIEND_DOUBLED_UNPRICED: MutableMap<String, Int> = mutableMapOf(),
    @SerializedName(ARCHFIEND_DELETED_UNPRICED_KEY) var ARCHFIEND_DELETED_UNPRICED: MutableMap<String, Int> = mutableMapOf(),
) {
    /** The CoA tracker's playtime, the Diana playtime for data from before it had its own (COA_TIME -1). */
    var coaTime: Long
        get() = if (COA_TIME < 0) TIME else COA_TIME
        set(value) { COA_TIME = value }
}

internal val ITEM_COUNT_GETTERS: Map<String, (DianaItemsData) -> Int> = mapOf(
    "GRIFFIN_FEATHER" to { it.GRIFFIN_FEATHER }, "MYTHOS_FRAGMENT" to { it.MYTHOS_FRAGMENT },
    "CROWN_OF_GREED" to { it.CROWN_OF_GREED }, "WASHED_UP_SOUVENIR" to { it.WASHED_UP_SOUVENIR },
    "SHIMMERING_WOOL" to { it.SHIMMERING_WOOL }, "SHIMMERING_WOOL_LS" to { it.SHIMMERING_WOOL_LS },
    "MANTI_CORE" to { it.MANTI_CORE }, "MANTI_CORE_LS" to { it.MANTI_CORE_LS },
    "CHIMERA" to { it.CHIMERA }, "CHIMERA_LS" to { it.CHIMERA_LS },
    "BRAIN_FOOD" to { it.BRAIN_FOOD }, "BRAIN_FOOD_LS" to { it.BRAIN_FOOD_LS },
    "LOOTING_7" to { it.LOOTING_7 }, "LOOTING_7_LS" to { it.LOOTING_7_LS },
    "FATEFUL_STINGER" to { it.FATEFUL_STINGER }, "FATEFUL_STINGER_LS" to { it.FATEFUL_STINGER_LS },
    "BRAIDED_GRIFFIN_FEATHER" to { it.BRAIDED_GRIFFIN_FEATHER }, "DAEDALUS_STICK" to { it.DAEDALUS_STICK },
    "CRETAN_URN" to { it.CRETAN_URN }, "DWARF_TURTLE_SHELMET" to { it.DWARF_TURTLE_SHELMET },
    "ANTIQUE_REMEDIES" to { it.ANTIQUE_REMEDIES }, "CROCHET_TIGER_PLUSHIE" to { it.CROCHET_TIGER_PLUSHIE },
    "ENCHANTED_ANCIENT_CLAW" to { it.ENCHANTED_ANCIENT_CLAW }, "ANCIENT_CLAW" to { it.ANCIENT_CLAW },
    "MINOS_RELIC" to { it.MINOS_RELIC }, "ENCHANTED_GOLD" to { it.ENCHANTED_GOLD },
    "HILT_OF_REVELATIONS" to { it.HILT_OF_REVELATIONS }, "KING_MINOS_SHARD" to { it.KING_MINOS_SHARD },
    "SPHINX_SHARD" to { it.SPHINX_SHARD }, "MINOTAUR_SHARD" to { it.MINOTAUR_SHARD },
    "CRETAN_BULL_SHARD" to { it.CRETAN_BULL_SHARD }, "HARPY_SHARD" to { it.HARPY_SHARD },
	"MINOS_HUNTER_SHARD" to { it.MINOS_HUNTER_SHARD },
    "MYTHOLOGICAL_DYE" to { it.MYTHOLOGICAL_DYE }, "MYTH_THE_FISH" to { it.MYTH_THE_FISH },
    "FAKE_SHURIKEN" to { it.FAKE_SHURIKEN }, "TOTAL_BURROWS" to { it.TOTAL_BURROWS }
)

internal val ITEM_PROPERTIES by lazy {
    DianaItemsData::class.memberProperties.associateBy { it.name }
}
