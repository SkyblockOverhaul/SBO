package net.sbo.mod.compat.oneconfig

import net.sbo.mod.SBO
import net.sbo.mod.settings.categories.General
import org.polyfrost.oneconfig.api.toggle.v1.ModToggle

class SBOToggle : ModToggle {
    override fun isEnabled(): Boolean = !General.toggleEverythingOff

    override fun setEnabled(enabled: Boolean) {
        val settings = SBO.settings
        General.toggleEverythingOff = !enabled
        settings.save()
    }
}
