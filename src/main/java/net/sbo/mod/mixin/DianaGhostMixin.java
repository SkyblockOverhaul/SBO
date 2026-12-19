package net.sbo.mod.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.sbo.mod.diana.DianaMobBodies;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(EntityRenderDispatcher.class)
abstract class DianaGhostMixin {
    @ModifyReturnValue(method = "shouldRender", at = @At("RETURN"))
    private boolean sbo$filterDianaGhost(boolean visible, Entity entity) {
        if (!visible) return false;
        if (entity instanceof RemotePlayer player) return !DianaMobBodies.shouldHide(player);
        return !(entity instanceof ArmorStand stand && DianaMobBodies.shouldHide(stand));
    }
}
