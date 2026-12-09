@file:CommonCode

package net.sbo.mod.utils.data.configs.overlay

import net.sbo.mod.utils.events.annotations.CommonCode

@Suppress("ConstructorPropertyCouldBeVal") // Gson needs writable fields when it reloads the saved overlay data.
data class OverlayData(
    var overlays: MutableMap<String, OverlayValues> = mutableMapOf()
)
