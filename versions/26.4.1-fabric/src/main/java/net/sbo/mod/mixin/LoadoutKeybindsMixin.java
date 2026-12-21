package net.sbo.mod.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Cancellable;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.sbo.mod.qol.LoadoutKeybinds;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.HashSet;
import java.util.Set;

@Mixin(AbstractContainerScreen.class)
abstract class LoadoutKeybindsMixin {
    // 26.4 acts on slots even when Screen handled the input, including on release.
    @Unique private final Set<InputConstants.Key> sbo$consumed = new HashSet<>();

    // The first call is for captured input only, e.g. a popup.
    @ModifyExpressionValue(method = "keyPressed", at = @At(value = "INVOKE", ordinal = 1,
            target = "Lnet/minecraft/client/gui/screens/Screen;keyPressed(Lnet/minecraft/client/input/KeyEvent;)Z"))
    private boolean sbo$loadoutKeyPressed(boolean handled, KeyEvent event, @Cancellable CallbackInfoReturnable<Boolean> cir) {
        if (!handled) sbo$claim(InputConstants.getKey(event), cir);
        return handled;
    }

    @ModifyExpressionValue(method = "mouseClicked", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/screens/Screen;mouseClicked(Lnet/minecraft/client/input/MouseButtonEvent;Z)Z"))
    private boolean sbo$loadoutMouseClicked(boolean handled, MouseButtonEvent event, @Cancellable CallbackInfoReturnable<Boolean> cir) {
        if (!handled) sbo$claim(InputConstants.Type.MOUSE.getOrCreate(event.button()), cir);
        return handled;
    }

    @Unique
    private void sbo$claim(InputConstants.Key key, CallbackInfoReturnable<Boolean> cir) {
        if (LoadoutKeybinds.press((AbstractContainerScreen<?>) (Object) this, key)) {
            sbo$consumed.add(key);
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "keyReleased", at = @At("HEAD"), cancellable = true)
    private void sbo$loadoutKeyReleased(KeyEvent event, CallbackInfoReturnable<Boolean> cir) {
        if (sbo$consumed.remove(InputConstants.getKey(event))) cir.setReturnValue(true);
    }

    @Inject(method = "mouseReleased", at = @At("HEAD"), cancellable = true)
    private void sbo$loadoutMouseReleased(MouseButtonEvent event, CallbackInfoReturnable<Boolean> cir) {
        if (sbo$consumed.remove(InputConstants.Type.MOUSE.getOrCreate(event.button()))) cir.setReturnValue(true);
    }
}
