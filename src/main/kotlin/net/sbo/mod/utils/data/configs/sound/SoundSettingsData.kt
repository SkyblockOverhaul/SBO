package net.sbo.mod.utils.data.configs.sound

import com.google.gson.annotations.SerializedName
import net.sbo.mod.utils.data.DataManager

// TODO: remove the voume typo compatibility from @SerializedName alternate once most people have upgraded to 0.7.2-beta.3 or higher, as the typo in source code still flags typo detection tools
data class SoundSettingsData(
    var lowInqHpSound: String = "",
    @SerializedName(value = "lowInqHpVolume", alternate = ["lowInqHpVoume"])
    var lowInqHpVolume: Float = 1.0f,
    var lowSphinxHpSound: String = "",
    @SerializedName(value = "lowSphinxHpVolume", alternate = ["lowSphinxHpVoume"])
    var lowSphinxHpVolume: Float = 1.0f,
    var lowKingHpSound: String = "",
    @SerializedName(value = "lowKingHpVolume", alternate = ["lowKingHpVoume"])
    var lowKingHpVolume: Float = 1.0f,
    var lowMantiHpSound: String = "",
    @SerializedName(value = "lowMantiHpVolume", alternate = ["lowMantiHpVoume"])
    var lowMantiHpVolume: Float = 1.0f,
    var inqSound: String = "",
    var inqVolume: Float = 1.0f,
    var sphinxSound: String = "",
    var sphinxVolume: Float = 1.0f,
    var kingSound: String = "",
    var kingVolume: Float = 1.0f,
    var mantiSound: String = "",
    var mantiVolume: Float = 1.0f,
    var cocoonSound: String = "",
    var cocoonVolume: Float = 1.0f,
    var burrowFoundSound: String = "",
    var burrowVolume: Float = 1.0f,
    var chimSound: String = "",
    var chimVolume: Float = 1.0f,
    var bfSound: String = "",
    var bfVolume: Float = 1.0f,
    var lootingSound: String = "",
    var lootingVolume: Float = 1.0f,
    var coreSound: String = "",
    var coreVolume: Float = 1.0f,
    var stingerSound: String = "",
    var stingerVolume: Float = 1.0f,
    var woolSound: String = "",
    var woolVolume: Float = 1.0f,
    var relicSound: String = "",
    var relicVolume: Float = 1.0f,
    var stickSound: String = "",
    var stickVolume: Float = 1.0f,
    var braidedFeatherSound: String = "",
    var braidedFeatherVolume: Float = 1.0f,
    var miscDropSound: String = "",
    var miscDropVolume: Float = 1.0f,
    var archfiendDoubleSound: String = "",
    var archfiendDoubleVolume: Float = 1.0f,
    var archfiendDeleteSound: String = "",
    var archfiendDeleteVolume: Float = 1.0f,
    var masterVolume: Float = 1.0f,
    // Master volume used to be in the config (Customization), SoundHandler copies it over once
    var masterVolumeMigrated: Boolean = false,
    var uiScale: Float? = null
) {
    fun save() = DataManager.save(DataManager::soundSettingsData)
}
