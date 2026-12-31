package net.sbo.mod.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import net.sbo.mod.diana.RareMobDamageHider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(EntityRenderDispatcher.class)
abstract class RareMobDamageMixin {
    @ModifyReturnValue(method = "shouldRender", at = @At("RETURN"))
    private boolean sbo$hideRareMobDamage(boolean visible, Entity entity) {
        return visible && !RareMobDamageHider.isHidden(entity);
    }
}
