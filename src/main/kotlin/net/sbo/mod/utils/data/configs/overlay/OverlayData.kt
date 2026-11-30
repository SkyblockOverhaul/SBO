package net.sbo.mod.utils.data.configs.overlay

import net.sbo.mod.utils.data.DataManager

@Suppress("ConstructorPropertyCouldBeVal") // Gson needs writable fields when it reloads the saved overlay data.
data class OverlayData(
    var overlays: MutableMap<String, OverlayValues> = mutableMapOf()
) {
    fun save() = DataManager.save(DataManager::overlayData)
}
