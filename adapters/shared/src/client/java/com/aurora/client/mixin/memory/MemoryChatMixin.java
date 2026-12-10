package com.aurora.client.mixin.memory;

import com.aurora.client.memory.MemoryViewer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * A clip's recorded chat sits above the viewer's timeline bar instead of
 * under it: the chat's bottom edge moves up by the height the bar covers.
 * Harmless alone: it acts only while a clip is being watched.
 */
@Mixin(ChatComponent.class)
public abstract class MemoryChatMixin {
    @ModifyArg(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/gui/Font;IIILnet/minecraft/client/gui/components/ChatComponent$DisplayMode;Z)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/ChatComponent;extractRenderState(Lnet/minecraft/client/gui/components/ChatComponent$ChatGraphicsAccess;IILnet/minecraft/client/gui/components/ChatComponent$DisplayMode;)V"),
            index = 1)
    private int aurora$memory$aboveBar(int screenHeight) {
        if (!MemoryViewer.watching()) return screenHeight;
        // Vanilla already keeps chat 40 px up for the hotbar; lift it only as far as the bar reaches past that.
        int lift = MemoryViewer.bottomReserve(Minecraft.getInstance(), screenHeight) + GAP - VANILLA_CLEARANCE;
        return screenHeight - Math.max(0, lift);
    }

    private static final int VANILLA_CLEARANCE = 40;
    private static final int GAP = 4;
}
