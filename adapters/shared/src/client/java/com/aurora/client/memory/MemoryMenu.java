package com.aurora.client.memory;

import com.aurora.client.screen.IconCatalog;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.util.AuroraTheme;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;

import java.util.List;

/** The editor's pop-up list: a setting's choices, or what can be done with a key. One is open at a time. */
final class MemoryMenu {
    private static final int ROW = 14, PAD = 3, INDENT = 16;

    /** One line; {@code action} runs after the menu has closed. */
    record Item(String label, boolean checked, boolean enabled, Runnable action) {
        Item(String label, Runnable action) { this(label, false, true, action); }
        Item(String label, boolean checked, Runnable action) { this(label, checked, true, action); }
    }

    private List<Item> items = List.of();
    private String[] fitted = {};
    private int x, y, w, h, scroll, shown, hot = -1;
    private int lastX = Integer.MIN_VALUE, lastY = Integer.MIN_VALUE;

    boolean isOpen() { return !items.isEmpty(); }

    void close() { items = List.of(); }

    /** Opens under the box at {@code ax, ay}, or over it where there is more room. */
    void open(Font font, List<Item> choices, int ax, int ay, int aw, int ah, int screenW, int screenH) {
        items = List.copyOf(choices);
        int widest = 0;
        for (Item item : items) widest = Math.max(widest, font.width(item.label()));
        w = Math.min(screenW - 4, Math.max(aw, widest + INDENT + 10));
        int below = screenH - ay - ah - 4, above = ay - 4;
        int full = items.size() * ROW + 2 * PAD;
        boolean up = full > below && above > below;
        shown = Math.clamp((Math.max(up ? above : below, ROW + 2 * PAD) - 2 * PAD) / ROW, 1, items.size());
        h = shown * ROW + 2 * PAD;
        x = Math.clamp(ax + aw - w, 2, Math.max(2, screenW - w - 2));
        if (aw <= 1) x = Math.clamp(ax, 2, Math.max(2, screenW - w - 2));
        y = Math.clamp(up ? ay - h - 1 : ay + ah + 1, 2, Math.max(2, screenH - h - 2));
        fitted = new String[items.size()];
        hot = -1;
        for (int i = 0; i < fitted.length; i++) {
            fitted[i] = AuroraFontRenderer.ellipsize(font, items.get(i).label(), w - INDENT - 6, 1);
            if (items.get(i).checked() && hot < 0) hot = i;
        }
        scroll = Math.clamp(hot - shown / 2, 0, items.size() - shown);
        lastX = Integer.MIN_VALUE;
    }

    private int at(double mx, double my) {
        if (mx < x || mx >= x + w || my < y + PAD || my >= y + PAD + shown * ROW) return -1;
        return scroll + (int) (my - y - PAD) / ROW;
    }

    void render(GuiGraphicsExtractor g, Font font, int mx, int my) {
        if (!isOpen()) return;
        // The pointer only takes the highlight from the keyboard by moving.
        if (mx != lastX || my != lastY) {
            int over = at(mx, my);
            if (over >= 0 || lastX != Integer.MIN_VALUE) hot = over;
            lastX = mx;
            lastY = my;
        }
        g.nextStratum();
        MaterialSurface.floating(g, x, y, w, h, MaterialSurface.CARD_RADIUS, 1f);
        for (int i = 0; i < shown; i++) {
            int index = scroll + i, top = y + PAD + i * ROW;
            Item item = items.get(index);
            if (index == hot && item.enabled()) MaterialSurface.selection(g, x + PAD, top, w - 2 * PAD, ROW, MaterialSurface.FIELD_RADIUS, false, 1f);
            int ink = MaterialSurface.color(item.enabled() ? ThemeToken.ON_SURFACE : ThemeToken.ON_BACKGROUND_MUTED);
            if (item.checked()) MaterialIconRenderer.drawIcon(g, font, IconCatalog.glyph("check"), x + INDENT / 2f + 1, top + ROW / 2f, 9, ink);
            g.text(font, fitted[index], x + INDENT, AuroraFontRenderer.textY(font, top, ROW), ink, false);
        }
        if (shown < items.size()) {
            float track = h - 2f * PAD, thumb = track * shown / items.size();
            RenderUtil.drawRoundedRectAA(g, x + w - 3, y + PAD + (track - thumb) * scroll / (items.size() - shown), 1.5f, thumb, AuroraTheme.RADIUS,
                    MaterialSurface.color(ThemeToken.ON_BACKGROUND_MUTED));
        }
    }

    /** While open the menu takes every click; one outside it closes it. */
    boolean mouseClicked(double mx, double my) {
        if (!isOpen()) return false;
        int index = at(mx, my);
        if (index >= 0) pick(index);
        else if (mx < x || mx >= x + w || my < y || my >= y + h) close();
        return true;
    }

    boolean mouseScrolled(double vertical) {
        if (!isOpen()) return false;
        scroll = Math.clamp(scroll - (int) Math.signum(vertical), 0, items.size() - shown);
        lastX = Integer.MIN_VALUE + 1;
        return true;
    }

    boolean keyPressed(KeyEvent event) {
        if (!isOpen()) return false;
        switch (event.key()) {
            case InputConstants.KEY_ESCAPE -> close();
            case InputConstants.KEY_DOWN -> step(1);
            case InputConstants.KEY_UP -> step(-1);
            default -> { if (event.isSelection() && hot >= 0) pick(hot); }
        }
        return true;
    }

    private void step(int by) {
        int next = hot < 0 && by < 0 ? items.size() : hot;
        for (int i = 0; i < items.size(); i++) {
            next = Math.floorMod(next + by, items.size());
            if (items.get(next).enabled()) break;
        }
        hot = next;
        scroll = Math.clamp(scroll, Math.max(0, hot - shown + 1), Math.min(hot, items.size() - shown));
    }

    void pickLast() { if (isOpen()) pick(items.size() - 1); }

    private void pick(int index) {
        Item item = items.get(index);
        if (!item.enabled()) return;
        close();
        net.minecraft.client.gui.components.AbstractWidget.playButtonClickSound(Minecraft.getInstance().getSoundManager());
        item.action().run();
    }
}
