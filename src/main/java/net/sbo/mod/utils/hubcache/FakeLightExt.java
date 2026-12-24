package net.sbo.mod.utils.hubcache;

import net.minecraft.world.level.chunk.DataLayer;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Added to {@link net.minecraft.world.level.lighting.LightEngine} by HubLightEngineMixin.
 * Holds the light of fake chunks, which the vanilla engine does not know about.
 */
public interface FakeLightExt {
    void sbo_setFakeLightColumn(long columnPos, Column column);

    void sbo_removeFakeLightColumn(long columnPos);

    /** A read-only view of one snapshot's block or sky light, including the extra light sections. */
    final class Column {
        private final int minSection;
        private final DataLayer @NonNull [] layers;

        public Column(final int minSection, final DataLayer @NonNull [] layers) {
            this.minSection = minSection;
            this.layers = layers;
        }

        public @Nullable DataLayer get(final int sectionY) {
            final int index = sectionY - this.minSection;
            return index >= 0 && index < this.layers.length ? this.layers[index] : null;
        }
    }

    static @Nullable FakeLightExt get(@Nullable Object lightEngine) {
        return lightEngine instanceof FakeLightExt ext ? ext : null;
    }
}
