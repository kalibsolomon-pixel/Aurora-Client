package com.aurora.client.screen;

import net.minecraft.client.gui.screens.Screen;

/** Entry points shared by the title menu, HUD editor and integrations. */
public final class AuroraScreen {
    private AuroraScreen() {}

    /** Open global search from Aurora screens without taking over gameplay or chat bindings. */
    public static void registerSearch() {
        net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.AFTER_INIT.register((mc, screen, w, h) -> {
            if (!(screen instanceof com.aurora.client.ui.component.ThemedScreen)
                    || screen instanceof FeatureDetailScreen || screen instanceof ProfileManagerScreen) return;
            net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents.allowKeyPress(screen).register((host, event) -> {
                if (event.key() != com.mojang.blaze3d.platform.InputConstants.KEY_K || !event.hasControlDownWithQuirk()
                        || com.aurora.client.screen.setting.FeatureSetting.hasActiveCapture()) return true;
                com.aurora.client.adapter.NativeUi.setScreen(mc, SplitMenu.globalSearch(host));
                return false;
            });
        });
    }

    private static boolean firstOpen = true;

    /** Only a player opening Aurora should consume the first-run introduction. */
    public static Screen openMenu() {
        if (firstOpen) {
            firstOpen = false;
            if (!com.aurora.client.config.AuroraConfig.loadedFromDisk()) return new SplitMenu(null).settings("General");
        }
        return create();
    }

    public static Screen create() {
        return new SplitMenu(null).detail();
    }

    public static Screen appearance(Screen parent) {
        return new SplitMenu(parent).settings("Appearance");
    }

    public static Screen settings(int page) {
        return new SplitMenu(null).settings(page);
    }

    /** Pre-warms SplitMenu static lookup maps, FeaturePreferences, and default landing page during idle warmup. */
    public static void warmCatalog() {
        SplitMenu.warmCatalog();
    }

    /** Number of inspector pages prepared incrementally during idle title-screen warmup. */
    public static int warmupPageCount() {
        return SplitMenu.pagesForWarmup().size();
    }

    /** Shared detail body width matching {@link FeatureDetailScreen} for exact warmup cache hits. */
    public static int detailBodyWidth(com.aurora.client.ui.util.SplitLayout layout) {
        return FeatureDetailScreen.detailBodyWidth(layout);
    }

    /** Pre-warms SplitMenu sidebar text fits (tabs, category headings, feature &amp; settings rows). */
    public static void warmSidebarText(com.aurora.client.ui.util.SplitLayout layout, net.minecraft.client.gui.Font font) {
        SplitMenu.warmSidebarText(layout, font);
    }

    /** Pre-measures compact layouts and controls for one inspector page during idle title-screen warmup. */
    public static void warmInspectorPage(int index, int detailBodyWidth, int previewHeight, net.minecraft.client.gui.Font font) {
        var pages = SplitMenu.pagesForWarmup();
        if (index >= 0 && index < pages.size()) {
            pages.get(index).prepare(detailBodyWidth, previewHeight, font);
        }
    }

    /** Resets cached inspector preview state when leaving a world so state never leaks across sessions. */
    public static void onWorldLeave() {
        InspectorPage.resetAllTransientState();
    }
}
