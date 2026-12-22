package net.sbo.mod.settings

import com.google.gson.JsonObject
import net.sbo.mod.SBO
import net.sbo.mod.config.CodeSchema
import net.sbo.mod.config.Config
import net.sbo.mod.settings.categories.*
import net.sbo.mod.utils.data.DataManager

object Settings : Config("config") {
    override val name: String
        get() = "SBO ${SBO.version} for MC ${SBO.mcVersion}"
    override val description = "Diana and the SBO Party Finder for Hypixel Skyblock, plus trackers and QOL features."
    override val version: Int get() = SettingsMigration.VERSION
    override val codeSchema: CodeSchema get() = SettingsCodeSchema.CURRENT
    override val codeSchemas: Map<Int, CodeSchema> get() = SettingsCodeSchema.ALL

    init {
        registerCodeSchemas(codeSchemas)
        // Changes also go into the saved config that was saved or loaded last in the settings
        autosaveTo = { DataManager.sboData.configName }
        category(Burrows)
        category(Warps)
        category(RareMobs)
        category(Trackers)
        category(Drops)
        category(ChatSettings)
        category(Tools)
        category(Performance)
        category(General)
        category(Privacy)
        category(Keybinds)
        category(Themes)
        category(Debug)
        useMasterToggle(General::toggleEverythingOff)
    }

    // The Party Finder category moved into the party finder window, PartyFinderManager takes its old values over once
    var legacyPartyFinder: JsonObject? = null

    override fun upgrade(json: JsonObject) = SettingsMigration.migrate(json)

    override fun load(json: JsonObject) {
        SettingsMigration.migrate(json)
        super.load(json)
        legacyPartyFinder = (json.get("Party Finder") ?: json.get("PartyFinder")) as? JsonObject
    }
}
