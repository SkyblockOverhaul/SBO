package net.sbo.mod.mixin;

import net.minecraft.client.gui.font.FontManager;
import net.sbo.mod.utils.render.FontMetrics;
import org.jspecify.annotations.NonNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(FontManager.class)
final class FontManagerMixin {
    @Inject(method = {"apply", "updateOptions"}, at = @At("RETURN"))
    private final void sbo$invalidateFontMetrics(@NonNull final CallbackInfo ci) {
        FontMetrics.invalidate();
    }
}
