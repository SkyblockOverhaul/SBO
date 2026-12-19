package net.sbo.mod.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import net.sbo.mod.qol.PortalBlocker;
import org.jspecify.annotations.NonNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardInput.class)
abstract class KeyboardInputMixin extends ClientInput {

    @Inject(method = "tick", at = @At("TAIL"))
    private void sbo$blockPortalAccess(@NonNull final CallbackInfo ci) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return;

        PortalBlocker.Movement movement = PortalBlocker.filterInput(player, moveVector.y, moveVector.x);
        if (movement == null) return;

        boolean blockForward = movement.getForward() != moveVector.y;
        boolean blockSideways = movement.getSideways() != moveVector.x;

        if (!blockForward && !blockSideways) return;

        keyPresses = new Input(
            keyPresses.forward() && !blockForward,
            keyPresses.backward() && !blockForward,
            keyPresses.left() && !blockSideways,
            keyPresses.right() && !blockSideways,
            keyPresses.jump(),
            keyPresses.shift(),
            keyPresses.sprint()
        );

        moveVector = new Vec2(
            movement.getSideways(),
            movement.getForward()
        ).normalized();
    }
}
