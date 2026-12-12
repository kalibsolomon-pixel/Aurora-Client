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
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Redacts the local player's username, online opponents' usernames (when
 * enabled), and server addresses from incoming chat messages while Streamer
 * Mode is active.
 */
@Mixin(ChatComponent.class)
public abstract class StreamerChatMixin {
    @Shadow public abstract void rescaleChat();
    @Unique private final StreamerPrivacy.ChatMask aurora$chatMask = new StreamerPrivacy.ChatMask();
    @Unique private boolean aurora$rewrapping;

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
        boolean previous = aurora$rewrapping;
        aurora$rewrapping = true;
        try {
            original.call();
        } finally {
            aurora$rewrapping = previous;
        }
    }

    // Only change what is split into lines. Keep the original parent for signatures,
    // Chat Suite metadata and future refreshes. New messages are masked on arrival.
    @ModifyReceiver(method = "addMessageToDisplayQueue", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/chat/GuiMessage;splitLines(Lnet/minecraft/client/gui/Font;I)Ljava/util/List;"))
    private GuiMessage aurora$maskedHistory(GuiMessage message, Font font, int width) {
        if (!aurora$rewrapping) return message;
        Component masked = StreamerMode.redactComponent(message.content());
        if (masked == message.content()) return message;
        return new GuiMessage(message.addedTime(), masked, message.signature(), message.source(), message.tag());
    }

    @ModifyVariable(
            method = "addMessage(Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;Lnet/minecraft/client/multiplayer/chat/GuiMessageSource;Lnet/minecraft/client/multiplayer/chat/GuiMessageTag;)V",
            at = @At("HEAD"),
            argsOnly = true,
            ordinal = 0
    )
    private Component aurora$redactIncomingChat(Component message) {
        return StreamerMode.redactComponent(message);
    }
}
