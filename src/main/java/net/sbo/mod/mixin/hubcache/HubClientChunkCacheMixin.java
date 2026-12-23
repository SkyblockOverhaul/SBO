package net.sbo.mod.mixin.hubcache;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import org.slf4j.Logger;

import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.sbo.mod.utils.hubcache.ChunkSquare;
import net.sbo.mod.utils.hubcache.ChunkStorageExt;
import net.sbo.mod.utils.hubcache.FakeChunkManager;
import net.sbo.mod.utils.hubcache.HubChunkCache;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Serves the fake chunks of {@link HubChunkCache} and copies real chunks right before vanilla unloads them.
 */
@Mixin(ClientChunkCache.class)
final class HubClientChunkCacheMixin implements ChunkStorageExt {
    @Shadow @Final private LevelChunk emptyChunk;

    @Shadow
    private static final int calculateStorageRange(final int loadDistance) {
        throw new AssertionError();
    }

    // The chunks vanilla keeps. Moving its center or shrinking it drops chunks without calling drop(),
    // so we track it to copy those chunks first.
    @Unique
    private final ChunkSquare sbo$storage = new ChunkSquare();

    // Packet and lifecycle hooks need the manager even before the first fake chunk is installed.
    @Unique
    private volatile @Nullable FakeChunkManager sbo$fakeChunkManager;

    // Render workers only need a nonempty manager. One volatile read covers both checks.
    @Unique
    private volatile @Nullable FakeChunkManager sbo$fakeChunkLookup;

    @Override
    public final @NonNull ChunkSquare sbo_getStorageSquare() {
        return this.sbo$storage;
    }

    @Override
    public final @Nullable FakeChunkManager sbo_getFakeChunkManager() {
        return this.sbo$fakeChunkManager;
    }

    @Override
    public final void sbo_setFakeChunkManager(@Nullable final FakeChunkManager manager) {
        this.sbo$fakeChunkManager = manager;
    }

    @Override
    public final void sbo_setFakeChunkLookup(@Nullable final FakeChunkManager manager) {
        this.sbo$fakeChunkLookup = manager;
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private final void sbo$initStorage(@NonNull final ClientLevel level, final int loadDistance, @NonNull final CallbackInfo ci) {
        this.sbo$storage.update(0, 0, calculateStorageRange(loadDistance), null);
    }

    @ModifyReturnValue(method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/LevelChunk;", at = @At("RETURN"))
    @SuppressWarnings("ReferenceEquality") // comparing LevelChunk to the emptyChunk instance or null is safe
    private final @Nullable LevelChunk sbo$getFakeChunk(@Nullable final LevelChunk original, final int x, final int z, @NonNull final ChunkStatus status, final boolean orEmpty) {
        if (original != (orEmpty ? this.emptyChunk : null)) return original;

        final var manager = this.sbo$fakeChunkLookup;
        if (manager == null) return original;
        final var fake = manager.getChunk(x, z);
        return fake == null ? original : fake;
    }

    @Inject(method = "replaceWithPacketData", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/ClientChunkCache$Storage;getIndex(II)I"))
    //#if MC > 26.2
    //$$ private final void sbo$beforeRealChunk(final int x, final int z, final net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData data, @NonNull final CallbackInfoReturnable<LevelChunk> cir) {
    //#else
    private final void sbo$beforeRealChunk(final int x, final int z, final net.minecraft.network.FriendlyByteBuf buf, final java.util.Map<net.minecraft.world.level.levelgen.Heightmap.Types, long[]> heightmaps, final java.util.function.Consumer<net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData.BlockEntityTagOutput> blockEntities, @NonNull final CallbackInfoReturnable<LevelChunk> cir) {
    //#endif
        final var manager = this.sbo$fakeChunkManager;
        // Also when nothing is loaded here: it must not come back over the real chunk later.
        if (manager != null) manager.unload(x, z, true);
    }

    // "Render Hub Island Only" rejects the chunks around the island on purpose, vanilla would warn for each one.
    @WrapWithCondition(method = {"replaceWithPacketData", "replaceBiomes"}, at = @At(value = "INVOKE", target = "Lorg/slf4j/Logger;warn(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;)V", remap = false))
    private final boolean sbo$shouldWarnForChunk(@NonNull final Logger logger, @NonNull final String message, @NonNull final Object x, @NonNull final Object z) {
        return !HubChunkCache.hidesChunk((Integer) x, (Integer) z);
    }

    @Inject(method = "drop", at = @At("HEAD"))
    private final void sbo$saveDroppedChunk(@NonNull final ChunkPos pos, @NonNull final CallbackInfo ci) {
        final var manager = this.sbo$fakeChunkManager;
        if (manager != null) manager.saveRealChunk(pos.x(), pos.z());
    }

    @Inject(method = "updateViewCenter", at = @At("HEAD"))
    private final void sbo$saveChunksBeforeMove(final int x, final int z, @NonNull final CallbackInfo ci) {
        final var manager = this.sbo$fakeChunkManager;
        this.sbo$storage.updateCenter(x, z, manager == null ? null : manager::saveRealChunk);
    }

    @Inject(method = "updateViewRadius", at = @At("HEAD"))
    private final void sbo$saveChunksBeforeResize(final int loadDistance, @NonNull final CallbackInfo ci) {
        final var manager = this.sbo$fakeChunkManager;
        this.sbo$storage.updateRadius(calculateStorageRange(loadDistance), manager == null ? null : manager::saveRealChunk);
    }

    @Inject(method = {"drop", "updateViewCenter", "updateViewRadius"}, at = @At("RETURN"))
    private final void sbo$fakeUnloadedChunks(@NonNull final CallbackInfo ci) {
        final var manager = this.sbo$fakeChunkManager;
        if (manager != null) manager.substitutePending();
    }

    @Inject(method = "updateViewRadius", at = @At(value = "FIELD", target = "Lnet/minecraft/client/multiplayer/ClientChunkCache;storage:Lnet/minecraft/client/multiplayer/ClientChunkCache$Storage;", opcode = Opcodes.PUTFIELD, shift = At.Shift.AFTER))
    private final void sbo$remarkFakeChunks(final int loadDistance, @NonNull final CallbackInfo ci) {
        final var manager = this.sbo$fakeChunkManager;
        if (manager != null) manager.remarkAllLoaded();
    }

    @ModifyReturnValue(method = "gatherStats", at = @At("RETURN"))
    private final @NonNull String sbo$debugStats(@NonNull final String original) {
        final var manager = this.sbo$fakeChunkManager;
        return manager == null ? original : original + " " + HubChunkCache.debugString(manager);
    }
}
