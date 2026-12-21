package net.sbo.mod.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
import net.sbo.mod.qol.PortalBlocker;
import org.jspecify.annotations.NonNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Entity.class)
abstract class PortalMovementMixin {
    // Clip the actual path after terrain collisions. Vanilla then clears momentum on the blocked axis.
    @ModifyExpressionValue(method = "move", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;collide(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;"))
    private @NonNull Vec3 sbo$avoidPortals(@NonNull final Vec3 movement, @NonNull final MoverType type) {
        if (!((Object) this instanceof LocalPlayer player)) return movement;
        if (type != MoverType.SELF && type != MoverType.PLAYER) return movement;
        return PortalBlocker.clipMovement(player, movement);
    }
}
