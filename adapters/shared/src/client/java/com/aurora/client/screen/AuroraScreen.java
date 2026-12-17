package com.aurora.client.screen;

import net.minecraft.client.gui.screens.Screen;

/** Entry points shared by the title menu, HUD editor and integrations. */
public final class AuroraScreen {
    private AuroraScreen() {}

    public static Screen create() {
        return new SplitMenu(null).detail();
    }

    public static Screen settings(int page) {
        return new SplitMenu(null).settings(page);
    }
}
