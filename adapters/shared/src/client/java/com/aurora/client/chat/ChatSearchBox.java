package com.aurora.client.chat;

import net.minecraft.client.gui.ComponentPath;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.navigation.FocusNavigationEvent;
import net.minecraft.network.chat.Component;

/** Search is separate from the outgoing draft and its message history. */
public final class ChatSearchBox extends EditBox {
    public ChatSearchBox(Font font, int x, int y, int width) {
        super(font, x, y, width, 14, Component.literal("Search chat"));
        setMaxLength(100);
        setHint(Component.literal("Search chat (Ctrl+F)..."));
        setBordered(true);
    }

    @Override
    public ComponentPath nextFocusPath(FocusNavigationEvent event) {
        // Screen processes arrow navigation before ChatScreen recalls a message.
        if (event instanceof FocusNavigationEvent.ArrowNavigation) return null;
        return super.nextFocusPath(event);
    }

    public void reposition(int x, int y, int width) {
        setPosition(x, y);
        setWidth(width);
        // Scroll the character just after the caret into view too, keeping the selection anchor.
        int caret = getCursorPosition();
        moveCursor(1, true);
        moveCursorTo(caret, true);
    }
}
