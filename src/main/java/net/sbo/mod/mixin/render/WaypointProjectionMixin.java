package net.sbo.mod.mixin.render;

import net.minecraft.client.renderer.GameRenderer;
import net.sbo.mod.utils.render.WaypointRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(GameRenderer.class)
final class WaypointProjectionMixin {
    // CameraRenderState.projectionMatrix lacks view bobbing, hurt tilt and portal distortion.
    @ModifyArg(method = "renderLevel", at = @At(value = "INVOKE",
        //#if MC > 26.2
        //$$ target = "Lnet/minecraft/client/renderer/ProjectionMatrixBuffer;getBuffer(Lorg/joml/Matrix4f;)Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;"
        //#else
        target = "Lnet/minecraft/client/renderer/ProjectionMatrixBuffer;getBuffer(Lorg/joml/Matrix4f;)Lcom/mojang/blaze3d/buffers/GpuBufferSlice;"
        //#endif
    ))
    private final Matrix4f sbo$captureProjection(final Matrix4f projection) {
        WaypointRenderer.INSTANCE.setProjection(projection);
        return projection;
    }
}
