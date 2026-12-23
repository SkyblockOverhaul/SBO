package net.sbo.mod.mixin.events;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.sbo.mod.utils.events.SBOEvent;
import net.sbo.mod.utils.events.impl.guis.GuiContentRenderEvent;
import org.jspecify.annotations.NonNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Menus and signs: the content is drawn here, the item tooltip only later as a deferred element. */
//#if MC >= 26.4
//$$ @Mixin(Screen.class)
//#else
@Mixin({AbstractContainerScreen.class, AbstractSignEditScreen.class})
//#endif
final class ScreenContentMixin {
    //#if MC >= 26.4
    //$$ // Sign screens now inherit Screen.extractRenderState and draw the lines as widgets.
    //$$ @Inject(method = "extractRenderStateWithTooltipAndSubtitles", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;extractDeferredElements()V"))
    //#else
    @Inject(method = "extractRenderState", at = @At("RETURN"))
    //#endif
    private final void sbo$onContentRendered(@NonNull final GuiGraphicsExtractor context, final int mouseX, final int mouseY, final float delta, @NonNull final CallbackInfo ci) {
        final var screen = (Screen) (Object) this;
        //#if MC >= 26.4
        //$$ if (!(screen instanceof AbstractContainerScreen<?> || screen instanceof AbstractSignEditScreen)) return;
        //#endif
        SBOEvent.INSTANCE.emit(new GuiContentRenderEvent(screen, context, mouseX, mouseY));
    }
}
