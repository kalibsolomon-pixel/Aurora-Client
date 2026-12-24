package com.aurora.client.screen.setting;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.search.SearchMatcher;
import com.aurora.client.search.SearchQueryCache;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Filterable list container used by the Particles settings ({@link ParticleConfigSetting}).
 *
 * <p>A search {@link EditBox} at the top filters the rows below in real
 * time. The rows are a fixed, registry-backed set built once at
 * {@code FeatureRegistry} init and passed in by the caller, so the search
 * bar <b>filters</b> the existing list rather than adding entries (the
 * add-on-typing variant is {@link ItemScaleSetting}'s own thing).
 *
 * <p>Subclasses define how one row matches the prepared query. Particles
 * matches the humanized label or the raw registry id, so {@code "dripping_water"} finds "Dripping
 * Water". An empty query shows all rows.
 *
 * <p>Everything else is type-agnostic and lives here: the themed borderless
 * search field (rendered by {@code EditBoxMixin} on detail screens, glass
 * surface driven pre-dim via {@link #renderGlassPass}), the memoized
 * filtered-list recompute (only on query change — never per frame), the
 * search-band hit-test, and event forwarding to the visible rows.
 */
public abstract class SearchListSetting<T extends FeatureSetting> extends FeatureSetting {

    protected static final int SEARCH_H = 30;
    protected static final int ROW_GAP = 4;

    protected final EditBox searchField;
    protected final List<T> allRows;
    private final SearchQueryCache search = new SearchQueryCache();
    protected List<T> filtered = new ArrayList<>();

    /**
     * C-4 rollout: the visible rows' semantic controls, cached and rebuilt
     * ONLY when the filtered set actually changes (a query keystroke) —
     * never per frame. Swapped as a FRESH instance so the owning screen's
     * identity-based dynamic-set diff sees the change; the controls
     * themselves are the rows' own long-lived instances.
     */
    private List<com.aurora.client.ui.interaction.SemanticActionControl> rowControls = java.util.List.of();
    private boolean rowControlsDirty = true;

    protected SearchListSetting(String label, List<T> rows, String searchHint) {
        super(label);
        this.allRows = rows;
        Font font = Minecraft.getInstance().font;
        this.searchField = new EditBox(font, 0, 0, 150, 18, Component.literal(label));
        this.searchField.setHint(Component.literal(searchHint));
        // Disable the vanilla border — we draw our own hi-res AA rounded
        // outline on top (EditBoxMixin's themed rendering) so the vanilla
        // hairline border doesn't double-stroke behind it.
        this.searchField.setBordered(false);
        this.searchField.setTextColor(AuroraTheme.IOS_LABEL);
        // No responder needed — we re-read the query each render/click frame
        // so the filtered list always matches the live text. Keeping a
        // responder would just duplicate work on every keystroke.
        recomputeFiltered();
    }

    /**
     * Each time the detail screen (re)opens, focus the search field and
     * claim global key focus so the player can start typing immediately
     * without an extra click. This pairs with {@link #onDetailScreenClose()},
     * which wipes the previous query so reopening always starts clean.
     */
    @Override
    public void onDetailScreenOpen() {
        searchField.setValue("");
        searchField.setFocused(true);
        searchField.moveCursorToEnd(false);
        requestFocus();
        // Force the filtered list to rebuild against the now-empty query,
        // otherwise recomputeFiltered() would short-circuit on the last query
        // (still holding the pre-close value) and the list wouldn't match
        // the cleared text field on the first open frame.
        search.clear();
        recomputeFiltered();
    }

    /**
     * Wipe the query and drop focus when the detail screen closes. Without
     * this, the long-lived {@link EditBox} instance keeps its text across
     * open/close cycles — so the next open would show the player's previous
     * search instead of an empty field. We also clear the cached query
     * so the next {@link #recomputeFiltered()} actually rebuilds the list.
     */
    @Override
    public void onDetailScreenClose() {
        searchField.setValue("");
        searchField.setFocused(false);
        searchField.moveCursorToEnd(false);
        releaseFocus();
        search.clear();
        filtered.clear();
        rowControlsDirty = true;
    }

    /** True if this row matches the query (the shared {@link com.aurora.client.search.SearchMatcher}; empty matches all). */
    protected abstract boolean matches(T row, SearchMatcher.Query query);

    protected final void invalidateFilter() { search.clear(); }

    protected final void recomputeFiltered() {
        if (!search.update(searchField.getValue(), SearchMatcher.configuredTolerance())) return;
        var query = search.query();
        filtered.clear();
        for (T row : allRows) {
            if (matches(row, query)) filtered.add(row);
        }
        rowControlsDirty = true;
    }

    /**
     * C-4: the filtered rows' controls in visual order (Tab order == row
     * order), rebuilt only on a real refilter. The rows are long-lived
     * fixed-set instances, so the controls are stable across refilters;
     * only membership changes.
     */
    @Override
    public java.util.List<com.aurora.client.ui.interaction.SemanticActionControl> interactionControls() {
        if (rowControlsDirty) {
            java.util.List<com.aurora.client.ui.interaction.SemanticActionControl> fresh =
                    new ArrayList<>();
            fresh.addAll(fixedHeaderControls());
            for (T row : filtered) {
                fresh.addAll(row.interactionControls());
            }
            rowControls = fresh; // fresh instance — the host diff sees the swap
            rowControlsDirty = false;
        }
        return rowControls;
    }

    /** Plural noun used in the no-results state ({@code No <things> match “<query>”}). */
    protected String emptyStateThings() { return "items"; }

    @Override
    public int baseHeight() {
        recomputeFiltered();
        int h = fixedHeaderHeight();
        if (filtered.isEmpty()) return h + com.aurora.client.ui.component.ListStateView.COMPACT_HEIGHT;
        for (T row : filtered) {
            h += row.height() + ROW_GAP;
        }
        h -= ROW_GAP; // no trailing gap
        return h;
    }

    /** A row boundary: the bottom of the last whole row that ends within {@code limit}. */
    @Override
    public int restCut(int limit, int width) {
        recomputeFiltered();
        int cut = -1, y = fixedHeaderHeight();
        for (T row : filtered) {
            int bottom = y + row.height();
            if (bottom > limit) break;
            cut = bottom;
            y = bottom + ROW_GAP;
        }
        return cut;
    }

    /** No description on this container — height equals base height. */
    @Override
    public int height() { return baseHeight(); }

    /**
     * Pre-dim surface (§6 convention 6): drives the search field's own glass
     * pass (EditBoxMixin carries the frame-stamp scheme), positioned from
     * the row geometry the screen passes — the same rect render computes.
     */
    @Override
    public void renderGlassPass(GuiGraphicsExtractor ctx, int x, int y, int width) {
        if (!isHeaderPinned()) renderFixedHeaderGlass(ctx, x, y, width);
        int rowY = y + fixedHeaderHeight();
        for (T row : filtered) {
            int h = row.height();
            if (hostBand().intersects(x, rowY, width, h)) row.renderGlassPass(ctx, x, rowY, width);
            rowY += h + ROW_GAP;
        }
    }

    @Override public int fixedHeaderHeight() { return 30; }

    @Override public void renderFixedHeaderGlass(GuiGraphicsExtractor ctx, int x, int y, int width) {
        if (!com.aurora.client.ui.component.GlassSurface.passOpen()) return; // legacy frame order
        searchField.setX(x + 12);
        searchField.setY(y + 6);
        searchField.setWidth(width - 24);
        if (searchField instanceof com.aurora.client.ui.component.GlassEditBox glass) {
            glass.aurora$renderGlassPass(ctx);
        }
    }

    @Override
    public void render(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        recomputeFiltered();

        if (!isHeaderPinned()) renderFixedHeader(ctx, x, y, width, mouseX, mouseY);

        if (filtered.isEmpty()) {
            var band = FeatureSetting.hostBand();
            int stateY = Math.max(y + fixedHeaderHeight(), band.y);
            int stateH = Math.max(com.aurora.client.ui.component.ListStateView.COMPACT_HEIGHT, band.yEnd() - stateY);
            com.aurora.client.ui.component.ListStateView.render(ctx, Minecraft.getInstance().font,
                    x, stateY, width, stateH,
                    com.aurora.client.ui.component.ListStateView.noResults(emptyStateThings(), searchField.getValue()));
            return;
        }

        // 2. Filtered rows. The container's bottom is computed ONCE —
        // calling baseHeight() inside the loop would re-sum every row's
        // height per iteration (the O(rows²) shape §10 warns about; rows
        // are memoized so it was cheap-but-quadratic even at Particles'
        // ~100 rows).
        int contentBottom = y + baseHeight();
        int currentY = y + fixedHeaderHeight();
        for (T row : filtered) {
            int h = row.height();
            var band = FeatureSetting.hostBand();
            if (currentY + h > band.y && currentY < Math.min(contentBottom, band.yEnd())) {
                row.render(ctx, x, currentY, width, mouseX, mouseY);
            } else {
                for (var control : row.interactionControls()) control.setAvailable(false);
            }
            currentY += h + ROW_GAP;
        }
    }

    @Override public void renderFixedHeader(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        Font tr = Minecraft.getInstance().font;
        // 1. Search bar — the themed background, centered text, and
        // outline are all drawn by EditBoxMixin (which fully replaces
        // the vanilla EditBox render on FeatureDetailScreen), so we
        // just position the field and let it render itself.
        int searchW = width - 24;
        searchField.setX(x + 12);
        searchField.setY(y + 6);
        searchField.setWidth(searchW);
        searchFrame = com.aurora.client.ui.component.GlassSurface.frame();
        NativeGui.render(searchField, ctx, mouseX, mouseY, 0f);

    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button, int rowX, int rowY, int rowWidth) {
        recomputeFiltered();

        // Search bar hit-test — the field's EXACT painted rect (C-8: the
        // field renders at rowY+6 with height 18, i.e. [rowY+6, rowY+24);
        // the old [rowY+5, rowY+25) band was 2px taller than the painted
        // field). Half-open: the bottom edge row is not part of the field.
        if (mouseY >= searchField.getY() && mouseY < searchField.getY() + searchField.getHeight()) {
            int searchW = rowWidth - 24;
            if (mouseX >= rowX + 12 && mouseX < rowX + 12 + searchW) {
                searchField.setFocused(true);
                requestFocus();
                return true;
            }
            searchField.setFocused(false);
        }

        // Row hit-tests
        int currentY = rowY + fixedHeaderHeight();
        for (T row : filtered) {
            int h = row.height();
            if (mouseY >= currentY && mouseY < currentY + h) {
                if (row.mouseClicked(mouseX, mouseY, button, rowX, currentY, rowWidth)) {
                    return true;
                }
            }
            currentY += h + ROW_GAP;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button,
                                double deltaX, double deltaY,
                                int rowX, int rowY, int rowWidth) {
        // Forward to ALL rows — inner settings that drag (sliders / color
        // pads) use their own `dragging` flag to decide whether to handle
        // the event, so no Y-bounds check is needed. The screen passes
        // rowY=0 here (it only tracks the outermost setting), so bounds
        // checks would be wrong anyway. Mirrors ItemScaleSetting's approach.
        for (T row : filtered) {
            if (row.mouseDragged(mouseX, mouseY, button, deltaX, deltaY, rowX, rowY, rowWidth)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        for (T row : allRows) {
            if (row.mouseReleased(mouseX, mouseY, button)) return true;
        }
        return false;
    }

    @Override
    public boolean onKeyPress(net.minecraft.client.input.KeyEvent _kev) {
        if (searchField != null && searchField.isFocused()) {
            // C-8 Escape rule (the pack browser's canonical text-field
            // contract): Escape while typing UNFOCUSES the field and is
            // consumed — vanilla EditBox does not consume Escape, so the
            // pre-C-8 fall-through closed the whole screen on the first
            // press. The second press (no active field) reaches the screen.
            if (_kev.key() == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) {
                searchField.setFocused(false);
                releaseFocus();
                return true;
            }
            if (searchField.keyPressed(_kev)) {
                return true;
            }
        }
        // Delegate to active focused embedded setting (slider / color pad)
        FeatureSetting f = FeatureSetting.getFocused();
        if (f != null && f != this) {
            return f.onKeyPress(_kev);
        }
        return false;
    }

    @Override
    public boolean onCharTyped(net.minecraft.client.input.CharacterEvent _ev) {
        if (searchField != null && searchField.isFocused()) {
            if (searchField.charTyped(_ev)) {
                return true;
            }
        }
        return false;
    }
    private long searchFrame = Long.MIN_VALUE;
    @Override public boolean resumeSearch(net.minecraft.client.input.CharacterEvent event) {
        var band = FeatureSetting.hostBand();
        long frame=com.aurora.client.ui.component.GlassSurface.frame();
        if (isDisabled() || searchFrame < frame-1
                || (!isHeaderPinned() && !band.intersects(searchField.getX(),searchField.getY(),searchField.getWidth(),searchField.getHeight()))) return false;
        searchField.setFocused(true);
        requestFocus();
        return searchField.charTyped(event);
    }

}
