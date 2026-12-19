package net.sbo.mod.mixin.opacity;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import net.sbo.mod.diana.PlayerOpacity;
import org.jspecify.annotations.NonNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(EntityRenderer.class)
final class HiddenPlayerMixin {
    @ModifyReturnValue(method = "shouldRender", at = @At("RETURN"), require = 0)
    private final boolean sbo$hidePlayer(final boolean original, @Local(argsOnly = true) @NonNull final Entity entity) {
        return original && !PlayerOpacity.isHidden(entity);
    }
}
