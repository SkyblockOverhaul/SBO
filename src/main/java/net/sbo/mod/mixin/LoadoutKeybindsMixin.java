package net.sbo.mod.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.sbo.mod.qol.LoadoutKeybinds;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(AbstractContainerScreen.class)
abstract class LoadoutKeybindsMixin {
    // Container entry hooks get first refusal, then the base screen. Claim the input before vanilla handles slots.
    @ModifyExpressionValue(method = "keyPressed", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/screens/Screen;keyPressed(Lnet/minecraft/client/input/KeyEvent;)Z"))
    private boolean sbo$loadoutKeyPressed(boolean handled, KeyEvent event) {
        return handled || LoadoutKeybinds.press((AbstractContainerScreen<?>) (Object) this, InputConstants.getKey(event));
    }

    @ModifyExpressionValue(method = "mouseClicked", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/screens/Screen;mouseClicked(Lnet/minecraft/client/input/MouseButtonEvent;Z)Z"))
    private boolean sbo$loadoutMouseClicked(boolean handled, MouseButtonEvent event) {
        return handled || LoadoutKeybinds.press((AbstractContainerScreen<?>) (Object) this,
                InputConstants.Type.MOUSE.getOrCreate(event.button()));
    }
}
