package com.aurora.client.chat;

import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;

final class TestMessage {
    static GuiMessage create(int tick, Component text) {
        return new GuiMessage(tick, text, null, net.minecraft.client.multiplayer.chat.GuiMessageSource.SYSTEM_SERVER, null);
    }
}
