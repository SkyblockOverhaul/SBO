package net.sbo.mod.mixin;

import net.minecraft.client.Minecraft;
import net.sbo.mod.qol.RiftAccessBlocker;
import org.jspecify.annotations.NonNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
final class RiftAotvMixin {

    @Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
    private void sbo$blockRiftAotv(@NonNull final CallbackInfo ci) {
        if (RiftAccessBlocker.shouldBlockAotv(Minecraft.getInstance().player))
            ci.cancel();
    }
}
