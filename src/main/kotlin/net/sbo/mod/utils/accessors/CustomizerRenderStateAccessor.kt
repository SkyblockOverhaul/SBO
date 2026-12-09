package net.sbo.mod.utils.accessors

import net.minecraft.network.chat.Component

/**
 * Interface to inject via Mixin
 */
internal interface CustomizerRenderStateAccessor {
    fun `sbo$getCustomizerLine`(): Component?
    fun `sbo$setCustomizerLine`(line: Component?)
    fun `sbo$getNameSize`(): Float
    fun `sbo$setNameSize`(size: Float)

    /**
     * Applies the model size once per extract. Some mods or clients skip the vanilla reset of scale and name tag
     * attachment on some frames. A plain multiply would then stack the size every frame and the model would jump.
     */
    fun `sbo$applySize`(entityId: Int, size: Float)
}
