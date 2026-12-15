package net.sbo.mod.utils.render

import com.google.common.collect.MapMaker
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.resources.model.geometry.BakedQuad
import net.minecraft.util.ARGB
//#if MC > 26.2
//$$ import net.minecraft.client.resources.model.geometry.ItemQuads
//#endif

/** Makes everything submitted to the renderer inside [withOpacity] translucent. */
object FadedSubmits {
    private var opacity = 1f

    /** A faded copy of quads. [tintCount] is the number of tint layers it was made for. */
    private class Faded<T>(val tintCount: Int, val quads: T)

    /**
     * Faded copies of baked quads by the quad itself. Baked quads never change and the opacity is in the tints, so a
     * copy stays right. The keys are weak and compared by identity, a resource reload drops the old ones.
     */
    private val fadedQuads: MutableMap<BakedQuad, Faded<BakedQuad>> = MapMaker().weakKeys().makeMap()
    //#if MC > 26.2
    //$$ /** Like [fadedQuads] for the quads of a whole item model, which come from the baked model too. */
    //$$ private val fadedItemQuads: MutableMap<ItemQuads, Faded<ItemQuads>> = MapMaker().weakKeys().makeMap()
    //#endif

    @JvmStatic
    val isFading: Boolean get() = opacity < 1f

    @JvmStatic
    fun withOpacity(value: Float, submit: Runnable) {
        val previous = opacity
        opacity = value
        try {
            submit.run()
        } finally {
            opacity = previous
        }
    }

    @JvmStatic
    fun fadeColor(color: Int): Int = ARGB.multiplyAlpha(color, opacity)

    /**
     * Glint is added on top at full strength and has no alpha, so it would outshine the faded model. Since 26.3 the
     * glint of armor and shields is part of their own render type. [fadeModelType] swaps that one for a plain
     * translucent type, which leaves the glint out. Only trims and shield patterns still get a glint pass of their own.
     */
    @JvmStatic
    fun isGlint(type: RenderType): Boolean =
        //#if MC > 26.2
        //$$ type == RenderTypes.trimmedArmorGlint() || type == RenderTypes.patternedShieldGlint() || type == RenderTypes.glint()
        //#else
        type == RenderTypes.armorEntityGlint() || type == RenderTypes.entityGlint() ||
            type == RenderTypes.glint() || type == RenderTypes.glintTranslucent()
        //#endif

    @JvmStatic
    fun fadeModelType(type: RenderType): RenderType {
        if (type.isOutline || type.hasBlending()) return type
        return textureOf(type)?.let(RenderTypes::entityTranslucent) ?: type
    }

    /** Untinted quads ignore the tint layers, so the added last layer carries the opacity for them. */
    @JvmStatic
    fun fadeTints(tints: IntArray): IntArray =
        IntArray(tints.size + 1) { fadeColor(tints.getOrElse(it) { -1 }) }

    //#if MC > 26.2
    //$$ @JvmStatic
    //$$ fun fadeQuads(quads: ItemQuads, tintCount: Int): ItemQuads {
    //$$     fadedItemQuads[quads]?.takeIf { it.tintCount == tintCount }?.let { return it.quads }
    //$$     return ItemQuads.split(fadeQuads(quads.all(), tintCount)).also { fadedItemQuads[quads] = Faded(tintCount, it) }
    //$$ }
    //#endif

    /** The list itself is not kept, the item render state fills the same list again every frame. */
    @JvmStatic
    fun fadeQuads(quads: List<BakedQuad>, tintCount: Int): List<BakedQuad> = quads.map { fadeQuad(it, tintCount) }

    private fun fadeQuad(quad: BakedQuad, tintCount: Int): BakedQuad {
        fadedQuads[quad]?.takeIf { it.tintCount == tintCount }?.let { return it.quads }
        return copyFaded(quad, tintCount).also { fadedQuads[quad] = Faded(tintCount, it) }
    }

    private fun copyFaded(quad: BakedQuad, tintCount: Int): BakedQuad {
        val material = quad.materialInfo()
        return BakedQuad(
            quad.position0(), quad.position1(), quad.position2(), quad.position3(),
            quad.packedUV0(), quad.packedUV1(), quad.packedUV2(), quad.packedUV3(),
            quad.direction(),
            fadeMaterial(material, fadedTintIndex(material.tintIndex(), tintCount)),
        )
    }

    internal fun fadedTintIndex(tintIndex: Int, tintCount: Int): Int =
        if (tintIndex in 0 until tintCount) tintIndex else tintCount

    private fun fadeMaterial(material: BakedQuad.MaterialInfo, tintIndex: Int): BakedQuad.MaterialInfo {
        val type = fadeItemType(material.itemRenderType())
        //#if MC > 26.2
        //$$ return BakedQuad.MaterialInfo(material.sprite(), material.layer(), type, type, type, tintIndex, material.shadeDirectionOverride(), material.lightEmission())
        //#else
        return BakedQuad.MaterialInfo(material.sprite(), material.layer(), type, tintIndex, material.shade(), material.lightEmission())
        //#endif
    }

    private fun fadeItemType(type: RenderType): RenderType {
        if (type.hasBlending()) return type
        return textureOf(type)?.let(RenderTypes::itemTranslucent) ?: type
    }

    private fun textureOf(type: RenderType) = type.state.textures["Sampler0"]?.location()
}
