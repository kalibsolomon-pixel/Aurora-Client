package com.aurora.client.screen.setting;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.InfoHud;
import com.aurora.client.screen.IconCatalog;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.interaction.MinecraftSemanticFeedback;
import com.aurora.client.ui.interaction.SemanticAction;
import com.aurora.client.ui.interaction.SemanticActionControl;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Edits all stored slots, including readings temporarily hidden by a preset. */
public final class InfoOrderSetting extends FeatureSetting {
    private static final int PITCH = 24;
    private static final String HANDLE = IconCatalog.glyph("drag_indicator");
    private static final String UP = IconCatalog.glyph("arrow_upward");
    private static final String DOWN = IconCatalog.glyph("arrow_downward");
    private final AuroraConfig cfg;
    private final InfoHud.Group group;
    private final List<SemanticActionControl> actions = new ArrayList<>();
    private InfoHud.Row[] rows;
    private int order, selected = -1, dragging = -1, target, rowTop;
    private int fittedWidth = -1, fittedStyle;
    private String[] labels;

    public InfoOrderSetting(AuroraConfig cfg, InfoHud.Group group) {
        super("Row order");
        this.cfg = cfg;
        this.group = group;
        refresh();
        for (int i = 0; i < rows.length; i++) {
            final int row = i;
            for (int step = -1; step <= 1; step += 2) {
                final int delta = step;
                actions.add(new SemanticActionControl(SemanticAction.button(
                        Component.literal(step < 0 ? "Move up" : "Move down"),
                        () -> Component.literal(rows[row].label), null,
                        () -> !isDisabled() && row + delta >= 0 && row + delta < rows.length,
                        () -> move(row, row + delta)), MinecraftSemanticFeedback.INSTANCE, null,
                        SemanticActionControl.PointerRouting.MANUAL));
            }
        }
        description("Drag a row or select it and press Ctrl+Up or Ctrl+Down. Hidden readings keep their places.");
    }

    private void refresh() {
        if (rows != null && order == group.order(cfg)) return;
        order = group.order(cfg);
        rows = InfoHud.ordered(group, order);
        fittedWidth = -1;
    }

    private void move(int from, int to) {
        int next = InfoHud.move(group, group.order(cfg), from, to);
        if (next == group.order(cfg)) return;
        group.order(cfg, next);
        selected = to;
        refresh();
        AuroraConfig.save();
    }

    @Override public List<SemanticActionControl> interactionControls() { return actions; }
    @Override public int baseHeight() { return rows.length * PITCH + PITCH; }
    @Override public void render(GuiGraphicsExtractor g, int x, int y, int w, int mx, int my) {
        rowTop = y;
        refresh();
        var font = Minecraft.getInstance().font;
        int ink = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
        int accent = MaterialSurface.color(ThemeToken.ACCENT);
        int style = AuroraFontRenderer.styleKey();
        if (w != fittedWidth || style != fittedStyle) {
            fittedStyle = style;
            fittedWidth = w;
            labels = new String[rows.length + 1];
            for (int i = 0; i < rows.length; i++)
                labels[i] = AuroraFontRenderer.ellipsize(font, rows[i].label, Math.max(0, w - 88), 0);
            labels[rows.length] = AuroraFontRenderer.ellipsize(font, "Drag or Ctrl + Up / Down", w - 16, 0);
        }
        renderLabelWithTooltip(g, labels[rows.length], x + 8, AuroraFontRenderer.textY(font, y, PITCH), ink, mx, my);
        for (int i = 0; i < rows.length; i++) {
            int top = y + (i + 1) * PITCH;
            boolean current = i == selected && getFocused() == this;
            MaterialIconRenderer.drawIcon(g, font, HANDLE, x + 17, top + 12, 14, current ? accent : ink);
            g.text(font, labels[i], x + 31, AuroraFontRenderer.textY(font, top, PITCH), current ? accent : ink, false);
            if (dragging >= 0 && i == target) {
                int line = top + (target > dragging ? PITCH - 1 : 0);
                g.fill(x + 8, line, x + w - 8, line + 1, accent);
            }
            for (int j = 0; j < 2; j++) {
                var action = actions.get(i * 2 + j);
                int left = x + w - 54 + j * PITCH;
                action.setBounds(left, top, PITCH, PITCH);
                action.updatePointer(mx, my);
                boolean active = action.action().enabled();
                boolean hover = action.isFocused() || action.isMouseOver(mx, my);
                MaterialSurface.field(g, left + 1, top + 1, 22, 22, MaterialSurface.fieldRadius(), hover ? 1 : 0, !active);
                MaterialIconRenderer.drawIcon(g, font, j == 0 ? UP : DOWN, left + 12, top + 12, 14,
                        !active ? MaterialSurface.color(ThemeToken.ON_BACKGROUND_MUTED) : hover ? accent : ink);
            }
        }
    }

    @Override public boolean mouseClicked(double mx, double my, int button, int x, int y, int w) {
        if (button != 0 || isDisabled() || my < y + PITCH) return false;
        int row = (int) ((my - y) / PITCH) - 1;
        if (row >= rows.length) return false;
        requestFocus();
        rowTop = y;
        selected = row;
        if (mx >= x + w - 54)
            return actions.get(row * 2 + (mx >= x + w - 30 ? 1 : 0)).activateFromPointer(mx, my, button);
        dragging = target = row;
        return true;
    }

    @Override public boolean mouseDragged(double mx, double my, int button, double dx, double dy, int x, int y, int w) {
        if (dragging < 0) return false;
        // FeatureDetailScreen supplies absolute pointer coordinates but no row origin on drag.
        target = dropIndex(my, rowTop, rows.length);
        return true;
    }

    static int dropIndex(double mouseY, int rowY, int count) {
        return Math.max(0, Math.min(count - 1, (int) ((mouseY - rowY) / PITCH) - 1));
    }

    @Override public boolean mouseReleased(double mx, double my, int button) {
        if (dragging < 0) return false;
        if (!isDisabled()) move(dragging, dropIndex(my, rowTop, rows.length));
        dragging = -1;
        return true;
    }

    @Override public boolean onKeyPress(KeyEvent key) {
        if (selected < 0 || dragging >= 0 || !key.hasControlDownWithQuirk()) return false;
        if (key.key() != InputConstants.KEY_UP && key.key() != InputConstants.KEY_DOWN) return false;
        move(selected, selected + (key.key() == InputConstants.KEY_UP ? -1 : 1));
        return true;
    }

    @Override public void onInteractionAvailabilityChanged(boolean available) {
        if (!available) onDetailScreenClose();
    }

    @Override public void onDetailScreenClose() {
        dragging = selected = -1;
        releaseFocus();
    }
}
