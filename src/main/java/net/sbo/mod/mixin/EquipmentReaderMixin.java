package net.sbo.mod.mixin;

import net.minecraft.client.Minecraft;
import net.sbo.mod.diana.guide.menus.EquipmentReader;
import org.jspecify.annotations.NonNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
final class EquipmentReaderMixin {
    // Before the hand loop so block-to-item fallback only records one attempt.
    @Inject(method = "startUseItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/InteractionHand;values()[Lnet/minecraft/world/InteractionHand;"))
    private void sbo$captureEquipment(@NonNull final CallbackInfo ci) {
        EquipmentReader.onStartUseItem();
    }
}
