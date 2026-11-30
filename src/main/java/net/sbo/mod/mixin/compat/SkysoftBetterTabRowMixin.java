package net.sbo.mod.mixin.compat;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.network.chat.Component;
import net.sbo.mod.customizer.SboCustomizer;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Skysoft's Better TAB keeps a snapshot of the tab names and skips PlayerTabOverlay.getNameForDisplay.
 * Its rows know their player, so the customizer is added each time a row hands out its line.
 * Better TAB measures its columns with that line, so the logo fits. It draws it every frame, so moving customizers keep moving.
 * <p>
 * require = 0: if Skysoft changes the row the mixin does not apply.
 */
@Pseudo
@Mixin(targets = "com.skysoft.features.misc.bettertab.BetterTabRow", remap = false)
abstract class SkysoftBetterTabRowMixin {
    @Shadow
    @Final
    private @Nullable String playerName;

    @SuppressWarnings("UnresolvedMixinReference")
    @ModifyReturnValue(method = "getComponent()Lnet/minecraft/network/chat/Component;", at = @At("RETURN"), require = 0)
    private final @NonNull Component sbo$addCustomizer(@NonNull final Component line) {
        return SboCustomizer.INSTANCE.decorateNamedTab(line, this.playerName);
    }
}
