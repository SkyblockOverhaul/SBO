package net.sbo.mod.mixin;

import java.util.List;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.sbo.mod.utils.accessors.ChatLinesAccessor;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** Exposes message history for the Sphinx hider and wrapped rows for HUD positioning. */
@Mixin(ChatComponent.class)
final class ChatComponentLinesMixin implements ChatLinesAccessor {
    @Shadow
    @Final
    private List<GuiMessage> allMessages;

    @Shadow
    @Final
    private List<GuiMessage.Line> trimmedMessages;

    @Shadow
    private int chatScrollbarPos;

    @Override
    public final int sbo$remainingRows() {
        return trimmedMessages.size() - chatScrollbarPos;
    }

    @Override
    public final List<GuiMessage> sbo$allMessages() {
        return allMessages;
    }
}
