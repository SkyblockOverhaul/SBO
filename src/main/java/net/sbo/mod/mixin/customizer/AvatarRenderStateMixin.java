package net.sbo.mod.mixin.customizer;

import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import net.sbo.mod.utils.accessors.CustomizerRenderStateAccessor;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(AvatarRenderState.class)
final class AvatarRenderStateMixin implements CustomizerRenderStateAccessor {
    @Unique
    private @Nullable Component sbo$customizerLine;
    @Unique
    private float sbo$nameSize = 1.0F;
    /** Entity the last size was applied for. The state object is shared by every player the renderer draws. */
    @Unique
    private int sbo$sizedEntity = Integer.MIN_VALUE;
    /** Scale before the size and the scale written with it. */
    @Unique
    private float sbo$baseScale = Float.NaN;
    @Unique
    private float sbo$sizedScale = Float.NaN;
    /** Attachment before the size and the attachment written with it. */
    @Unique
    private @Nullable Vec3 sbo$baseAttachment;
    @Unique
    private @Nullable Vec3 sbo$sizedAttachment;

    @Override
    public final @Nullable Component sbo$getCustomizerLine() {
        return sbo$customizerLine;
    }

    @Override
    public final void sbo$setCustomizerLine(@Nullable final Component line) {
        sbo$customizerLine = line;
    }

    @Override
    public final float sbo$getNameSize() {
        return sbo$nameSize;
    }

    @Override
    public final void sbo$setNameSize(final float size) {
        sbo$nameSize = size;
    }

    /** Size written last. 1 means the state holds no sized values. */
    @Unique
    private float sbo$appliedSize = 1.0F;

    /**
     * A value still equal to the one written last frame for the same entity was not reset. Then the stored base is used
     * again instead of the stale value. The attachment check is by reference because a fresh one is always a new object.
     * <p>
     * Most players have no size. While nothing sized was written the state holds no stale size, so the call only forgets
     * the entity and returns. A stale attachment for the same size is kept as it is, so no new Vec3 is made.
     */
    @Override
    @SuppressWarnings("ReferenceEquality")
    public final void sbo$applySize(final int entityId, final float size) {
        if (size == 1.0F && sbo$appliedSize == 1.0F) {
            sbo$sizedEntity = Integer.MIN_VALUE;
            return;
        }
        final var state = (AvatarRenderState) (Object) this;
        final var sameEntity = entityId == sbo$sizedEntity;
        final var sameSize = size == sbo$appliedSize;
        sbo$sizedEntity = entityId;
        sbo$appliedSize = size;

        if (!sameEntity || state.scale != sbo$sizedScale) sbo$baseScale = state.scale;
        state.scale = sbo$baseScale * size;
        sbo$sizedScale = state.scale;

        final var attachment = state.nameTagAttachment;
        if (attachment == null) {
            sbo$baseAttachment = null;
            sbo$sizedAttachment = null;
            return;
        }
        final var stale = sameEntity && attachment == sbo$sizedAttachment && sbo$baseAttachment != null;
        if (stale && sameSize) return;
        if (!stale) sbo$baseAttachment = attachment;
        state.nameTagAttachment = size == 1.0F ? sbo$baseAttachment : sbo$baseAttachment.scale(size);
        sbo$sizedAttachment = state.nameTagAttachment;
    }
}
