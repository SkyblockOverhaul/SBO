package net.sbo.mod.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import net.sbo.mod.qol.RiftAccessBlocker;
import org.jspecify.annotations.NonNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardInput.class)
abstract class KeyboardInputMixin extends ClientInput {

    @Inject(method = "tick", at = @At("TAIL"))
    private void sbo$blockRiftAccess(@NonNull final CallbackInfo ci) {
        LocalPlayer player = Minecraft.getInstance().player;
        RiftAccessBlocker blocker = RiftAccessBlocker.INSTANCE;

        if (player == null) return;

        if (!blocker.shouldProtectMovement(
            player.getX(), player.getY(), player.getZ()
        )) return;

        RiftAccessBlocker.Movement movement = blocker.filterMovement(
            player.getX(),
            player.getZ(),
            player.getYRot(),
            moveVector.y,
            moveVector.x
        );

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
