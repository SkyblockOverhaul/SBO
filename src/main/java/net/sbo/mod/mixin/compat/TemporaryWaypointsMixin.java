package net.sbo.mod.mixin.compat;

import net.sbo.mod.utils.waypoint.WaypointManager;
import org.jspecify.annotations.NonNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * If you are a Firmament developer and have an issue with this mixin's existence, feel free to open a pull request.
 * <p>
 * Firmament and SBO can both turn the same chat coordinates into waypoints. Players see two markers
 * for the same location and often ask whether both came from SBO.
 * <p>
 * Firmament handles coordinates as usual when SBO's receiver is off or has no mobs selected and
 * Waypoints From Chat is off. With the receiver active, the selected rare mobs use SBO's waypoints.
 * Other coordinate pings can still use Firmament when SBO leaves them unhandled.
 */
@Pseudo
@Mixin(targets = "moe.nea.firmament.features.world.TemporaryWaypoints", remap = false)
final class TemporaryWaypointsMixin {
    @SuppressWarnings("UnresolvedMixinReference")
    @ModifyArg(
            method = "onProcessChat(Lmoe/nea/firmament/events/ProcessChatEvent;)V",
            at = @At(value = "INVOKE", target = "Ljava/util/regex/Pattern;matcher(Ljava/lang/CharSequence;)Ljava/util/regex/Matcher;"),
            index = 0,
            require = 0
    )
    private final @NonNull CharSequence sbo$skipCoordinatesHandledBySBO(@NonNull final CharSequence message) {
        return WaypointManager.INSTANCE.handlesChatWaypoint(message) ? "" : message;
    }
}
