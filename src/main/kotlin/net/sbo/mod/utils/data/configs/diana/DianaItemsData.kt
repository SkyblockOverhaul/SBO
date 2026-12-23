package net.sbo.mod.utils.data.configs.diana

import com.google.gson.annotations.SerializedName
import kotlin.reflect.full.memberProperties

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
) {
    /** The CoA tracker's playtime, the Diana playtime for data from before it had its own (COA_TIME -1). */
    var coaTime: Long
        get() = if (COA_TIME < 0) TIME else COA_TIME
        set(value) { COA_TIME = value }
}

internal val ITEM_PROPERTIES by lazy {
    DianaItemsData::class.memberProperties.associateBy { it.name }
}
