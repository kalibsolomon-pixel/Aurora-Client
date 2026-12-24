package com.aurora.client.screen;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.screen.setting.FeatureSetting;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ScrollbarChrome;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.component.WindowPose;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.ui.util.UiDensity;
import com.aurora.client.ui.util.WindowMotion;
import com.aurora.client.util.SmoothScroll;
import com.mojang.blaze3d.platform.InputConstants;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Consumer;

/**
 * Searchable browser over every bundled Material Symbols icon (Profiles
 * refresh, 2026-11-12). Returns the chosen icon's name; the
 * {@link ColorPickerScreen} shape: {@code (parent, title, initial, onApply)}.
 *
 * <p>Thousands of icons, so the grid is virtual: only the rows inside the
 * viewport draw, and new glyphs rasterize under
 * {@link MaterialIconRenderer#drawIconBudgeted}'s per-frame budget (a small
 * placeholder shows until a glyph is ready). Search results are memoized by
 * {@link IconCatalog#search}.
 */
public class IconPickerScreen extends NativeGui.ScreenBase implements ThemedScreen {
    /** The window owns the one backdrop capture; its buttons use cached faces. */
    @Override public boolean parentGlassOnly() { return true; }

    private static final int CELL = 30;
    private static final int GAP = 4;
    private static final int STEP = CELL + GAP;
    private static final float ICON_EM = 16f;

    private final ColorPickerScreen.PickerReturn destination;
    private final Consumer<String> onApply;
    private String selected;

    private int panelX, panelY, panelW, panelH;
    private int gridX, gridY, gridW, gridH, cols;
    private int footerY;
    private EditBox searchField;
    private final SmoothScroll scroll = new SmoothScroll(20.0).boundedMotion().rubberBand();
    private final WindowMotion windowMotion = new WindowMotion();
    private boolean firstInit = true;
    private ButtonWidget applyButton;
    private int defaultX;
    private int titleCount = -1, titleWidth = -1;
    private String titleText = "";
    private boolean keyboardFocusGrid = false;

    public IconPickerScreen(Screen parent, String title, String initialIcon, Consumer<String> onApply) {
        super(Component.literal(title));
        this.destination = new ColorPickerScreen.PickerReturn(parent);
        this.onApply = onApply;
        this.selected = initialIcon == null ? "" : initialIcon;
    }

    @Override
    protected void init() {
        var frame = UiDensity.window(this.width, this.height);
        panelX = frame.x(); panelY = frame.y(); panelW = frame.width(); panelH = frame.height();
        int bh = UiDensity.HEADER_BUTTON_H;
        footerY = panelY + panelH - UiDensity.FRAME_EDGE - bh;
        gridY = panelY + UiDensity.HEADER + UiDensity.HEADER_BODY_GAP;
        gridH = Math.max(STEP, footerY - 10 - gridY);
        int usable = panelW - UiDensity.TITLE_X - UiDensity.scrollRightInset();
        cols = Math.max(1, (usable + GAP) / STEP);
        gridW = cols * STEP - GAP;
        gridX = panelX + UiDensity.TITLE_X + (usable - gridW) / 2;

        String query = searchField != null ? searchField.getValue() : "";
        int searchW = Math.min(180, Math.max(96, panelW / 3));
        searchField = new EditBox(this.font, panelX + panelW - UiDensity.FRAME_EDGE - searchW,
                panelY + UiDensity.headerTop(bh), searchW, bh, Component.literal("Search icons"));
        searchField.setMaxLength(48);
        searchField.setHint(Component.literal("Search icons"));
        searchField.setValue(query);
        searchField.setFocused(true);
        this.addRenderableWidget(searchField);
        this.setFocused(searchField);

        int btnW = Math.min(64, (panelW - UiDensity.FRAME_EDGE * 2 - 12) / 3);
        int applyX = panelX + panelW - UiDensity.FRAME_EDGE - btnW;
        defaultX = applyX - 2 * (btnW + 6);
        this.addRenderableWidget(ButtonWidget.semantic(defaultX, footerY, btnW, bh,
                Component.literal("Default"), "Selects the default icon. Apply to save.", () -> {
                    selected = "";
                    searchField.setValue("");
                    keyboardFocusGrid = false;
                    scroll.set(0);
                }).glassBackground(true));
        this.addRenderableWidget(ButtonWidget.semantic(applyX - 6 - btnW, footerY, btnW, bh,
                Component.literal("Cancel"), "Discards the choice and returns.",
                this::onClose).glassBackground(true));
        applyButton = this.addRenderableWidget(ButtonWidget.semantic(applyX, footerY, btnW, bh,
                Component.literal("Apply"), "Uses the selected icon and returns.", this::apply)
                .glassStyle(Button.GlassStyle.STAINED).primary(true));
        applyButton.active = query.isBlank() || !results().isEmpty();
        searchField.setResponder(text -> {
            keyboardFocusGrid = false;
            scroll.set(0);
            List<IconCatalog.Icon> matches = IconCatalog.search(text);
            applyButton.active = text.isBlank() || !matches.isEmpty();
            if (text.isBlank()) {
                if (!selected.isEmpty()) scrollToSelected();
            } else if (!matches.isEmpty()) selected = matches.get(0).name();
        });
        keyboardFocusGrid = false;
        if (firstInit) {
            firstInit = false;
            windowMotion.beginOpen(System.nanoTime());
        }
        if (!selected.isEmpty()) scrollToSelected();
    }

    private List<IconCatalog.Icon> results() {
        return IconCatalog.search(searchField == null ? "" : searchField.getValue());
    }

    private double maxScroll(int count) {
        int rows = (count + cols - 1) / cols;
        return Math.max(0, rows * STEP - GAP - gridH);
    }

    private void scrollToSelected() {
        List<IconCatalog.Icon> icons = results();
        for (int i = 0; i < icons.size(); i++) {
            if (icons.get(i).name().equals(selected)) {
                double top = (i / cols) * STEP - (gridH - CELL) / 2.0;
                scroll.set(Math.max(0, Math.min(maxScroll(icons.size()), top)));
                return;
            }
        }
    }

    private void apply() {
        if (windowMotion.isClosing() || !applyButton.active) return;
        onApply.accept(selected);
        onClose();
    }

    @Override
    public void onClose() {
        windowMotion.beginClose(System.nanoTime(), AuroraConfig.get().reducedMotion, () ->
                destination.open(this.minecraft));
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        if (GlassSurface.liveWorldBackdrop()) return;
        GlassSurface.renderMenuPanorama(this, g, delta);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta) {
        float radius = MaterialSurface.WINDOW_RADIUS;
        boolean reduced = AuroraConfig.get().reducedMotion;
        float winP = windowMotion.progress(System.nanoTime(), reduced);
        GlassSurface.beginGlassPass();
        boolean glassPosed = WindowPose.push(ctx, panelX + panelW / 2f, panelY + panelH / 2f, winP);
        try {
            GlassSurface.container(ctx, panelX, panelY, panelW, panelH, radius);
        } finally {
            if (glassPosed) ctx.pose().popMatrix();
        }
        GlassSurface.overlayDim(ctx, this.width, this.height);
        boolean winPosed = WindowPose.push(ctx, panelX + panelW / 2f, panelY + panelH / 2f, winP);
        try {
        MaterialSurface.parent(ctx, panelX, panelY, panelW, panelH, radius, MaterialSurface.frameInset(radius), winP);

        String query = searchField.getValue();
        List<IconCatalog.Icon> icons = results();
        double maxScroll = maxScroll(icons.size());
        scroll.reducedMotion(reduced);
        scroll.advance(maxScroll);

        int onBackground = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
        int muted = ThemeManager.color(ThemeToken.ON_BACKGROUND_MUTED);
        ctx.text(this.font, AuroraFontRenderer.role(title(icons.size()), AuroraFontRenderer.Role.TITLE),
                panelX + UiDensity.TITLE_X, AuroraFontRenderer.roleTextY(this.font, panelY + UiDensity.HEADER_TOP, UiDensity.TOOL, AuroraFontRenderer.Role.TITLE),
                onBackground, false);

        // The grid: only the rows the viewport shows.
        float small = MaterialSurface.fieldRadius();
        double offset = scroll.current();
        int firstRow = (int) Math.floor(offset / STEP);
        int lastRow = (int) Math.floor((offset + gridH) / STEP);
        String hovered = null;
        int hoverX = 0, hoverY = 0;
        com.aurora.client.ui.util.MenuScaleContext.enableScissor(ctx, gridX - 2, gridY, gridX + gridW + 2, gridY + gridH);
        float overscroll = scroll.overscrollOffset();
        if (overscroll != 0f) {
            ctx.pose().pushMatrix();
            ctx.pose().translate(0f, -overscroll);
        }
        for (int row = Math.max(0, firstRow); row <= lastRow; row++) {
            int cy = gridY + (int) Math.round(row * STEP - offset);
            for (int col = 0; col < cols; col++) {
                int i = row * cols + col;
                if (i >= icons.size()) break;
                IconCatalog.Icon icon = icons.get(i);
                int cx = gridX + col * STEP;
                boolean isSelected = icon.name().equals(selected);
                boolean hot = mouseX >= cx && mouseX < cx + CELL && mouseY >= cy && mouseY < cy + CELL
                        && mouseY >= gridY && mouseY < gridY + gridH;
                if (hot) {
                    hovered = icon.label();
                    hoverX = cx;
                    hoverY = cy;
                }
                if (isSelected || hot) {
                    MaterialSurface.selection(ctx, cx, cy, CELL, CELL, small, isSelected, hot ? 1f : 0f);
                }
                if ((keyboardFocusGrid || !query.isBlank()) && isSelected) {
                    com.aurora.client.ui.util.RenderUtil.drawRoundedOutlineAA(ctx, cx, cy, CELL, CELL, small, 1f,
                            ThemeManager.withAlpha(MaterialSurface.color(ThemeToken.ACCENT), 0x99));
                }
                int ink = isSelected ? ThemeManager.color(ThemeToken.ACCENT) : onBackground;
                if (!MaterialIconRenderer.drawIconBudgeted(ctx, this.font, icon.glyph(),
                        cx + CELL / 2f, cy + CELL / 2f, ICON_EM, ink)) {
                    ctx.fill(cx + CELL / 2 - 1, cy + CELL / 2 - 1, cx + CELL / 2 + 1, cy + CELL / 2 + 1, muted);
                }
            }
        }
        if (overscroll != 0f) ctx.pose().popMatrix();
        ctx.disableScissor();
        if (icons.isEmpty()) {
            com.aurora.client.ui.component.ListStateView.render(ctx, this.font, gridX, gridY, gridW, gridH,
                    com.aurora.client.ui.component.ListStateView.noResults(
                            "icons", searchField != null ? searchField.getValue() : ""));
        }
        if (maxScroll > 0) {
            double scale = com.aurora.client.ui.util.MenuScaleContext.activeScale();
            int barX = panelX + panelW - UiDensity.FRAME_EDGE - UiDensity.SCROLLBAR_W;
            ScrollbarChrome.track(ctx, barX, gridY, gridH, ThemeToken.ON_BACKGROUND);
            ScrollbarChrome.draw(ctx, barX,
                    ScrollbarChrome.thumb(scroll, gridY, gridH, maxScroll, 20, scale), false, ThemeToken.ON_BACKGROUND);
        }

        // Footer: the selected icon and its name.
        String glyph = applyButton.active ? IconCatalog.glyph(selected) : "";
        int footerText = AuroraFontRenderer.textY(this.font, footerY, UiDensity.HEADER_BUTTON_H);
        int labelX = panelX + UiDensity.TITLE_X;
        if (!glyph.isEmpty() && defaultX - labelX >= 24) {
            MaterialIconRenderer.drawIcon(ctx, this.font, glyph, labelX + 7, footerY + UiDensity.HEADER_BUTTON_H / 2f, 14f,
                    ThemeManager.color(ThemeToken.ACCENT));
            labelX += 20;
        }
        int labelW = Math.max(0, defaultX - 8 - labelX);
        String label = !applyButton.active ? "No matches" : glyph.isEmpty() ? "Default icon" : selected.replace('_', ' ');
        ctx.text(this.font, AuroraFontRenderer.ellipsize(this.font, label, labelW, 0), labelX, footerText,
                ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);

        super.extractRenderState(ctx, mouseX, mouseY, delta);

        FeatureSetting.hoverTooltip(hovered, hovered, hovered == null ? -1000 : hoverX, hoverY, CELL, CELL,
                mouseX, mouseY);
        FeatureSetting.drawPendingTooltip(ctx, panelX, panelY, panelW, panelH);
        } finally {
            if (winPosed) ctx.pose().popMatrix();
        }
    }

    /** The header title with the result count, rebuilt only when the count or width changes. */
    private String title(int count) {
        int width = Math.max(0, searchField.getX() - 12 - (panelX + UiDensity.TITLE_X));
        if (count != titleCount || width != titleWidth) {
            titleCount = count;
            titleWidth = width;
            String counted = count == 1 ? "1 icon" : String.format("%,d icons", count);
            titleText = AuroraFontRenderer.ellipsizeRole(this.font, this.title.getString() + "  ·  " + counted, width, AuroraFontRenderer.Role.TITLE);
        }
        return titleText;
    }

    /** The icon under the pointer, or null. */
    private IconCatalog.Icon iconAt(double mouseX, double mouseY) {
        if (mouseX < gridX || mouseX >= gridX + gridW || mouseY < gridY || mouseY >= gridY + gridH) return null;
        int col = (int) ((mouseX - gridX) / STEP);
        double local = mouseY - gridY + scroll.current();
        int row = (int) (local / STEP);
        if (col >= cols || mouseX - gridX - col * STEP >= CELL || local - row * STEP >= CELL) return null;
        List<IconCatalog.Icon> icons = results();
        int i = row * cols + col;
        return i < icons.size() ? icons.get(i) : null;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (windowMotion.isClosing()) return true;
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            keyboardFocusGrid = false;
            IconCatalog.Icon icon = iconAt(event.x(), event.y());
            if (icon != null) {
                boolean again = icon.name().equals(selected);
                selected = icon.name();
                if (doubleClick && again) apply();
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        scroll.wheel(vertical, STEP * 2, maxScroll(results().size()));
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (windowMotion.isClosing()) return true;
        int key = event.key();
        if (key == InputConstants.KEY_TAB) keyboardFocusGrid = false;
        if (key == InputConstants.KEY_F && event.hasControlDown() && searchField != null) {
            this.setFocused(searchField);
            searchField.setFocused(true);
            searchField.moveCursorToEnd(false);
            keyboardFocusGrid = false;
            return true;
        }
        // Escape unwinds one level: clear non-empty search first, then close screen.
        if (key == InputConstants.KEY_ESCAPE && searchField != null && !searchField.getValue().isEmpty()) {
            searchField.setValue("");
            keyboardFocusGrid = false;
            return true;
        }
        // Arrow-key navigation across the icon grid (Up/Down work even while search is focused;
        // Left/Right work once focus leaves the search field so text cursor editing stays intact).
        boolean searchFocused = searchField != null && searchField.isFocused();
        int dx = !searchFocused && key == InputConstants.KEY_LEFT ? -1
                : !searchFocused && key == InputConstants.KEY_RIGHT ? 1 : 0;
        int dy = key == InputConstants.KEY_UP ? -1
                : key == InputConstants.KEY_DOWN ? 1 : 0;
        if (dx != 0 || dy != 0) {
            List<IconCatalog.Icon> icons = results();
            if (!icons.isEmpty()) {
                int currentIdx = -1;
                for (int i = 0; i < icons.size(); i++) {
                    if (icons.get(i).name().equals(selected)) { currentIdx = i; break; }
                }
                int nextIdx = com.aurora.client.ui.util.GridNav.step(currentIdx, icons.size(), cols, dx, dy);
                if (nextIdx >= 0) {
                    if (searchFocused) searchField.setFocused(false);
                    selected = icons.get(nextIdx).name();
                    keyboardFocusGrid = true;
                    double max = maxScroll(icons.size());
                    double target = com.aurora.client.ui.util.GridNav.revealItem(
                            nextIdx, cols, CELL, GAP, scroll.target(), max, gridH, 8);
                    if (com.aurora.client.config.AuroraConfig.get().reducedMotion) scroll.set(target);
                    else if (target != scroll.target()) scroll.retarget(target, max);
                    return true;
                }
            }
        }
        if ((key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER)
                && (keyboardFocusGrid || searchFocused) && !selected.isEmpty()) {
            // Enter accepts the selection only while it is VISIBLE in the
            // current results: typing a query can filter the selected icon
            // out of the grid, and applying that stale selection would pick
            // an icon the user cannot see among the results shown (the
            // footer names it, but the grid is the choice surface). When it
            // is filtered out, Enter falls through — the search field keeps
            // the key and nothing is applied.
            if (selectionVisibleInResults()) {
                apply();
                return true;
            }
        }
        return super.keyPressed(event);
    }

    /** Whether the current selection is one of the current search results. */
    private boolean selectionVisibleInResults() {
        for (IconCatalog.Icon icon : results()) {
            if (icon.name().equals(selected)) return true;
        }
        return false;
    }

    @Override
    public void removed() {
        super.removed();
    }
}
