package net.sbo.mod.utils.overlay

/**
 * What the HUD editor changed on one overlay, as ready inline CSS. It holds no Tapestry types, so overlays work without the mod.
 * Both looks of a tracker share one instance.
 * @property box CSS for the outer box of the new look. It also sets the custom properties the texts and the bar read.
 * @property font The chosen font, null while the overlay follows the tracker setting.
 * @property accent The chosen title color as `#rrggbbaa`, null for the normal one.
 * @property legacyBox CSS for a box behind the text lines of the legacy look, empty for none.
 * @property legacyPadding Room between that box and the lines in GUI px at scale 1.
 */
internal class OverlayLook(val box: String, val font: String?, val accent: String?, val legacyBox: String, val legacyPadding: Int)
