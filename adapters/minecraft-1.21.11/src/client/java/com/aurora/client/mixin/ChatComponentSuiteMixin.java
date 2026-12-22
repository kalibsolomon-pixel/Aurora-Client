package com.aurora.client.mixin;

import com.aurora.client.chat.ChatFormatting;
import com.aurora.client.chat.ChatSuite;
import com.aurora.client.chat.ChatSuiteAccess;
import com.aurora.client.chat.ChatViewport;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.util.StreamerMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.multiplayer.chat.GuiMessageTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Core Chat Suite hooks on {@link ChatComponent}:
 * <ul>
 *   <li>Longer configurable chat history ({@code chatHistoryLimit})</li>
 *   <li>Compact duplicate messages ({@code [xN]})</li>
 *   <li>Local timestamps ({@code [HH:mm]} / {@code [HH:mm:ss]} / 12-hour)</li>
 *   <li>Inline player chat heads via vanilla {@code PlayerSprite}</li>
 *   <li>Chat Peek (hold keybind to view full focused chat while moving)</li>
 *   <li>Cursor-to-message hit resolution for Click / Ctrl+Click copy</li>
 * </ul>
 */
@Mixin(ChatComponent.class)
public abstract class ChatComponentSuiteMixin implements ChatSuiteAccess {

    @Shadow @Final private Minecraft minecraft;
    @Shadow @Final private List<GuiMessage> allMessages;
    @Shadow @Final private List<GuiMessage.Line> trimmedMessages;
    @Shadow private int chatScrollbarPos;

    @Shadow protected abstract void refreshTrimmedMessages();
    @Shadow public abstract void resetChatScroll();
    @Shadow protected abstract double getScale();
    @Shadow protected abstract int getLineHeight();
    @Shadow public abstract int getLinesPerPage();
    @Shadow protected abstract int getWidth();
    @Shadow protected abstract void addMessage(Component message, MessageSignature signature,
                                               GuiMessageTag tag);

    // 1.21.11 lines have no parent field. Associate them during vanilla wrapping,
    // including reflows after search or resize. Evicted lines must remain collectible.
    @Unique private final java.util.Map<GuiMessage.Line, GuiMessage> aurora$parents = new java.util.WeakHashMap<>();

    @com.llamalad7.mixinextras.injector.ModifyExpressionValue(method = "addMessageToDisplayQueue",
            at = @At(value = "NEW", target = "net/minecraft/client/multiplayer/chat/GuiMessage$Line"))
    private GuiMessage.Line aurora$rememberParent(GuiMessage.Line line, GuiMessage message) {
        aurora$parents.put(line, message);
        return line;
    }

    @Unique private boolean aurora$inDecoratedAdd;
    @Unique private String aurora$searchQuery = "";
    @Unique private String[] aurora$searchTerms = new String[0];
    @Unique private final ChatViewport aurora$viewport = new ChatViewport();
    @Unique private ChatSuite.MessageMeta aurora$pendingMeta;
    @Unique private GuiMessage aurora$pendingDuplicateToRemove;
    @Unique private boolean aurora$pendingRecordHistory;

    @ModifyConstant(
            method = {"addMessageToQueue", "addMessageToDisplayQueue"},
            constant = @Constant(intValue = 100)
    )
    private int aurora$raiseChatHistoryLimit(int vanillaLimit) {
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.chatEnabled) return vanillaLimit;
        return Math.max(100, Math.min(5000, cfg.chatHistoryLimit));
    }

    /**
     * Applies Aurora's search query strictly to display lines so incoming
     * messages are never discarded from {@code allMessages} or the chat log,
     * and any native or mod-provided {@code visibleMessageFilter} stays intact.
     */
    @Inject(
            method = "addMessageToDisplayQueue(Lnet/minecraft/client/multiplayer/chat/GuiMessage;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void aurora$filterDisplayedMessage(GuiMessage message, CallbackInfo ci) {
        if (aurora$searchTerms.length == 0 || !ChatSuite.isEnabled()) return;
        String text;
        if (!StreamerMode.isActive()) {
            ChatSuite.MessageMeta meta = ChatSuite.meta(message);
            text = meta != null && meta.copyText() != null ? meta.copyText() : message.content().getString();
        } else {
            text = StreamerMode.redactComponent(message.content()).getString();
        }
        if (!ChatFormatting.matchesSearchTerms(text, aurora$searchTerms)) {
            ci.cancel();
        }
    }

    /**
     * Attaches metadata to the exact {@link GuiMessage} accepted by vanilla,
     * commits any duplicate removal directly from {@code trimmedMessages} in
     * O(window) without re-wrapping the entire chat history, and records the
     * accepted message to per-server history.
     */
    @Inject(
            method = "addMessageToQueue(Lnet/minecraft/client/multiplayer/chat/GuiMessage;)V",
            at = @At("HEAD")
    )
    private void aurora$attachAcceptedMessageMeta(GuiMessage message, CallbackInfo ci) {
        if (aurora$pendingMeta == null) return;
        ChatSuite.MessageMeta meta = aurora$pendingMeta;
        GuiMessage dup = aurora$pendingDuplicateToRemove;
        boolean record = aurora$pendingRecordHistory;
        aurora$pendingMeta = null;
        aurora$pendingDuplicateToRemove = null;
        aurora$pendingRecordHistory = false;

        if (dup != null && allMessages.remove(dup)) {
            ChatSuite.removeMeta(dup);
            aurora$removeTrimmedLinesFor(dup);
        }
        ChatSuite.putMeta(message, meta);
        if (record) {
            ChatSuite.recordIncoming(minecraft, meta.copyText());
        }
    }

    /** Removes {@code dup}'s contiguous wrapped lines from {@code trimmedMessages} while keeping scroll stable. */
    @Unique
    private void aurora$removeTrimmedLinesFor(GuiMessage dup) {
        int size = trimmedMessages.size();
        int first = -1;
        int last = -1;
        for (int i = 0; i < size; i++) {
            if (aurora$parents.get(trimmedMessages.get(i)) == dup) {
                if (first < 0) first = i;
                last = i + 1;
            } else if (first >= 0) {
                break;
            }
        }
        if (first < 0) return;
        trimmedMessages.subList(first, last).clear();
        if (chatScrollbarPos > 0) {
            int removedBelowScroll = Math.max(0, Math.min(last, chatScrollbarPos) - first);
            chatScrollbarPos -= removedBelowScroll;
            int maxScroll = Math.max(0, trimmedMessages.size() - getLinesPerPage());
            if (chatScrollbarPos > maxScroll) chatScrollbarPos = maxScroll;
            if (chatScrollbarPos < 0) chatScrollbarPos = 0;
        }
    }

    @Inject(
            method = "addMessage(Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;Lnet/minecraft/client/multiplayer/chat/GuiMessageTag;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void aurora$processIncomingChat(Component message, MessageSignature signature,
                                            GuiMessageTag tag, CallbackInfo ci) {
        if (aurora$inDecoratedAdd || message == null || !ChatSuite.isEnabled()) return;

        AuroraConfig cfg = AuroraConfig.get();
        String rawPlain = message.getString();
        // normalizeForDuplicate and extractCopyText produce the same canonical text; compute once.
        String canonical = ChatFormatting.normalizeForDuplicate(rawPlain);

        int repeatCount = 1;
        GuiMessage duplicateMatch = null;
        if (cfg.chatCompactDuplicates && !ChatSuite.isReplayingHistory() && !canonical.isEmpty() && !allMessages.isEmpty()) {
            int window = Math.max(1, Math.min(50, cfg.chatCompactWindow));
            int limit = Math.min(allMessages.size(), window);
            for (int i = 0; i < limit; i++) {
                GuiMessage existing = allMessages.get(i);
                ChatSuite.MessageMeta prev = ChatSuite.meta(existing);
                String prevCanonical = prev != null
                        ? prev.canonicalText()
                        : ChatFormatting.normalizeForDuplicate(existing.content().getString());
                if (canonical.equals(prevCanonical)) {
                    repeatCount = (prev != null ? prev.repeatCount() : 1) + 1;
                    duplicateMatch = existing;
                    break;
                }
            }
        }

        Component decorated = ChatSuite.decorate(minecraft, message, rawPlain, repeatCount);
        aurora$inDecoratedAdd = true;
        aurora$pendingMeta = new ChatSuite.MessageMeta(canonical, repeatCount, canonical);
        aurora$pendingDuplicateToRemove = duplicateMatch;
        aurora$pendingRecordHistory = !ChatSuite.isReplayingHistory();
        try {
            addMessage(decorated, signature, tag);
        } finally {
            aurora$inDecoratedAdd = false;
            aurora$pendingMeta = null;
            aurora$pendingDuplicateToRemove = null;
            aurora$pendingRecordHistory = false;
        }
        ci.cancel();
    }

    @Inject(method = "clearMessages", at = @At("TAIL"))
    private void aurora$clearMetaOnClear(boolean clearSentHistory, CallbackInfo ci) {
        ChatSuite.clearMeta();
    }

    @ModifyVariable(
            method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/gui/Font;IIIZZ)V",
            at = @At("HEAD"),
            argsOnly = true,
            ordinal = 0
    )
    private boolean aurora$peekDisplayMode(boolean focused) {
        return focused || AuroraConfig.get().chatEnabled && ChatSuite.isPeeking();
    }

    @Inject(method = "isChatFocused", at = @At("HEAD"), cancellable = true)
    private void aurora$peekFocusedHeight(CallbackInfoReturnable<Boolean> cir) {
        if (AuroraConfig.get().chatEnabled && ChatSuite.isPeeking()) {
            cir.setReturnValue(true);
        }
    }

    @Unique
    private ChatViewport aurora$currentViewport() {
        int rows = Math.min(getLinesPerPage(), trimmedMessages.size() - chatScrollbarPos);
        aurora$viewport.update(minecraft.getWindow().getGuiScaledHeight(), getWidth(),
                (float) getScale(), getLineHeight(), rows);
        return aurora$viewport;
    }

    @Override
    public boolean aurora$overlapsChat(int x, int y, int width, int height) {
        return minecraft != null && !trimmedMessages.isEmpty()
                && aurora$currentViewport().intersects(x, y, width, height);
    }

    @Override
    public GuiMessage aurora$messageAtScreenPos(double mouseX, double mouseY) {
        if (minecraft == null || trimmedMessages.isEmpty()) return null;
        int visibleRow = aurora$currentViewport().rowAt(mouseX, mouseY);
        if (visibleRow < 0) return null;

        int lineIndex = visibleRow + chatScrollbarPos;
        if (lineIndex < 0 || lineIndex >= trimmedMessages.size()) return null;
        return aurora$parents.get(trimmedMessages.get(lineIndex));
    }

    @Override
    public void aurora$setSearchQuery(String query) {
        String normalized = query == null ? "" : query;
        if (normalized.equals(aurora$searchQuery)) return;
        aurora$searchQuery = normalized;
        aurora$searchTerms = ChatFormatting.parseSearchTerms(normalized);
        refreshTrimmedMessages();
        resetChatScroll();
    }

    @Override
    public int aurora$visibleMessageCount() {
        return trimmedMessages.size();
    }

    @Override
    public int aurora$totalMessageCount() {
        return allMessages.size();
    }
}
