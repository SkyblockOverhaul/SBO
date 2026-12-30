package net.sbo.mod.mixin.hubcache;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import net.sbo.mod.utils.hubcache.HubIslandRendering;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(SectionOcclusionGraph.class)
final class HubSectionOcclusionGraphMixin {
    // The second contains checks empty sections, after vanilla checks that the chunk is loaded.
    // Empty sections stay open for visibility traversal and are skipped before region copying and meshing.
    @ModifyExpressionValue(method = "runUpdates", at = @At(value = "INVOKE",
        target = "Lit/unimi/dsi/fastutil/longs/LongOpenHashSet;contains(J)Z", ordinal = 1, remap = false))
    private boolean sbo$hideOutsideHub(final boolean empty, @Local(ordinal = 1) final long sectionNode) {
        return empty || HubIslandRendering.hidesTerrain((SectionOcclusionGraph) (Object) this, sectionNode);
    }

    // Geometry compiled before the filter was enabled can still be in memory. Let visibility pass through it.
    @ModifyExpressionValue(method = "runUpdates", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/SectionOcclusionGraph$Node;hasSourceDirections()Z"))
    private boolean sbo$skipHiddenOccluders(final boolean hasSourceDirections, @Local(ordinal = 1) final long sectionNode) {
        return hasSourceDirections && !HubIslandRendering.hidesTerrain((SectionOcclusionGraph) (Object) this, sectionNode);
    }
}
