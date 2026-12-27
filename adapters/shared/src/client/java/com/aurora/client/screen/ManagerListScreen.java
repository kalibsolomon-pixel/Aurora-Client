package com.aurora.client.screen;

import com.aurora.client.diagnostics.FeatureSample;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.layout.ScreenLayout;
import com.aurora.client.ui.util.ClipBand;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.ScrollbarChrome;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.component.Toast;
import com.aurora.client.ui.component.WindowPose;
import com.aurora.client.ui.interaction.SemanticActionControl;
import com.aurora.client.ui.interaction.SemanticControlHost;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.ListMotion;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.ui.util.UiLayerCache;
import com.aurora.client.ui.util.WindowMotion;
import com.aurora.client.util.ScrollFade;
import com.aurora.client.util.SmoothScroll;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * The shared foundation under Aurora's two "manager list" screens (audit R3):
 * {@link ProfileManagerScreen} and {@link WaypointManagerScreen}, which grew
 * up as line-for-line twins and had drifted into maintaining the same frame
 * twice — worst case R2 Part C, whose scrollbar/thumb code had to be written
 * once per screen ("cross-referenced but independently coded"). Everything
 * the two screens do identically lives here exactly once; everything they do
 * differently is a hook the subclass owns.
 *
 * <h2>What the base owns</h2>
 *
 * <ul>
 *   <li>The frame order — the layering contract (AGENTS.md §6), structural:
 *       glass pass (rows under a tracked scissor, toolbar buttons, inline
 *       editor field) → {@link GlassSurface#overlayDim} → content (title,
 *       empty state, rows) → scrollbar thumb → {@code super.render} → the
 *       subclass's tail (editor + toast, in the screen's own historical
 *       order).</li>
 *   <li>The {@link SmoothScroll} instance (τ = 60 ms, wheel step 30) and the
 *       full R2-C scrollbar treatment: 3px {@code ON_OVERLAY} capsule at
 *       0x30 alpha (0x55 hovered/dragged), grab-where-clicked thumb with the
 *       position pinned during drags. Painting and hit zones are identical
 *       on both screens by construction now.</li>
 *   <li>The inline rename editor ({@code EditBox}) lifecycle: open on row
 *       click, ENTER/KP_ENTER commit, ESCAPE cancel, click-outside commit —
 *       with the <b>apply</b> step left to {@link #applyRename}, and a name
 *       {@link #renameProblem} refuses keeping the editor open with the
 *       message under the field (design language §11.12).</li>
 *   <li>Ellipsis truncation of row names, memoized per raw name (the
 *       per-character {@code font.width()} loop must not run every row,
 *       every frame).</li>
 *   <li>The toolbar's Done button (right) plus a screen-supplied action
 *       button (left); the toast; the flat row fallback and shadow-glow
 *       painters; {@code renderBackground} world-gating; {@code onClose}
 *       (commit → {@link #saveOnClose} → parent) and {@code isPauseScreen}.</li>
 * </ul>
 *
 * <h2>Per-frame cost discipline (the standing scale-check rule)</h2>
 *
 * The frame path fetches the row list <b>once</b> and hands it to every pass.
 * Per-row widget caches are the subclass's own but are
 * reconciled in {@link #reconcileRowCaches} against a <b>set</b>, never a
 * list (the O(rows²) {@code retainAll(List)} bug class fixed in
 * {@code 0a0caaa}); the row loops are O(rows) integer arithmetic with a cheap
 * visibility test. Subclasses adding per-row state must keep those
 * properties — see AGENTS.md §10.
 *
 * <h2>Genuine differences that stayed screen-owned (do not "unify")</h2>
 *
 * <ul>
 *   <li><b>Row glass role:</b> Profile rows are the screen's containers and
 *       take DEPRESSED {@code GlassSurface.container}; Waypoint rows float
 *       over the world and take RAISED {@code GlassSurface.control}. Both
 *       are deliberate §6 rulings, recorded in the rollout table.</li>
 *   <li><b>Tail order:</b> Profile paints the editor above the toast,
 *       Waypoint the toast above the editor. The orders disagree historically;
 *       they are observable only when the last visible row's editor overlaps
 *       the toast band, so each screen keeps its own order in
 *       {@link #paintTail} rather than being forced to match.</li>
 *   <li>Rename apply semantics, the nameFitCache clearing policy, empty-state
 *       text, geometry constants and all row content/actions.</li>
 * </ul>
 *
 * <h2>Why a base class and not another helper</h2>
 *
 * {@code GlassSurface} and {@code SmoothScroll} are shared <i>utilities</i>
 * and stay composition-based; what is duplicated between these two screens
 * is <i>control flow</i> — the render frame itself and the input dispatch —
 * which composition can only absorb by reinventing this class as a lattice
 * of callbacks. A screen template (vanilla's own
 * {@code AbstractContainerScreen} shape) is the honest fit for that.
 */
public abstract class ManagerListScreen<T> extends NativeGui.ScreenBase implements ThemedScreen, LayoutScreen {
    /** The window owns the one backdrop capture; child buttons/rows use cached faces
     *  (a per-button blur tinted each control by whatever sat behind it). */
    @Override public boolean parentGlassOnly() { return true; }
    @Override public boolean splitInspector() { return true; }

    protected final Screen parent;

    /** Toast feedback ("Switched to X", "Copied: …"). */
    private final Toast toast = new Toast();

    /**
     * List scrolling (R2 Part C): τ = 60 ms easing, wheel step 30, and the
     * draggable hover-responsive thumb both manager screens adopted together.
     */
    protected final SmoothScroll scroll = new SmoothScroll(20.0).boundedMotion().rubberBand();
    private final WindowMotion windowMotion = new WindowMotion();
    private final ListMotion listMotion = new ListMotion();
    private final float[] reflowScratch = new float[2];
    private final java.util.Set<Object> liveReflowKeys = new java.util.HashSet<>();
    private boolean firstInit = true;

    protected EditBox nameField;
    private String editingRowId;
    /** Refusal message under the open editor's field (null = the typed name is acceptable); design language §11.12. */
    protected String editorError;

    // Which rows' glass drew this frame (glass pass), so the flat row body
    // is drawn for exactly the rows whose glass declined.
    protected final Map<T, Boolean> rowGlassDrawn = new HashMap<>();

    /**
     * Fitted (ellipsis-truncated) row names, keyed by the raw name —
     * memoizes the per-character {@code font.width()} truncation loop that
     * otherwise runs every row, every frame (the same cost the pack browser
     * memoizes via its text-fit cache). Keyed by content, so renames miss
     * once and repopulate; bounded by distinct names seen this screen-open.
     * The subclass decides whether to clear it on membership change.
     */
    protected final Map<String, String> nameFitCache = new HashMap<>();

    /** Toolbar buttons — kept so the glass pass can paint their surfaces pre-dim. */
    private ButtonWidget toolbarActionBtn;
    /** The empty state's own call to action (see {@link #createEmptyAction}); null for none. */
    private ButtonWidget emptyActionBtn;
    private ButtonWidget doneBtn;

    // ---- Phase A semantic controls (custom-painted, vanilla-lifecycle) ----
    //
    // Row/screen buttons painted by the shared {@code Button} and hit-tested
    // manually by the subclass can join vanilla's focus/keyboard/narration
    // lifecycle through an invisible {@link SemanticActionControl}, the same
    // adapter FeatureDetailScreen adds for its settings' controls. The
    // screens own the pixel and pointer routing exactly as before; the
    // control supplies focus participation, Enter/Space activation,
    // narration metadata, and the semantic activation sound.
    //
    // Lifecycle (mirrors FeatureDetailScreen.init's walk):
    //  - registerSemanticControl records the control and, once the screen is
    //    initialized, adds it to the vanilla child/narratable lists right
    //    away; init() re-adds every registered control after a
    //    rebuildWidgets (window resize clears the lists).
    //  - render() marks every registered control unavailable at frame start;
    //    the subclass row passes re-mark the ones their (clipped) geometry
    //    actually shows, so a row scrolled out of the clip band can neither
    //    be keyed nor pointer-activated while invisible — render truth and
    //    input truth agree (design language §13.3).
    //  - Stale focus: a click anywhere drops a SemanticActionControl's
    //    vanilla focus first (FeatureDetailScreen's rule), and removeWidget
    //    clears focus when a reconciled-away row control is discarded.
    private final SemanticControlHost semanticHost = new SemanticControlHost(
            control -> this.addWidget(control),
            control -> this.removeWidget(control),
            this::getFocused,
            this::setFocused);

    /**
     * Registers a custom-painted semantic control with this screen's widget
     * and narratable lifecycle. Safe from the subclass constructor (before
     * {@code init()} — the control joins on init) and from lazy per-row
     * construction during render (after init — it joins immediately).
     * Registration is idempotent by identity.
     */
    protected final void registerSemanticControl(SemanticActionControl control) {
        semanticHost.register(control);
    }

    /** Removes a control whose row ceased to exist (vanilla clears focus if it held it). */
    protected final void unregisterSemanticControl(SemanticActionControl control) {
        semanticHost.unregister(control);
    }

    // ---- Static row-surface template (P2: kill the per-row fill volume) ----
    //
    // Both manager screens paint, per visible row and per frame, a large
    // number of small AA strip fills: six shadow-ring outlines plus the
    // rounded tint fills of the row surface and its glass buttons — on the
    // order of a thousand GuiGraphicsExtractor.fill submissions per row. MC 1.21.11's
    // GuiRenderState runs an intersection search over the elements recorded
    // SO FAR for every submitted fill, so a frame of N disjoint fills costs
    // O(N²) — 15 rows ≈ 15–20k fills ≈ 300+ ms/frame (the 2–3 fps bug), while
    // the glass pipeline itself only accounts for ~15–20 ms.
    //
    // Rows on these screens are geometrically IDENTICAL, so the fix is a
    // row TEMPLATE: the row's static shape layer is rasterized ONCE — same
    // AA math, through RenderUtil.beginCapture into a small buffer — and
    // blitted per row (one O(1) texture submission each). Scroll never
    // re-rasterizes (rows differ only by blit position); a theme or
    // GUI-scale change re-rasterizes via the version key. Two variants:
    // with the glass tint fills (rows whose glass drew) and shadow-only
    // (declined rows, whose flat body paints live in the content pass as
    // before). Per frame the row's ordinary glass pass still runs — the
    // live-world panels and deferred rims are NOT cacheable — with its
    // RenderUtil fills redirected to DISCARD so they are not double-painted.
    //
    // Z-order parity: the template blits right after its row's glass pass,
    // before the next row's. The only overlaps are (a) adjacent rows' rings
    // and tints across the 4px row gap, which the per-row blit order keeps
    // identical to the live per-shape order, and (b) a ring against its OWN
    // panel, which never overlap (rings hug 1+px outside the panel rect).
    /** Ring overhang beyond the row rect (largest ring i=6 + AA edge). */
    private static final int ROW_TPL_PAD = 8;
    private UiLayerCache rowTplTinted;
    private UiLayerCache rowTplBare;

    protected ManagerListScreen(Component title, Screen parent) {
        super(title);
        this.parent = parent;
    }

    // ------------------------------------------------------------------
    //  Geometry & content hooks
    // ------------------------------------------------------------------

    /** A manager inside an already open window only animates its list. */
    protected boolean animateWindow() { return true; }

    /** The centered list's width in pixels (constant per screen). */
    protected abstract int listWidth();

    /** One row's height in pixels (constant per screen). */
    protected abstract int rowHeight();

    /** The name column's width — drives the inline editor's width and fitName truncation. */
    protected abstract int nameColumnWidth();

    /** May exceed the storage limit so the editor can explain why a pasted name is too long. */
    protected int nameInputLimit() { return 48; }

    /** The inline rename editor's X position inside a row/cell whose left edge is {@code cellX} (each screen clears different leading columns). */
    protected abstract int editorFieldX(int listX);

    /** The live row list. Called once per frame by render and on demand by input paths — same as the pre-R3 screens. */
    protected abstract List<T> currentRows();

    /** Message drawn in the list area when there are no rows. */
    protected abstract Component emptyMessage();

    /** Optional Material Symbols glyph above the empty state; null for none. */
    protected String emptyIcon() { return null; }

    /** Optional secondary line under the empty-state headline (which then takes the heading role). */
    protected Component emptyHint() { return null; }

    /**
     * Full empty/no-results specification rendered by {@link com.aurora.client.ui.component.ListStateView}.
     * Subclasses with search filters override this to return {@link com.aurora.client.ui.component.ListStateView#noResults}.
     */
    protected com.aurora.client.ui.component.ListStateView.Spec emptyStateSpec() {
        String msg = emptyMessage().getString();
        if (msg.isEmpty()) return null;
        Component hint = emptyHint();
        return com.aurora.client.ui.component.ListStateView.empty(emptyIcon(), msg, hint == null ? null : hint.getString());
    }

    /** Rows painted above the list (the Profile screen's inline create row). */
    protected int leadingRowCount() { return 0; }

    protected int rowGap() { return 4; }

    // ---- Optional card grid (Profiles, 2026-10-19) ----
    //
    // Items (leading rows first) flow left-to-right into columns() equal
    // cells of cellWidth() × rowHeight(); one column is the classic list and
    // every geometry below reduces to the original row arithmetic.
    /** Number of item columns; 1 keeps the list layout. */
    protected int columns() { return 1; }
    protected int columnGap() { return rowGap(); }
    protected final int cellWidth() {
        return layoutCellWidth;
    }
    protected static final String LEADING_ROW = "leading/0";
    private final ScreenLayout rowsLayout = new ScreenLayout();
    private List<T> laidOutRows = List.of();
    private int layoutLead = -1, layoutTop, layoutCols, layoutCellWidth, layoutRowHeight, layoutRowGap, layoutColumnGap;
    private double layoutGuiScale;
    private long layoutFontKey;

    protected abstract String rowLayoutId(T row);

    @Override public ScreenLayout contentLayout() { return rowsLayout; }
    @Override public double layoutScroll() { return (int) scroll.current(); }

    protected final int cellX(int listX, int slot) { return (int) rowsLayout.at(slot).x(); }
    protected final int cellY(int slot) { return (int) rowsLayout.at(slot).y(layoutScroll()); }

    private void refreshLayout(List<T> rows, int listX) {
        boolean scoped = com.aurora.client.ui.util.AuroraFontRenderer.enterWindowScope(this);
        try {
            refreshLayoutScoped(rows, listX);
        } finally {
            if (scoped) com.aurora.client.ui.util.AuroraFontRenderer.exitWindowScope();
        }
    }

    private void refreshLayoutScoped(List<T> rows, int listX) {
        int lead = leadingRowCount(), cols = Math.max(1, columns());
        int height = rowHeight(), rowGap = rowGap(), colGap = columnGap();
        int top = listTop(), clipTop = listClipTop(), clipBottom = listClipBottom(), width = listWidth();
        int cellWidth = (width - colGap * (cols - 1)) / cols;
        double scale = com.aurora.client.ui.util.MenuScaleContext.activeScale();
        long fontKey = com.aurora.client.screen.setting.FeatureSetting.compactMeasurementKey();
        ClipBand band = rowsLayout.viewport();
        if (sameRows(rows) && layoutLead == lead && layoutTop == top && layoutCols == cols
                && layoutCellWidth == cellWidth && layoutRowHeight == height && layoutRowGap == rowGap
                && layoutColumnGap == colGap && layoutGuiScale == scale && layoutFontKey == fontKey
                && band != null && band.x == listX && band.y == clipTop && band.width == width && band.yEnd() == clipBottom) return;
        laidOutRows = rows;
        layoutLead = lead;
        layoutTop = top;
        layoutCols = cols;
        layoutCellWidth = cellWidth;
        layoutRowHeight = height;
        layoutRowGap = rowGap;
        layoutColumnGap = colGap;
        layoutGuiScale = scale;
        layoutFontKey = fontKey;
        band = new ClipBand(listX, clipTop, width, clipBottom - clipTop);
        rowsLayout.begin(band);
        if (lead > 0) rowsLayout.cell(LEADING_ROW, LEADING_ROW, 0, cols, listX, top, cellWidth, height, colGap, rowGap);
        for (int index = 0; index < rows.size(); index++) {
            T row = rows.get(index);
            rowsLayout.cell(row, rowLayoutId(row), lead + index, cols, listX, top, cellWidth, height, colGap, rowGap);
        }
        rowsLayout.finish(band, (rowsLayout.size() + cols - 1) / cols * (height + rowGap), clipBottom - top);
        rowsLayout.forgetInactive();
    }

    private boolean sameRows(List<T> rows) {
        if (laidOutRows == rows) return true;
        if (laidOutRows.size() != rows.size()) return false;
        for (int index = 0; index < rows.size(); index++) {
            if (!java.util.Objects.equals(laidOutRows.get(index), rows.get(index))) return false;
        }
        laidOutRows = rows;
        return true;
    }

    /** Inline rename editor's top offset inside its cell (vertically centered by default). */
    protected int editorFieldYOffset() { return (rowHeight() - 16) / 2; }

    // ---- Window geometry (premium-design audit, 2026-10-19) ----
    //
    // One centered window owns the whole screen: a header band (the screen's
    // primary action leading, Done trailing) and the list beneath it. The
    // toolbar used to float in the viewport corners, unaligned with the list
    // frame and colliding with HUD modules; every chrome element now shares
    // the list's column edges.
    /** Header band height: matches the main window's header + body gap. */
    protected static final int HEADER_H = com.aurora.client.ui.util.UiDensity.HEADER + com.aurora.client.ui.util.UiDensity.HEADER_BODY_GAP;
    // Managers use the full settings frame. Geometry is queried repeatedly for each visible row.
    private int frameWidth, frameHeight;
    private com.aurora.client.ui.util.UiDensity.Rect cachedFrame;
    protected com.aurora.client.ui.util.UiDensity.Rect frame() {
        if (cachedFrame == null || frameWidth != width || frameHeight != height) {
            frameWidth = width;
            frameHeight = height;
            cachedFrame = com.aurora.client.ui.util.SplitLayout.resolve(width, height).frame();
        }
        return cachedFrame;
    }
    protected com.aurora.client.ui.util.UiDensity.Rect outerFrame() { return frame(); }
    protected void paintNavigation(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta) {}
    protected int windowHeight() { return frame().height(); }
    protected int windowTop() { return frame().y(); }
    protected int windowBottom() { return windowTop() + windowHeight(); }
    protected int windowX() { return frame().x(); }
    protected int windowWidth() { return frame().width(); }
    protected int toolbarY() { return windowTop() + Math.round(com.aurora.client.ui.util.UiDensity.headerY(com.aurora.client.ui.util.UiDensity.HEADER_BUTTON_H)); }
    protected int listTop() { return windowTop() + HEADER_H; }
    protected int listBottomPad() { return this.height - (windowBottom() - com.aurora.client.ui.util.UiDensity.FRAME_EDGE); }
    /** Rows start {@value #CLIP_PAD} px inside the frame room, so their clip (rings, shadows) stays out of the band. */
    protected static final int CLIP_PAD = 2;
    protected static final int LIST_LEFT = com.aurora.client.ui.util.UiDensity.FRAME_EDGE + CLIP_PAD;
    protected final int listX() { return windowX() + LIST_LEFT; }
    /** The row column: from {@link #LIST_LEFT} to the scrollbar's column, which ends at the frame room. */
    protected int frameListWidth() { return windowWidth() - LIST_LEFT - com.aurora.client.ui.util.UiDensity.scrollRightInset(); }


    // ------------------------------------------------------------------
    //  Toolbar
    // ------------------------------------------------------------------

    @Override
    protected void init() {
        semanticHost.beginRebuild();
        // Top toolbar: the screen's action button (left) + Done (right) —
        // the shared row both manager screens ship.
        toolbarActionBtn = createToolbarActionBtn();
        if (toolbarActionBtn != null) this.addRenderableWidget(toolbarActionBtn);
        if (toolbarActionBtn != null) {
            toolbarActionBtn.setX(listX());
            toolbarActionBtn.setY(toolbarY());
            toolbarActionBtn.setHeight(com.aurora.client.ui.util.UiDensity.HEADER_BUTTON_H);
        }
        doneBtn = this.addRenderableWidget(ButtonWidget.semantic(
                windowX() + windowWidth() - com.aurora.client.ui.util.UiDensity.FRAME_EDGE - com.aurora.client.ui.util.UiDensity.HEADER_BUTTON_W, toolbarY(), com.aurora.client.ui.util.UiDensity.HEADER_BUTTON_W, com.aurora.client.ui.util.UiDensity.HEADER_BUTTON_H,
                Component.literal("Done"),
                "Close this screen and return.",
                this::onClose).glassBackground(true).theming(com.aurora.client.ui.component.Button.Theming.OUTLINED));
        emptyActionBtn = createEmptyAction();
        if (emptyActionBtn != null) this.addRenderableWidget(emptyActionBtn);
        // Done is accent-filled on every window, the same as on detail screens (owner decision
        // and council review 2026-11-14); a header action beside it is the outlined secondary.
        doneBtn.glassStyle(com.aurora.client.ui.component.Button.GlassStyle.STAINED).primary(true);
        // A titled screen reads like a detail screen (UI polish 2026-11-14): its name leads the
        // header and the action sits beside Done, sized to its label.
        if (headerTitle() != null && toolbarActionBtn != null) {
            int w = Math.min(toolbarActionBtn.preferredWidth(this.font) + 4, doneBtn.getX() - listX() - 6);
            toolbarActionBtn.setWidth(w);
            toolbarActionBtn.setX(doneBtn.getX() - 6 - w);
        }

        // Custom-painted semantic controls join vanilla's child/narratable
        // lifecycle without joining its render list (the settings' controls
        // on FeatureDetailScreen do the same). A rebuildWidgets (resize)
        // cleared the lists; every registered control re-adds here.
        semanticHost.finishRebuild();
        if (firstInit) {
            firstInit = false;
            long now = System.nanoTime();
            if (animateWindow()) windowMotion.beginOpen(now);
            listMotion.beginStagger(now);
        } else {
            listMotion.clearReflow();
        }
    }

    /**
     * The empty state's call to action, placed under its hint while the list is empty (2026-11-14):
     * the guidance and the action that follows it sit together, and the header's own action steps
     * aside until there are rows. Null (the default) keeps the header action only.
     */
    protected ButtonWidget createEmptyAction() { return null; }

    /** Whether the empty-state action shows this frame: an empty, unfiltered list (one with a hint). */
    private boolean emptyActionShown(List<T> rows) {
        return emptyActionBtn != null && rows.isEmpty() && emptyHint() != null;
    }

    /** The screen's name in the header's leading slot (title role); null keeps the action button there. */
    protected String headerTitle() { return null; }

    /** The toolbar's left action button, constructed but not registered (the base registers it). */
    protected abstract ButtonWidget createToolbarActionBtn();

    /**
     * Glass pass for any header controls a screen adds beyond the action
     * button and Done (the Profiles search and toolbar, 2026-11-12). Runs
     * every frame before the dim, outside the list clip; position the
     * controls here so they follow a content-fitted window's top.
     */
    protected void paintHeaderGlassPass(GuiGraphicsExtractor ctx) {}

    // ------------------------------------------------------------------
    //  Render
    // ------------------------------------------------------------------

    /**
     * Glass rollout: with a live world behind the screen, skip vanilla's
     * background sandwich — the glass rows must sample the LIVE world. With
     * no level loaded the renderer declines anyway (its menu-context guard)
     * and the opaque fallback wants the vanilla backdrop as before.
     */
    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        if (GlassSurface.liveWorldBackdrop()) return;
        GlassSurface.renderMenuPanorama(this,g,delta);
    }

    /**
     * Frame order — the layering contract (AGENTS.md §6), structural here:
     * <ol>
     *   <li><b>Glass pass</b>: EVERY glass surface on the screen — the rows
     *       (via {@link #paintRowGlassPass}/
     *       {@link #paintLeadingRowGlassPass}), the toolbar's two buttons,
     *       and the inline editor field — paints its surface first.</li>
     *   <li><b>Dim</b>: {@link GlassSurface#overlayDim} veils the glass
     *       exactly as it veils the world, and from here on any glass call
     *       is reported as an ordering violation.</li>
     *   <li><b>Content</b>: title, empty state, row content — and the flat
     *       fallback for any surface whose glass declined. Then the
     *       scrollbar thumb, the vanilla widgets, and the screen's tail
     *       (editor + toast, in the screen's own historical order).</li>
     * </ol>
     */
    @Override
    public void extractRenderState(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta) {
        long start = FeatureSample.sampling() ? System.nanoTime() : 0;
        try {
            extractMenu(ctx, mouseX, mouseY, delta);
        } finally {
            if (start != 0) {
                FeatureSample.record(FeatureSample.Stage.MENU, System.nanoTime() - start);
            }
        }
    }

    private void extractMenu(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta) {
        int listX = listX();
        List<T> rows = currentRows();
        // One list fetch per frame drives everything below — the easing
        // bound, the row passes and the scrollbar (list sources may return a
        // fresh copy per call, so hoisting matters on large lists).
        refreshLayout(rows, listX);
        double maxScroll = rowsLayout.maxScroll();
        // Easing step before either pass, so the glass pass and the content
        // pass below both read the same this-frame position.
        scroll.reducedMotion(AuroraConfig.get().reducedMotion);
        scroll.advance(maxScroll);
        // Row-widget cache hygiene runs before either pass so both see the
        // same button instances.
        reconcileRowCaches(rows);
        // A content-fitted window (Profiles) can change height when rows come
        // and go; the header actions follow its top every frame.
        if (toolbarActionBtn != null) toolbarActionBtn.setY(toolbarY());
        if (doneBtn != null) doneBtn.setY(toolbarY());
        boolean emptyAction = emptyActionShown(rows);
        com.aurora.client.ui.component.ListStateView.Spec emptySpec = rows.isEmpty() ? emptyStateSpec() : null;
        if (emptyActionBtn != null) {
            NativeGui.visible(emptyActionBtn, emptyAction);
            emptyActionBtn.active = emptyAction;
            if (emptyAction && emptySpec != null) {
                com.aurora.client.ui.component.ListStateView.layoutAction(this.font,
                        listX, listClipTop(), listWidth(), listClipBottom() - listClipTop(),
                        emptySpec, emptyActionBtn);
            }
        }
        if (toolbarActionBtn != null && emptyActionBtn != null) {
            NativeGui.visible(toolbarActionBtn, !emptyAction);
            toolbarActionBtn.active = !emptyAction;
        }
        // Semantic availability is re-derived every frame from the row
        // geometry: everything starts unavailable and the row passes below
        // re-mark what the clip band actually shows, so a control whose row
        // is scrolled out can neither be keyed nor activated while invisible.
        semanticHost.beginAvailabilitySweep();

        long now = System.nanoTime();
        boolean reduced = AuroraConfig.get().reducedMotion;
        float winP = animateWindow() ? windowMotion.progress(now, reduced) : 1f;

        // ---- 1. Glass pass (before the dim) ----
        // Opened explicitly so each surface's rim finish is deferred past the
        // dim (painted by overlayDim); the tracked scissor lets the deferred
        // row rims keep the list clip.
        GlassSurface.beginGlassPass();
        var outer = outerFrame();
        float frameRadius = MaterialSurface.WINDOW_RADIUS;
        boolean glassPosed = WindowPose.push(ctx, outer.x() + outer.width() / 2f, outer.y() + outer.height() / 2f, winP);
        try {
            GlassSurface.container(ctx, outer.x(), outer.y(), outer.width(), outer.height(), frameRadius);
        } finally {
            if (glassPosed) ctx.pose().popMatrix();
        }

        rowGlassDrawn.clear();
        onBeginRowGlassPass();
        ClipBand band = rowsLayout.viewport();
        GlassSurface.enableScissor(ctx, band.x - 4, band.y, band.xEnd() + 4, band.yEnd());
        int lead = layoutLead, cw = cellWidth();
        for (int index = 0; index < rows.size(); index++) {
            int slot = lead + index;
            prepareRowFocus(rows.get(index), cellX(listX, slot), cellY(slot), cw);
        }
        for (int l = 0; l < lead; l++) {
            int gy = cellY(l);
            if (rowsLayout.visible(rowsLayout.at(l), layoutScroll())) paintLeadingRowGlassPass(ctx, cellX(listX, l), gy, cw, l);
        }
        for (int i = 0; i < rows.size(); i++) {
            int gy = cellY(lead + i);
            if (rowsLayout.visible(rowsLayout.at(lead + i), layoutScroll())) paintRowGlassPass(ctx, cellX(listX, lead + i), gy, cw, rows.get(i));
        }
        GlassSurface.disableScissor(ctx);
        if (toolbarActionBtn != null) toolbarActionBtn.renderGlassPass(ctx);
        if (doneBtn != null) doneBtn.renderGlassPass(ctx);
        paintHeaderGlassPass(ctx);
        // The inline editor paints UNDER THE SAME CLIP as its row (C-8): an
        // editor whose row is half-scrolled out of the band must not paint
        // outside it, and a fully-scrolled-out editor paints nothing (the
        // subclass hooks gate on the field's band visibility themselves).
        GlassSurface.enableScissor(ctx, listX - CLIP_PAD, listClipTop(), listX + listWidth() + CLIP_PAD, listClipBottom());
        paintEditorGlassPass(ctx, rows, listX);
        GlassSurface.disableScissor(ctx);

        // ---- 2. Dim — end of the glass pass (token-driven; dark in both modes by design) ----
        GlassSurface.overlayDim(ctx, this.width, this.height);

        boolean winPosed = WindowPose.push(ctx, outer.x() + outer.width() / 2f, outer.y() + outer.height() / 2f, winP);
        try {
        MaterialSurface.parent(ctx, outer.x(), outer.y(), outer.width(), outer.height(), frameRadius, MaterialSurface.frameInset(frameRadius), winP);



        // ---- 3. Content ----
        paintNavigation(ctx, mouseX, mouseY, delta);
        if (headerTitle() != null) {
            int titleRight = toolbarActionBtn != null && NativeGui.visible(toolbarActionBtn) ? toolbarActionBtn.getX() - 8 : doneBtn.getX() - 8;
            String fittedTitle = com.aurora.client.ui.util.AuroraFontRenderer.ellipsizeRole(this.font, headerTitle(),
                    Math.max(0, titleRight - (windowX() + com.aurora.client.ui.util.UiDensity.TITLE_X)),
                    com.aurora.client.ui.util.AuroraFontRenderer.Role.TITLE);
            ctx.text(this.font, com.aurora.client.ui.util.AuroraFontRenderer.role(fittedTitle,
                            com.aurora.client.ui.util.AuroraFontRenderer.Role.TITLE),
                    windowX() + com.aurora.client.ui.util.UiDensity.TITLE_X,
                    com.aurora.client.ui.util.AuroraFontRenderer.roleTextY(this.font, toolbarY(), com.aurora.client.ui.util.UiDensity.HEADER_BUTTON_H, com.aurora.client.ui.util.AuroraFontRenderer.Role.TITLE),
                    MaterialSurface.color(ThemeToken.ON_BACKGROUND), false);
        }

        com.aurora.client.ui.util.MenuScaleContext.enableScissor(ctx, band.x - 4, band.y, band.xEnd() + 4, band.yEnd());
        float overscroll = scroll.overscrollOffset();
        if (overscroll != 0f) {
            ctx.pose().pushMatrix();
            ctx.pose().translate(0f, -overscroll);
        }
        if (rows.isEmpty() && emptySpec != null) {
            com.aurora.client.ui.component.ListStateView.render(ctx, this.font,
                    listX, listClipTop(), listWidth(), listClipBottom() - listClipTop(),
                    emptySpec, emptyAction ? emptyActionBtn : null);
        }

        for (int l = 0; l < lead; l++) {
            int y = cellY(l);
            if (rowsLayout.visible(rowsLayout.at(l), layoutScroll())) paintLeadingRow(ctx, cellX(listX, l), y, cw, l, mouseX, mouseY);
        }
        liveReflowKeys.clear();
        for (int i = 0; i < rows.size(); i++) {
            T row = rows.get(i);
            String rid = rowLayoutId(row);
            liveReflowKeys.add(rid);
            var box = rowsLayout.at(lead + i);
            int y = cellY(lead + i);
            if (rowsLayout.visible(box, layoutScroll())) {
                listMotion.reflowDelta(rid, box.x(), box.top(), now, reduced, reflowScratch);
                float staggerY = listMotion.staggerOffsetY(i, now, reduced);
                paintRow(ctx, cellX(listX, lead + i) + Math.round(reflowScratch[0]),
                        y + Math.round(reflowScratch[1] + staggerY), cw, row, i, mouseX, mouseY);
            }
        }
        listMotion.retainReflowKeys(liveReflowKeys);

        if (overscroll != 0f) ctx.pose().popMatrix();
        ctx.disableScissor();

        // Design language §8 — top-edge scroll fade: rows fade into the
        // screen's dim veil (OVERLAY_DIM, verbatim — these rows float over
        // the veiled world, no container window, so the dim IS the surface
        // they sit on) as they approach the clip band's top, instead of
        // hard-cutting at the scissor. Gradient-only: the scissor already
        // hides anything above the boundary. Painted outside the content
        // scissor, before the thumb — an opaque-token sibling of the thumb's
        // own over-the-dim layer, never glass.
        // Rows now sit inside the window, so they fade into its tint (not the dim).
        int fadeSurface = MaterialSurface.color(ThemeToken.WINDOW_FILL);
        ScrollFade.drawTop(ctx, listX - CLIP_PAD, listWidth() + 2 * CLIP_PAD, listClipTop(), ScrollFade.FADE_PX,
                scroll.current(), fadeSurface);
        ScrollFade.drawBottom(ctx, listX - CLIP_PAD, listWidth() + 2 * CLIP_PAD, listClipBottom(), ScrollFade.BOTTOM_FADE_PX,
                maxScroll - scroll.current(), fadeSurface);

        // The list's scrollbar thumb — after the content scissor (it is
        // content, painted opaque over the dim like every other thumb).
        drawScrollbar(ctx, mouseX, mouseY, listX, maxScroll);

        super.extractRenderState(ctx, mouseX, mouseY, delta);

        paintTail(ctx, mouseX, mouseY, delta, rows, listX);
        semanticHost.finishAvailabilitySweep();
        com.aurora.client.ui.component.TooltipPresenter.drawInPanes(ctx, outer.x(), outer.y(), outer.width(), outer.height(), windowX());
        } finally {
            if (winPosed) ctx.pose().popMatrix();
        }

        logFramePerf(rows.size());
    }

    /** Debug-only per-frame cost log: fill submissions + row count, every 2 s (matches FeatureDetailScreen's harness). */
    private long lastPerfLogMs;
    private long lastPerfFills = -1L;
    private void logFramePerf(int rows) {
        if (!com.aurora.client.AuroraClient.LOGGER.isDebugEnabled()) return;
        long now = System.currentTimeMillis();
        if (lastPerfLogMs == 0L) {
            lastPerfLogMs = now;
            lastPerfFills = RenderUtil.fillsSubmitted();
            return;
        }
        long dt = now - lastPerfLogMs;
        if (dt < 2000L) return;
        long fills = RenderUtil.fillsSubmitted();
        double fillsPerSec = lastPerfFills < 0 ? 0 : (fills - lastPerfFills) * 1000.0 / dt;
        com.aurora.client.AuroraClient.LOGGER.debug(
                "[ui-perf] {}: {} rows, {} fills submitted/sec ({} total)",
                getClass().getSimpleName(), rows, (long) fillsPerSec, fills);
        lastPerfLogMs = now;
        lastPerfFills = fills;
    }

    /**
     * Vertical band the row list is scissored to at render time (both
     * scissor calls in {@link #render}). Hit-testing clamps row geometry to
     * this same band so rows (or row parts) that are clipped away are never
     * clickable — the render clip is the source of truth.
     */
    protected int listClipTop() { return listTop() - 2; }
    protected int listClipBottom() { return listTop() + (this.height - listTop() - listBottomPad()); }

    /**
     * Glass pass for one row surface. The subclass paints the row's glass
     * panel (its chosen §6 role), records whether glass drew in
     * {@link #rowGlassDrawn}, and lays out + glass-passes any row buttons.
     */
    protected abstract void paintRowGlassPass(GuiGraphicsExtractor ctx, int x, int y, int w, T row);

    /** Content pass for one row: text, badges, swatches, button labels and flat fallbacks. */
    protected abstract void paintRow(GuiGraphicsExtractor ctx, int x, int y, int w, T row, int index, int mouseX, int mouseY);

    /** Glass pass for leading row {@code leadIndex}; default nothing (no leading rows by default). */
    protected void paintLeadingRowGlassPass(GuiGraphicsExtractor ctx, int x, int y, int w, int leadIndex) {}

    /** Content pass for leading row {@code leadIndex}; default nothing. */
    protected void paintLeadingRow(GuiGraphicsExtractor ctx, int x, int y, int w, int leadIndex, int mouseX, int mouseY) {}

    /** Called at the top of each frame's glass pass, right after {@code rowGlassDrawn} clears. */
    protected void onBeginRowGlassPass() {}

    protected void prepareRowFocus(T row, int x, int y, int width) {}

    protected final void locateRowFocus(SemanticActionControl control, int x, int y, int width, int height) {
        control.setBounds(x, y, width, height);
        control.setScrollFocusTarget(true);
    }

    /** Reconcile per-row widget caches against the live row set (both screens reconcile against a SET — see class javadoc). */
    protected abstract void reconcileRowCaches(List<T> rows);

    /** Paints the inline editor's glass surface at its laid-out position (inside the glass pass). */
    protected abstract void paintEditorGlassPass(GuiGraphicsExtractor ctx, List<T> rows, int listX);

    /**
     * The frame's tail, after {@code super.render}: the inline editor and
     * the toast, in the screen's own historical order (the two screens
     * disagree; the base does not force a winner).
     */
    protected abstract void paintTail(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta, List<T> rows, int listX);

    // ------------------------------------------------------------------
    //  Shared row painters
    // ------------------------------------------------------------------

    /** The soft glow rings — the row's drop shadow (structural black), part of the surface pass. */
    protected void paintRowShadow(GuiGraphicsExtractor ctx, int x, int y, int w) {
        if (MaterialSurface.unified()) return;
        float radius = AuroraTheme.RADIUS_SMALL;
        for (int i = 1; i <= 5; i++) {
            int shadowAlpha = Math.max(0, 30 - i * 5);
            RenderUtil.drawRoundedOutlineAA(ctx, x - i, y - i, w + i * 2, rowHeight() + i * 2, radius + i, 1.0f, (shadowAlpha << 24));
        }
    }

    /**
     * The flat row body (surface fill, no border) for a row whose
     * glass declined — identical for every row; selection is never carried
     * by the container surface on either screen.
     */
    protected void paintFlatRow(GuiGraphicsExtractor ctx, int x, int y, int w) {
        MaterialSurface.control(ctx, x, y, w, rowHeight(), MaterialSurface.CARD_RADIUS,
                false, false, false, 0, 0);
    }

    /**
     * Ellipsis-truncates a row name to the name column, memoized per raw
     * name (see {@link #nameFitCache}). The underlying loop calls
     * {@code font.width()} once per removed character; without the cache
     * every long-named row pays it every frame.
     */
    protected String fitName(String raw) {
        String cached = nameFitCache.get(raw);
        if (cached != null) return cached;
        String fitted = AuroraFontRenderer.ellipsize(this.font, raw, nameColumnWidth() - 6, 1);
        nameFitCache.put(raw, fitted);
        return fitted;
    }

    // ------------------------------------------------------------------
    // Static row-surface template (see field comment block)
    // ------------------------------------------------------------------

    /**
     * Runs one row's glass pass with its static shape fills template-supplied.
     * The row's surface part ({@code rowSurfacePass}: shadow rings + the row's
     * own glass panel) executes under a discard capture — its fills come from
     * the shared template blit right after, which must land BETWEEN the row
     * surface and the row's buttons so the row tint stays under the button
     * surfaces exactly as the live order painted them. {@code rowButtonsPass}
     * then runs unwrapped: the shared {@code Button} templates its own tint
     * (or flat) surface internally, per button and per state.
     * {@code glassDrew} is read after the surface pass to pick the template
     * variant (tinted vs shadow-only; declined rows paint their flat body
     * live in the content pass as before).
     */
    protected final void paintTemplatedRowSurface(GuiGraphicsExtractor ctx, int x, int y,
                                                  Runnable rowSurfacePass, Runnable rowButtonsPass,
                                                  BooleanSupplier glassDrew) {
        if (MaterialSurface.unified()) {
            rowSurfacePass.run();
            rowButtonsPass.run();
            return;
        }
        RenderUtil.RectSink prev = RenderUtil.beginCapture(RenderUtil.DISCARD_SINK);
        try {
            rowSurfacePass.run();
        } finally {
            RenderUtil.endCapture(prev);
        }
        ensureRowTemplate(ctx, glassDrew.getAsBoolean()).blitAt(ctx,
                x - ROW_TPL_PAD, y - ROW_TPL_PAD,
                cellWidth() + 2 * ROW_TPL_PAD, rowHeight() + 2 * ROW_TPL_PAD);
        rowButtonsPass.run();
    }

    /**
     * Version of the row template — everything that can change its pixels:
     * theme (generation bumps on every reload: colors, radius, opacity, glass
     * style), GUI scale (device resolution of the raster), and the row
     * geometry (constant per screen, but cheap to include). Scroll is
     * deliberately absent: rows differ only by blit position.
     */
    private long rowTemplateVersion() {
        int guiScale = com.aurora.client.ui.util.MenuScaleContext.activeScaleKey();
        return ThemeManager.generation() * 1_000_003L
                ^ (long) guiScale * 65537L
                ^ (long) cellWidth() * 7919L
                ^ (long) rowHeight() * 104729L;
    }

    /** The (lazily rasterized, version-keyed) row template for either variant. */
    private UiLayerCache ensureRowTemplate(GuiGraphicsExtractor ctx, boolean tinted) {
        UiLayerCache cache = tinted ? rowTplTinted : rowTplBare;
        long version = rowTemplateVersion();
        if (cache == null) cache = new UiLayerCache();
        if (!cache.isCurrent(version)) {
            float scale = com.aurora.client.ui.util.MenuScaleContext.activeScale();
            cache.ensureSize(Math.max(1, Math.round((cellWidth() + 2 * ROW_TPL_PAD) * scale)),
                    Math.max(1, Math.round((rowHeight() + 2 * ROW_TPL_PAD) * scale)));
            cache.clear();
            RenderUtil.RectSink prev = RenderUtil.beginCapture(cache.sink());
            try {
                captureRowSurfaceShapes(ctx, ROW_TPL_PAD, ROW_TPL_PAD, cellWidth(), tinted);
            } finally {
                RenderUtil.endCapture(prev);
            }
            cache.commit(version);
        }
        if (tinted) rowTplTinted = cache; else rowTplBare = cache;
        return cache;
    }

    /**
     * The row's cacheable static shapes at template-local coordinates: the
     * shadow rings plus, for the tinted variant, the row surface's neutral
     * fill — the SAME call {@code GlassSurface.container/control} makes after
     * a successful panel (WINDOW_FILL, whose alpha is the single opacity
     * application point; keep the two in lockstep). Row BUTTONS are not in
     * the template: the shared {@code Button} supplies its own resting
     * surface per size/variant, so per-button state (press, decline) never
     * invalidates the row raster.
     */
    protected void captureRowSurfaceShapes(GuiGraphicsExtractor ctx, float x, float y, float w, boolean tinted) {
        paintRowShadow(ctx, (int) x, (int) y, (int) w);
        if (tinted) {
            RenderUtil.drawRoundedRectAA(ctx, x, y, w, rowHeight(),
                    AuroraTheme.RADIUS_SMALL,
                    ThemeManager.color(ThemeToken.WINDOW_FILL));
        }
    }

    @Override
    public void removed() {
        super.removed();
        if (rowTplTinted != null) { rowTplTinted.retire(); rowTplTinted = null; }
        if (rowTplBare != null) { rowTplBare.retire(); rowTplBare = null; }
    }

    // ------------------------------------------------------------------
    // Scrolling & scrollbar (the R2 Part C treatment, shared verbatim)
    // ------------------------------------------------------------------

    /** Total scrollable overflow of the row list (input-event path refetches). */
    protected double maxScroll() {
        return maxScrollOf(currentRows());
    }

    /** {@link #maxScroll()} against an already-fetched list (the per-frame path). */
    protected double maxScrollOf(List<T> rows) {
        refreshLayout(rows, listX());
        return rowsLayout.maxScroll();
    }

    private ScrollbarChrome.Thumb thumb(double maxScroll, int trackH) {
        return ScrollbarChrome.thumb(scroll, listClipTop(), trackH, maxScroll, 24,
                com.aurora.client.ui.util.MenuScaleContext.activeScale());
    }

    /**
     * The list's scrollbar thumb — the shared-look treatment both manager
     * screens adopted together (R2 Part C): a 3px capsule
     * ({@code ON_OVERLAY} at 0x30 alpha, 0x55 on hover/drag — the pack
     * browser's hover-responsive idiom in these screens' token vocabulary,
     * since everything here draws over the dim) running down the clip band,
     * six pixels right of the list. Geometry and drag state come from
     * {@link SmoothScroll}. Never glass — thumbs are opaque token surfaces
     * by the mod-wide conventions.
     */
    private void drawScrollbar(GuiGraphicsExtractor ctx, int mouseX, int mouseY, int listX, double maxScroll) {
        if (maxScroll <= 0) return;
        int trackTop = listClipTop();
        int trackH = listClipBottom() - trackTop;
        int trackX = listX + listWidth() + com.aurora.client.ui.util.UiDensity.SCROLLBAR_GAP;
        ScrollbarChrome.Thumb thumb = thumb(maxScroll, trackH);
        boolean hover = mouseX >= trackX - 2 && mouseX <= trackX + 5
                && mouseY >= thumb.y() && mouseY <= thumb.y() + thumb.height();
        ScrollbarChrome.track(ctx, trackX, trackTop, trackH, ThemeToken.ON_OVERLAY);
        ScrollbarChrome.draw(ctx, trackX, thumb, hover || scroll.isDragging(), ThemeToken.ON_OVERLAY);
    }

    // ------------------------------------------------------------------
    //  Input
    // ------------------------------------------------------------------

    @Override
    public boolean mouseClicked(MouseButtonEvent _ev, boolean _doubleClicked) {
        double mouseX = _ev.x();
        double mouseY = _ev.y();
        int button = _ev.button();
        if (button != com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) return super.mouseClicked(_ev, _doubleClicked);

        // FeatureDetailScreen's rule: a click drops a semantic control's
        // vanilla focus first, so focus never lingers somewhere the pointer
        // just left. The row walk below re-focuses the control it lands on.
        semanticHost.dropFocus();
        int listX = listX();
        List<T> rows = currentRows();
        refreshLayout(rows, listX);

        // Editors first — but only for clicks inside the list's clip band
        // (C-8): an inline editor whose row is scrolled partly/fully out of
        // the band keeps fresh bounds (see layoutRenameField) yet its
        // clipped-away pixels are not actionable; a click outside the band
        // must reach the rows/toolbar, never a hidden editor.
        boolean editorScoped = com.aurora.client.ui.util.AuroraFontRenderer.enterWindowScope(this);
        try {
            if (rowsLayout.viewport().contains(mouseX, mouseY)
                && editorClickFirst(_ev, _doubleClicked)) return true;
        } finally {
            if (editorScoped) com.aurora.client.ui.util.AuroraFontRenderer.exitWindowScope();
        }

        // Screen-specific pre-row controls (the Profile create button).
        if (rowAreaClickFirst(mouseX, mouseY)) return true;

        var hit = rowsLayout.hitTest(mouseX, mouseY, layoutScroll());
        if (hit != null && hit.order() >= layoutLead) {
            int index = hit.order() - layoutLead;
            if (rowClicked(mouseX, mouseY, hit, rows.get(index))) return true;
        }

        // Scrollbar thumb grab — checked before the fallthrough commit so
        // grabbing the scroll never cancels an open editor (wheel scrolling
        // doesn't either; the thumb is a list control, not an outside click).
        double maxScroll = rowsLayout.maxScroll();
        if (maxScroll > 0) {
            int trackTop = listClipTop();
            int trackH = listClipBottom() - trackTop;
            int trackX = listX + listWidth() + com.aurora.client.ui.util.UiDensity.SCROLLBAR_GAP;
            ScrollbarChrome.Thumb thumb = thumb(maxScroll, trackH);
            if (mouseX >= trackX - 3 && mouseX <= trackX + 6
                    && mouseY >= thumb.y() - 4 && mouseY <= thumb.y() + thumb.height() + 4) {
                // Grab-where-clicked, with the grab offset clamped into the
                // thumb so clicking the generous hit-padding grabs the
                // nearest edge instead of jumping the thumb.
                double grab = Math.max(0, Math.min(thumb.height(), mouseY - thumb.y()));
                scroll.beginThumbDrag(grab);
                return true;
            }
        }

        // Click outside any row/field commits/cancels editors.
        commitEditors();
        return super.mouseClicked(_ev, _doubleClicked);
    }

    /** First shot at left clicks for any inline editor fields; {@code true} = consumed. */
    protected abstract boolean editorClickFirst(MouseButtonEvent _ev, boolean _doubleClicked);

    /** Pre-row-row controls that live in the list area but outside the rows (the Profile create button). */
    protected boolean rowAreaClickFirst(double mouseX, double mouseY) { return false; }

    /**
     * A click inside a visible row's band and horizontal extent: row buttons
     * first, then the name area (inline edit), then any row-body action.
     * An unconsumed click falls through to the outside-click commit.
     */
    protected abstract boolean rowClicked(double mouseX, double mouseY, ScreenLayout.Box box, T row);

    @Override
    public boolean mouseDragged(MouseButtonEvent _ev, double dx, double dy) {
        if (scroll.isDragging() && _ev.button() == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) {
            // Direct manipulation: the position pins to the cursor while
            // dragging and eases again on release.
            scroll.dragThumb(_ev.y(), listClipTop(), listClipBottom() - listClipTop(),
                    maxScroll(), 24, true);
            return true;
        }
        return super.mouseDragged(_ev, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent _ev) {
        if (scroll.isDragging()) {
            scroll.endThumbDrag();
            return true;
        }
        return super.mouseReleased(_ev);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        scroll.wheel(vertical, 30, maxScroll());
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent _kev) {
        // C-8: a focused editor whose field has scrolled out of the clip
        // band is SUSPENDED, not cancelled — its row still exists, and
        // scrolling back restores routing with the focus and the typed
        // value intact (the accepted C-1 AuroraScreen ruling for focused
        // settings; nothing about EditBox semantics demands stronger
        // cleanup, since a hidden field renders nothing). While hidden it
        // takes no action keys, no characters — an offscreen editor must
        // not silently own the keyboard.
        if (nameField != null && nameField.isFocused() && renameEditorVisible()) {
            int key = _kev.key();
            if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
                commitEdit();
                return true;
            }
            if (key == InputConstants.KEY_ESCAPE) {
                cancelEdit();
                return true;
            }
            if (nameField.keyPressed(_kev)) return true;
        }
        var before = getFocused();
        boolean handled = super.keyPressed(_kev);
        if (com.aurora.client.ui.interaction.FocusReveal.navigation(_kev) && before != getFocused()) {
            com.aurora.client.ui.interaction.FocusReveal.afterNavigation(before, getFocused(), scroll,
                    rowsLayout, layoutScroll());
        }
        return handled;
    }

    @Override
    public boolean charTyped(CharacterEvent _ev) {
        if (nameField != null && nameField.isFocused() && renameEditorVisible()
                && nameField.charTyped(_ev)) return true;
        return super.charTyped(_ev);
    }

    // ------------------------------------------------------------------
    //  Inline rename editor lifecycle
    // ------------------------------------------------------------------

    /** Opens the inline rename editor over the clicked row, committing anything open first. */
    protected void startEditing(T row, String currentValue) {
        String rowId = rowLayoutId(row);
        commitEditors();
        editingRowId = rowId;
        editorError = null;
        nameField = new EditBox(this.font, 0, 0, nameColumnWidth(), 16, Component.literal("Name"));
        nameField.setMaxLength(Math.max(nameInputLimit(), currentValue.length()));
        nameField.setValue(currentValue);
        nameField.setFocused(true);
        nameField.moveCursorToEnd(false);
        // Live recompute (design language §11.12): the message appears while
        // the typed name is refusable and clears the moment it is acceptable.
        nameField.setResponder(value -> {
            T edited = editedRow();
            if (edited == null) return;
            String v = value.trim();
            editorError = v.isEmpty() ? null : renameProblem(edited, v);
        });
    }

    protected final boolean editing(T row) {
        if (editingRowId == null) return false;
        var box = rowsLayout.byId(editingRowId);
        return box != null && row.equals(box.key());
    }

    private T editedRow() {
        var box = rowsLayout.byId(editingRowId);
        return box == null ? null : laidOutRows.get(box.order() - layoutLead);
    }

    /** Applies the edited value (non-empty, trimmed) to the row it was opened on. */
    protected abstract void applyRename(T row, String newValue);

    /**
     * Refusal rule for the inline rename, on the same row/value pair
     * {@link #applyRename} would receive: return the short message shown under
     * the field, or {@code null} to accept. Default: every non-empty name is
     * acceptable (the Waypoint list has no name constraints).
     */
    protected String renameProblem(T row, String candidate) { return null; }

    /** Commits/cancels every open editor on this screen (the Profile screen has two). */
    protected abstract void commitEditors();

    /**
     * Commits the rename editor: resolves the edited row in the live list and
     * hands the trimmed value to {@link #applyRename} when non-empty. Empty
     * values cancel. A name {@link #renameProblem} refuses keeps the editor
     * open — the user's text and focus stay, with the message under the field
     * (design language §11.12); nothing invalid is ever applied.
     */
    protected void commitEdit() {
        if (nameField == null) return;
        maxScroll();
        T row = editedRow();
        if (row == null) { cancelEdit(); return; }
        String v = nameField.getValue().trim();
        String problem = v.isEmpty() ? null : renameProblem(row, v);
        if (problem != null) {
            editorError = problem;
            return;
        }
        cancelEdit();
        if (!v.isEmpty()) applyRename(row, v);
    }

    /** Closes the rename editor without applying. */
    protected void cancelEdit() {
        editingRowId = null;
        editorError = null;
        nameField = null;
    }

    /**
     * Positions the rename editor over its row for this frame and returns
     * it, or {@code null} when none is open or its row no longer exists.
     * Shared by the glass pass (which paints the field's surface at that
     * position) and the content pass (which renders it), so the two can
     * never disagree.
     *
     * <p>C-8: the position is written EVERY frame while the editor is open,
     * even when the row is scrolled out of the clip band — a hidden editor
     * must never keep stale hit bounds from its last visible frame (the
     * band gate in {@code mouseClicked}/{@code keyPressed} makes the
     * out-of-band position inert; scrolling back re-activates the field at
     * its true position with no re-click). Painters gate on
     * {@link #renameEditorVisible()} and the base scissors the editor's
     * passes to the band, so the field only ever paints visible pixels.
     */
    protected EditBox layoutRenameField() {
        var box = rowsLayout.byId(editingRowId);
        if (nameField == null || box == null) return null;
        int rowY = (int) box.y(layoutScroll());
        nameField.setX(editorFieldX((int) box.x()));
        nameField.setY(rowY + editorFieldYOffset());
        if (nameField.getWidth() != nameColumnWidth()) nameField.setWidth(nameColumnWidth());
        return nameField;
    }

    /**
     * Whether the rename editor's FIELD rectangle shares at least one pixel
     * with the clip band this frame (C-8's render-truth rule applied to the
     * editor itself — the field is the interactive thing, so its own rect,
     * not the row's, decides). Side-effect free, so the keyboard router can
     * consult it between frames.
     */
    protected boolean renameEditorVisible() {
        var box = rowsLayout.byId(editingRowId);
        if (nameField == null || box == null) return false;
        int fieldY = (int) box.y(layoutScroll()) + editorFieldYOffset();
        return rowsLayout.viewport().intersects(editorFieldX((int) box.x()), fieldY, nameColumnWidth(), 16);
    }

    /**
     * Renders the inline editor UNDER THE LIST CLIP (C-8): an editor whose
     * row is partially visible paints only its visible pixels; a fully
     * hidden editor ({@code field == null} from the layout gate) paints
     * nothing. Call from the screen tail in place of a raw
     * {@code EditBox.render}.
     */
    protected void renderEditorClipped(GuiGraphicsExtractor ctx, EditBox field, int listX,
                                       int mouseX, int mouseY, float delta) {
        if (field == null) return;
        com.aurora.client.ui.util.MenuScaleContext.enableScissor(ctx, listX - CLIP_PAD, listClipTop(), listX + listWidth() + CLIP_PAD, listClipBottom());
        NativeGui.render(field, ctx, mouseX, mouseY, delta);
        ctx.disableScissor();
    }

    /**
     * Draws a validation message under an inline editor field, under the same
     * list clip the editor renders in (C-8: a partly scrolled-out message
     * paints only its visible pixels, a hidden one nothing). Call from the
     * screen tail after the field itself.
     */
    protected void renderFieldMessage(GuiGraphicsExtractor ctx, EditBox field, String message, int listX) {
        if (field == null || message == null) return;
        com.aurora.client.ui.util.MenuScaleContext.enableScissor(ctx, listX - CLIP_PAD, listClipTop(), listX + listWidth() + CLIP_PAD, listClipBottom());
        com.aurora.client.ui.util.FieldMessage.draw(ctx, this.font, message,
                field.getX(), field.getY() + field.getHeight(), nameColumnWidth());
        ctx.disableScissor();
    }

    // ------------------------------------------------------------------
    //  Toast, close, misc
    // ------------------------------------------------------------------

    /** Transient bottom-center confirmation (1.5 s). */
    protected void flash(String text) {
        toast.flash(text, 1500L);
    }

    /** Renders the toast; call from the screen's tail (screen-owned order). */
    protected void renderToast(GuiGraphicsExtractor ctx) {
        // C-7: the toast is ordinary rectangular feedback chrome — its radius
        // resolves through the theme (was a literal 4 that ignored Square
        // mode). The pack browser's toast already passes the same token.
        toast.render(ctx, this.font, this.width, this.height,
                MaterialSurface.FIELD_RADIUS);
    }

    /** Persist screen state on close if the screen owns any (the Waypoint screen saves the config). */
    protected void saveOnClose() {}

    @Override
    public void onClose() {
        commitEditors();
        saveOnClose();
        windowMotion.beginClose(System.nanoTime(), AuroraConfig.get().reducedMotion || !animateWindow(), () -> {
            if (this.minecraft != null) com.aurora.client.adapter.NativeUi.setScreen(this.minecraft, parent);
        });
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
