package com.aurora.client.screen;

import com.aurora.client.config.AuroraConfig;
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

/** Opt in only the vanilla server and world flows reached from the title menu. */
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

    public static boolean flatLabels() {
        return flatLabels;
    }

    public static void beginFrame(Screen screen) {
        flatLabels = applies(screen);
        if (backdrop != null && !flatLabels) {
            backdrop.dispose();
            backdrop = null;
        }
    }

    public static void background(GuiGraphicsExtractor g, Screen screen) {
        if (backdrop == null) backdrop = new MenuAtmosphere();
        backdrop.draw(g, screen.width, screen.height);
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
        if (screen instanceof ManageServerScreen || screen instanceof DirectJoinServerScreen
                || screen instanceof EditWorldScreen) {
            int w = Math.min(228, screen.width - 16);
            int h = screen instanceof EditWorldScreen ? screen.height - 12 : Math.min(screen instanceof DirectJoinServerScreen ? 142 : 206, screen.height - 12);
            MaterialSurface.cached(g, (screen.width - w) / 2, (screen.height - h) / 2, w, h,
                    MaterialSurface.WINDOW_RADIUS, MaterialSurface.color(ThemeToken.MATERIAL_PANEL),
                    MaterialSurface.color(ThemeToken.MATERIAL_BORDER), 0, false);
            if (screen instanceof ManageServerScreen || screen instanceof DirectJoinServerScreen) {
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
                : MaterialSurface.color(tab.isHoveredOrFocused() ? ThemeToken.ON_BACKGROUND : ThemeToken.ON_BACKGROUND_SECONDARY);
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

    public static boolean primary(Screen screen, Component message) {
        return message.getContents() instanceof TranslatableContents text && switch (text.getKey()) {
            case "selectServer.select", "selectWorld.select",
                    "addServer.add", "selectWorld.edit.save", "gui.done" -> true;
            case "selectServer.add" -> screen instanceof JoinMultiplayerScreen join && join.getServers().size() == 0;
            case "selectWorld.create" -> screen instanceof CreateWorldScreen;
            default -> false;
        };
    }
}
