package net.sbo.mod.mixin;

import java.util.List;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.sbo.mod.utils.accessors.ChatLinesAccessor;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Gives the chat lines to the Sphinx hider, which removes the question block once it is answered. */
@Mixin(ChatComponent.class)
final class ChatComponentLinesMixin implements ChatLinesAccessor {
    @Shadow
    @Final
    private List<GuiMessage> allMessages;

    @Override
    public final List<GuiMessage> sbo$allMessages() {
        return allMessages;
    }
}
