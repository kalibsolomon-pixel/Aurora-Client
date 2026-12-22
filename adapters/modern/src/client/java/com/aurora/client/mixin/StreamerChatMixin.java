package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.util.StreamerMode;
import com.aurora.client.util.StreamerPrivacy;
import com.llamalad7.mixinextras.injector.ModifyReceiver;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Dynamically redacts the local player's username, online opponents' usernames
 * (when enabled), and server addresses when chat lines are split for display,
 * preserving the original message in {@code allMessages} so toggling Streamer
 * Mode or changing aliases immediately updates every message in history.
 */
@Mixin(ChatComponent.class)
public abstract class StreamerChatMixin {
    @Shadow public abstract void rescaleChat();
    @Unique private final StreamerPrivacy.ChatMask aurora$chatMask = new StreamerPrivacy.ChatMask();

    // Check before the empty-list fast path. A changed alias may make an empty search match.
    @Inject(method = "extractRenderState(Lnet/minecraft/client/gui/components/ChatComponent$ChatGraphicsAccess;IILnet/minecraft/client/gui/components/ChatComponent$DisplayMode;)V",
            at = @At("HEAD"))
    private void aurora$refreshPrivacy(CallbackInfo ci) {
        if (aurora$chatMask.update(AuroraConfig.get())) rescaleChat();
    }

    // Search, resize and vanilla message deletion can also rebuild the visible lines.
    @WrapMethod(method = "refreshTrimmedMessages")
    private void aurora$refreshHistory(Operation<Void> original) {
        aurora$chatMask.update(AuroraConfig.get());
        original.call();
    }

    // Only change what is split into lines. Keep the original parent for signatures,
    // Chat Suite metadata and future refreshes (both newly arrived and refreshed messages).
    @ModifyReceiver(method = "addMessageToDisplayQueue", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/chat/GuiMessage;splitLines(Lnet/minecraft/client/gui/Font;I)Ljava/util/List;"))
    private GuiMessage aurora$maskedHistory(GuiMessage message, Font font, int width) {
        if (!StreamerMode.isActive()) return message;
        Component masked = StreamerMode.redactComponent(message.content());
        if (masked == message.content()) return message;
        return new GuiMessage(message.addedTime(), masked, message.signature(), message.source(), message.tag());
    }
}
