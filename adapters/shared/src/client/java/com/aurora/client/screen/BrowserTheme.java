package com.aurora.client.screen;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.TitleBackdrop;
import net.minecraft.client.renderer.Panorama;
import net.minecraft.resources.Identifier;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.MenuAtmosphere;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.TabButton;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DirectJoinServerScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.ManageServerScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.multiplayer.RestrictionsScreen;
import net.minecraft.client.gui.screens.multiplayer.WarningScreen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.EditWorldScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

/** Share the menu panorama, with extra styling only for the server and world flows. */
public final class BrowserTheme {
    private BrowserTheme() {}

    public static boolean applies(Screen screen) {
        return AuroraConfig.get().customTitleScreen && (screen instanceof JoinMultiplayerScreen
                || screen instanceof WarningScreen || screen instanceof RestrictionsScreen
                || screen instanceof SelectWorldScreen || screen instanceof DirectJoinServerScreen
                || screen instanceof ManageServerScreen || screen instanceof ConnectScreen
                || screen instanceof DisconnectedScreen || screen instanceof EditWorldScreen
                || screen instanceof CreateWorldScreen);
    }

    // Vanilla list screens override removed() without calling super. Share one pair of
    // textures across the whole flow and retire them at the first frame outside it.
    public static final int LIST_WIDTH = 308;
    private static MenuAtmosphere backdrop;
    private static boolean flatLabels;
    private static final Panorama panorama = new Panorama();
    private static TitleScenes scenes, previous;
    // A connection can show Polar Ocean before the first visit to the title.
    private static boolean advanceOnReturn;

    public static boolean listScreen(Screen screen) {
        return screen instanceof SelectWorldScreen || screen instanceof JoinMultiplayerScreen;
    }

    private static boolean serverForm(Screen screen) {
        return screen instanceof ManageServerScreen || screen instanceof DirectJoinServerScreen;
    }

    static void leaveTitle() {
        advanceOnReturn = true;
    }

    private static void retirePrevious() {
        if (previous != null) {
            previous.dispose();
            previous = null;
        }
    }

    // Minecraft can attach the level before the join screens finish. These screens
    // still draw menu backgrounds. Portal transitions never request a panorama.
    private static boolean canShowPanorama(Screen screen) {
        return screen != null && (Minecraft.getInstance().level == null
                || screen instanceof ConnectScreen || screen instanceof DisconnectedScreen
                || screen instanceof LevelLoadingScreen || screen instanceof GenericMessageScreen);
    }

    private static boolean useAuroraScene(Screen screen) {
        var cfg = AuroraConfig.get();
        return canShowPanorama(screen) && cfg.customTitleScreen && cfg.customTitleBackdrop == TitleBackdrop.ROTATION;
    }

    public static Identifier panoramaTexture(Screen screen, Identifier fallback) {
        if (scenes == null || !useAuroraScene(screen)) return fallback;
        return scenes.textureOr(previous == null ? fallback : previous.textureOr(fallback));
    }

    /** Keep the title camera wherever Minecraft requests a panorama. The caller owns blur and tint. */
    public static boolean menuPanorama(GuiGraphicsExtractor ctx, Screen screen) {
        if (!useAuroraScene(screen)) return false;
        if (!extractPanorama(ctx, screen)) drawAtmosphere(ctx, screen);
        return true;
    }

    private static boolean extractPanorama(GuiGraphicsExtractor ctx, Screen screen) {
        var cfg = AuroraConfig.get();
        Minecraft minecraft = Minecraft.getInstance();
        if (cfg.customTitleBackdrop == TitleBackdrop.GRADIENT || !canShowPanorama(screen)) return false;
        boolean title = screen instanceof AuroraTitleScreen;
        if (cfg.customTitleBackdrop == TitleBackdrop.ROTATION) {
            // Any menu requesting a panorama can restore the current selection.
            boolean advance = title && advanceOnReturn;
            if (advance || scenes == null) {
                // Keep the last scene visible while the next title visit decodes.
                retirePrevious();
                previous = scenes;
                scenes = new TitleScenes(minecraft.getTextureManager(), advance);
            }
            if (title) advanceOnReturn = false;
            if (scenes.ready()) retirePrevious();
            else if (previous == null || !previous.uploaded()) return false;
        }
        int width = screen.width, height = screen.height;
        boolean spin = !cfg.reducedMotion && minecraft.options.screenEffectScale().get() > 0.0;
        NativeUi.titlePanorama(panorama, ctx, width, height, spin);
        return true;
    }

    static boolean drawPanorama(GuiGraphicsExtractor ctx, Screen screen) {
        if (!extractPanorama(ctx, screen)) return false;
        boolean title = screen instanceof AuroraTitleScreen;
        int width = screen.width, height = screen.height;
        ctx.fill(0, 0, width, height, title ? 0x38040919 : 0x66040919);
        ctx.fillGradient(0, 0, width, title ? 54 : 62, 0x78040919, 0x00040919);
        ctx.fillGradient(0, height - (title ? 44 : 88), width, height, 0x00040919, 0x99040919);
        return true;
    }

    public static boolean flatLabels() {
        return flatLabels;
    }

    public static void beginFrame(Screen screen) {
        flatLabels = applies(screen);
        if (scenes != null && !useAuroraScene(screen)) {
            retirePrevious();
            scenes.dispose();
            scenes = null;
        }
        if (backdrop != null && !flatLabels && (scenes == null || scenes.uploaded())) {
            backdrop.dispose();
            backdrop = null;
        }
    }

    private static void drawAtmosphere(GuiGraphicsExtractor g, Screen screen) {
        if (backdrop == null) backdrop = new MenuAtmosphere();
        backdrop.draw(g, screen.width, screen.height);
    }

    public static void background(GuiGraphicsExtractor g, Screen screen) {
        if (!drawPanorama(g, screen)) drawAtmosphere(g, screen);
        if (screen instanceof CreateWorldScreen) {
            for (var child : screen.children()) {
                if (child instanceof net.minecraft.client.gui.components.CycleButton<?> button
                        && button.getValue() instanceof Boolean && button.getWidth() == 44) {
                    int right = button.getX() + button.getWidth();
                    MaterialSurface.cached(g, right - 310, button.getY(), 310, button.getHeight(),
                            MaterialSurface.CARD_RADIUS, ThemeManager.withAlpha(MaterialSurface.color(ThemeToken.ON_BACKGROUND), 0x10),
                            ThemeManager.withAlpha(MaterialSurface.color(ThemeToken.ON_BACKGROUND), 0x18), 0, false);
                }
            }
        }
        if (serverForm(screen) || screen instanceof EditWorldScreen) {
            int w = Math.min(228, screen.width - 16);
            int h = screen instanceof EditWorldScreen ? screen.height - 12 : Math.min(screen instanceof DirectJoinServerScreen ? 142 : 206, screen.height - 12);
            MaterialSurface.cached(g, (screen.width - w) / 2, (screen.height - h) / 2, w, h,
                    MaterialSurface.WINDOW_RADIUS, MaterialSurface.color(ThemeToken.MATERIAL_PANEL),
                    MaterialSurface.color(ThemeToken.MATERIAL_BORDER), 0, false);
            if (serverForm(screen)) {
                int rule = screen.height / 2 + (screen instanceof DirectJoinServerScreen ? 3 : 36);
                g.fill(screen.width / 2 - 100, rule, screen.width / 2 + 100, rule + 1, MaterialSurface.color(ThemeToken.MATERIAL_BORDER_STRONG));
            }
        }
    }

    public static boolean drawWorldTab(TabButton tab, GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        if (!(com.aurora.client.adapter.NativeUi.screen(mc) instanceof CreateWorldScreen)
                || !AuroraConfig.get().customTitleScreen) return false;
        int cx = tab.getX() + tab.getWidth() / 2;
        String label = AuroraFontRenderer.ellipsize(mc.font, tab.getMessage().getString(), tab.getWidth() - 8, 0);
        int ink = tab.isSelected() ? MaterialSurface.inspectorInk()
                : MaterialSurface.color((tab.isHovered() || tab.isFocused()) ? ThemeToken.ON_BACKGROUND : ThemeToken.ON_BACKGROUND_SECONDARY);
        AuroraFontRenderer.drawCentered(g, mc.font, label, cx,
                AuroraFontRenderer.textY(mc.font, tab.getY(), tab.getHeight()), ink);
        int bottom = tab.getY() + tab.getHeight();
        // The native menu bar draws textured stubs outside the tab strip.
        int left = tab.getX() + tab.getWidth() < mc.getWindow().getGuiScaledWidth() / 2 ? 0 : tab.getX();
        int right = tab.getX() > mc.getWindow().getGuiScaledWidth() / 2
                ? mc.getWindow().getGuiScaledWidth() : tab.getRight();
        g.fill(left, bottom - 2, right, bottom, MaterialSurface.color(ThemeToken.MATERIAL_PANEL));
        g.fill(left, bottom - 1, right, bottom, MaterialSurface.color(ThemeToken.MATERIAL_BORDER));
        if (tab.isSelected() || tab.isFocused()) {
            int half = mc.font.width(label) / 2 + 2;
            g.fill(cx - half, bottom - (tab.isSelected() ? 2 : 1), cx + half, bottom, ink);
        }
        return true;
    }

    public static boolean destructive(Component message) {
        return message.getContents() instanceof TranslatableContents text
                && ("selectWorld.delete".equals(text.getKey()) || "selectServer.delete".equals(text.getKey()));
    }

    private static boolean hasSelection(Screen screen) {
        for (var child : screen.children()) {
            if (child instanceof net.minecraft.client.gui.components.AbstractSelectionList<?> list)
                return list.getSelected() != null;
        }
        return false;
    }

    public static boolean primary(Screen screen, Component message) {
        return message.getContents() instanceof TranslatableContents text && switch (text.getKey()) {
            case "selectServer.select", "selectWorld.select",
                    "addServer.add", "selectWorld.edit.save", "gui.done" -> true;
            case "selectServer.add" -> screen instanceof JoinMultiplayerScreen && !hasSelection(screen);
            case "selectWorld.create" -> screen instanceof CreateWorldScreen
                    || (screen instanceof SelectWorldScreen && !hasSelection(screen));
            default -> false;
        };
    }
}
