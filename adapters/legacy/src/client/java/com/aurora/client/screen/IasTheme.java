package com.aurora.client.screen;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.health.MixinHealth;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.component.ToggleSwitch;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.AuroraFontRenderer.Role;
import com.aurora.client.ui.util.MaterialIconRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSelectionList;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.PlayerSkinWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

/** Presentation only. IAS retains its widgets, callbacks, narration and account state. */
public final class IasTheme {
    public interface Host extends ThemedScreen {
        @Override default boolean unifiedTheme() {
            return AuroraConfig.get().customTitleScreen && !MixinHealth.failed("IasScreenMixin")
                    && !MixinHealth.failed("IasSkinMixin")
                    && !MixinHealth.failed("IasEntryMixin") && !MixinHealth.failed("IasFieldMixin");
        }
        @Override default boolean parentGlassOnly() { return unifiedTheme(); }
        @Override default boolean splitInspector() { return true; }
    }

    public static boolean active(Screen screen) {
        return screen instanceof Host host && host.unifiedTheme();
    }

    public static boolean active() {
        return active(NativeUi.screen(Minecraft.getInstance()));
    }

    public static boolean accountList(Object widget) {
        return widget.getClass().getName().equals("ru.vidtu.ias.screen.AccountList") && active();
    }

    public static String key(Component label) {
        return label.getContents() instanceof TranslatableContents text ? text.getKey() : "";
    }

    public static boolean primary(Component label) {
        return switch (key(label)) {
            case "ias.accounts.login", "ias.accounts.add", "ias.add.microsoft", "ias.microsoft.password", "gui.done" -> true;
            default -> false;
        };
    }

    public static boolean destructive(Component label) {
        return switch (key(label)) {
            case "ias.accounts.delete", "ias.delete", "ias.microsoft.plain" -> true;
            default -> false;
        };
    }

    public static void checkbox(GuiGraphicsExtractor g, Checkbox box, ToggleSwitch toggle, int mx, int my) {
        var font = Minecraft.getInstance().font;
        int x = box.getX(), y = box.getY(), h = box.getHeight();
        toggle.disabled(!box.active).focusedVisual(box.isFocused()).renderOverlay(g, x, y + (h - 14) / 2f, 28, 14, mx, my);
        String label = AuroraFontRenderer.ellipsize(font, box.getMessage().getString(), box.getWidth() - 34, 0);
        g.text(font, label, x + 34, AuroraFontRenderer.textY(font, y, h), MaterialSurface.color(ThemeToken.ON_BACKGROUND), false);
    }

    private static final Component EMPTY = Component.translatable("aurora.ias.empty");
    private static final Component NO_MATCHES = Component.translatable("aurora.ias.no_matches");
    private final int x, y, w, h;
    private final boolean manager, settings, login;
    private AbstractSelectionList<?> list;
    private EditBox search;
    private Component heading;
    private String title;
    private int headingStyle;

    public IasTheme(Screen screen) {
        String type = screen.getClass().getSimpleName();
        manager = type.equals("AccountScreen");
        settings = type.equals("ConfigScreen");
        login = type.equals("LoginPopupScreen") || type.equals("MicrosoftPopupScreen");
        boolean crypt = type.equals("MicrosoftCryptPopupScreen");
        w = Math.min(screen.width - 12, manager ? 396 : settings ? 460 : login ? 348 : 242);
        h = Math.min(screen.height - 12, manager || settings ? 298 : login ? 216 : crypt ? 192 : 134);
        x = (screen.width - w) / 2;
        y = (screen.height - h) / 2;
        if (manager) layoutManager(screen);
        else if (settings) layoutSettings(screen);
        else layoutDialog(screen);
    }

    private void layoutManager(Screen screen) {
        int index = 0;
        int column = (w - 44) / 3;
        for (var child : screen.children()) {
            if (child instanceof EditBox field) {
                search = field;
                field.setRectangle(170, 21, x + (w - 170) / 2, y + 32);
            } else if (child instanceof PlayerSkinWidget skin) {
                skin.setPosition(x + 25, y + (h - 120) / 2 - 6);
            } else if (child instanceof AbstractSelectionList<?> accounts && accountList(accounts)) {
                list = accounts;
                list.updateSizeAndPosition(w - 144, h - 132, x + 128, y + 62);
            } else if (child instanceof Button button && index < 6) {
                // IAS creates adjacent pairs (Login/Offline, Edit/Delete, Add/Back).
                button.setRectangle(column, 22, x + 16 + index / 2 * (column + 6), y + h - 60 + index % 2 * 26);
                index++;
            }
        }
    }

    private void layoutSettings(Screen screen) {
        int inner = w - 32, label = inner / 3, field = inner / 6;
        for (var child : screen.children()) {
            if (!(child instanceof AbstractWidget widget)) continue;
            if ("gui.done".equals(key(widget.getMessage()))) {
                widget.setRectangle(160, 22, x + w / 2 - 80, y + h - 34);
                continue;
            }
            // Preserve IAS's nine rows. Allocate the two coordinate fields equally on every row.
            int row = (widget.getY() - 20) / 24;
            int left = x + 16, top = y + 34 + row * 25;
            if (widget instanceof Checkbox) {
                boolean second = widget.getX() > 5;
                widget.setRectangle(row < 5 ? label - 6 : inner / 2 - 6, 20, left + (second ? inner / 2 : 0), top);
            } else if (widget instanceof EditBox) {
                boolean second = key(widget.getMessage()).endsWith(".y");
                widget.setRectangle(field - 5, 20, left + label + (second ? field : 0), top);
            } else if (widget instanceof Button) {
                int start = label + (row < 4 ? 2 * field : 0);
                widget.setRectangle(inner - start, 20, left + start, top);
            }
        }
    }

    private void layoutDialog(Screen screen) {
        int center = screen.width / 2;
        for (var child : screen.children()) {
            if (child instanceof Button button) {
                int width = button.getWidth();
                if (width == 150) button.setRectangle(200, 20, center - 100, button.getY());
                else if (width == 74) button.setRectangle(97, 20, center + (button.getX() < center ? -100 : 3), button.getY());
                else if (width == 20) button.setRectangle(32, 20, center + 85, button.getY());
            } else if (child instanceof EditBox field && field.getWidth() == 148) {
                field.setRectangle(194, 20, center - 97, field.getY());
            }
        }
    }

    public boolean login() { return login; }

    public void paint(Screen screen, GuiGraphicsExtractor g) {
        float radius = MaterialSurface.WINDOW_RADIUS;
        GlassSurface.window(g, x, y, w, h, radius, MaterialSurface.frameInset(radius), screen.width, screen.height);
        var font = Minecraft.getInstance().font;
        String fitted = AuroraFontRenderer.ellipsizeRole(font, screen.getTitle().getString(), w - 32, Role.TITLE);
        if (!fitted.equals(title) || headingStyle != AuroraFontRenderer.styleKey()) {
            headingStyle = AuroraFontRenderer.styleKey();
            title = fitted;
            heading = AuroraFontRenderer.role(title, Role.TITLE);
        }
        AuroraFontRenderer.drawCentered(g, font, heading, screen.width / 2,
                AuroraFontRenderer.roleTextY(font, y + 4, 26, Role.TITLE), MaterialSurface.color(ThemeToken.ON_BACKGROUND));
        if (manager && list != null) {
            MaterialSurface.inset(g, x + 16, y + 62, 104, h - 132, MaterialSurface.CARD_RADIUS, false);
            MaterialSurface.inset(g, list.getX(), list.getY(), list.getWidth(), list.getHeight(), MaterialSurface.CARD_RADIUS, false);
            int muted = MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY);
            if (list.getSelected() == null) {
                MaterialIconRenderer.drawIcon(g, font, IconCatalog.glyph("account_circle"), x + 68, y + h / 2f - 4, 34, muted);
            }
            if (list.children().isEmpty()) {
                String hint = (search != null && !search.getValue().isBlank() ? NO_MATCHES : EMPTY).getString();
                AuroraFontRenderer.drawCentered(g, font, AuroraFontRenderer.ellipsize(font, hint, list.getWidth() - 16, 0),
                        list.getX() + list.getWidth() / 2, AuroraFontRenderer.textY(font, list.getY(), list.getHeight()), muted);
            }
        } else if (settings) {
            MaterialSurface.inset(g, x + 10, y + 29, w - 20, 230, MaterialSurface.CARD_RADIUS, false);
        }
    }
}
