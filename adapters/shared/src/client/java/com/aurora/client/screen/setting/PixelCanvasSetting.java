package com.aurora.client.screen.setting;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.ui.component.Widget;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.util.CanvasTexture;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.screen.IconCatalog;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.util.AuroraAnim;
import com.aurora.client.util.AuroraShapes;
import com.aurora.client.util.AuroraTheme;
import com.aurora.client.util.GridDims;
import com.aurora.client.util.HoverAnim;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Pixel-canvas editor row for the crosshair CUSTOM style.
 *
 * <p><b>Rendering (performance fix, 2026-08-29):</b> the grid used to be
 * submitted as 4 {@code GuiGraphicsExtractor.fill()} calls per cell — every frame
 * (4,356 submissions + ~8.7k allocations at the 33×33 preset, ~12.8 ms
 * CPU/frame measured). The whole grid is now rasterized once into a
 * {@link CanvasTexture} (NativeImage → DynamicTexture) and drawn as ONE
 * blit per frame; the raster regenerates only when the pixels, the
 * resolution, the cell scale or the disabled state actually change. The
 * raster math replicates the old fill sequence pixel-for-pixel (see
 * {@link CanvasTexture#rasterInto}).
 *
 * <p><b>Resolution (free-form):</b> width × height text fields with an
 * Apply button. Values must be integers in [1, {@link #MAX_DIM}]; anything
 * else is rejected with an inline message. A Default button restores the
 * vanilla 15×15 crosshair shape (replicated pixel-for-pixel from
 * {@code minecraft:textures/gui/sprites/hud/crosshair.png}). Growing the
 * grid first runs a <em>measured</em> cost check — see below.
 *
 * <p><b>Measured-cost warning:</b> before committing a larger
 * resolution, a synthetic raster benchmark runs the exact regeneration
 * work at the requested size on the user's own machine
 * ({@link CanvasTexture#measureRasterMs}, off-thread). If the measured
 * cost exceeds {@link #WARN_REGEN_MS} per redraw — the per-frame budget
 * hit taken while actively drawing at that size — a warning panel shows
 * the real number (with CPU/GPU strings as supplementary context only)
 * and offers Apply anyway / Cancel. The decision is never based on
 * hardware-name heuristics, only on the measured render time.
 */
public class PixelCanvasSetting extends FeatureSetting {

    /** Hard upper bound per axis. The cached-raster path handles far
     *  larger grids, but memory (pixels + texture) and per-edit raster
     *  cost scale with cell count; 128 was measured comfortably cheap
     *  (see the [canvas-perf] verification logs) and is far beyond any
     *  sensible crosshair resolution. Not silently clamped: entering a
     *  larger value shows an error. */
    public static final int MAX_DIM = 128;

    /** Warn threshold (ms) for the measured per-frame cost of a new
     *  resolution (see {@link #startBenchmark}). 6 ms ≈ 36% of a 60 fps
     *  frame. Calibrated from the measurements behind the caching fix,
     *  not guessed. Volatile/non-final only so the verification rig can
     *  exercise the warning mechanism; treat it as a constant. */
    public static volatile double WARN_THRESHOLD_MS = 6.0;

    /** Benchmark iterations — enough for a stable mean, fast enough to
     *  feel instant (<150 ms even at the cap). */
    private static final int BENCH_ITERATIONS = 16;

    /** Per-fill() submission cost in ms, measured once on this machine
     *  (512 transparent, fully off-screen fills — same allocation +
     *  submission work, zero visible output). {@code -1} = not yet
     *  measured. Feeds the composite HUD cost estimate. */
    private static volatile double measuredPerFillMs = -1.0;
    private static final int PERFILL_PROBE_FILLS = 512;

    private static final int CANVAS_PAD = 4;

    /** Content margins matching SettingRowLayout (label at +12, right controls at width - 8). */
    private static final int LEFT_PAD = 12;
    private static final int RIGHT_PAD = 8;
    private static final int TOP_PAD = 6;
    private static final int BOT_PAD = 6;
    private static final int COL_GAP = 12;
    private static final int ROW_GAP = 6;
    private static final int BTN_GAP = 6;

    private static final int LABEL_H = 14;
    private static final int SIZE_ROW_H = 18;
    private static final int WARN_PANEL_H = 56;

    // Both control rows share the exact same total width (122 px):
    //   Size row:   [FIELD_W 28] + [SEP_W 14] + [FIELD_W 28] + [BTN_GAP 6] + [APPLY_W 46] = 122
    //   Action row: [CLEAR_BTN_W 58] + [BTN_GAP 6] + [DEFAULT_W 58]                       = 122
    private static final int FIELD_W = 28;
    // The compact control height other rows use (UiDensity.FIELD_H; was 16).
    private static final int FIELD_H = com.aurora.client.ui.util.UiDensity.FIELD_H;
    private static final int SEP_W = 14;
    private static final int APPLY_W = 46;
    private static final int CLEAR_BTN_W = 58;
    private static final int DEFAULT_W = 58;
    private static final int CLEAR_BTN_H = FIELD_H;
    static final int CONTROLS_W = FIELD_W + SEP_W + FIELD_W + BTN_GAP + APPLY_W;

    private static final int STATUS_ERR  = 0xFFFF6B6B;
    private static final int STATUS_INFO = 0xFF9AA5B8;

    /** Pure row geometry shared by renderGlassPass, render, height, and input. */
    record Layout(
            boolean sideBySide,
            int hintX,
            int contentLeft,
            int contentW,
            int labelY,
            int labelMaxW,
            int sizeRowY,
            int wx,
            int sepCenterX,
            int hx,
            int fieldY,
            int applyBtnX,
            int applyBtnY,
            int clearBtnX,
            int clearBtnY,
            int defaultBtnX,
            int defaultBtnY,
            int canvasX,
            int canvasY,
            int canvasW,
            int canvasH,
            int statusX,
            int statusY,
            int statusMaxW,
            int warnPanelX,
            int warnPanelY,
            int warnPanelW,
            int totalH) {

        boolean hasHintColumn() { return hintX >= 0; }
        boolean inlineActions() { return clearBtnX != wx; }

        // The heading, actions, rule and instructions span the height of the drawing area.
        private static int actionPitch(int canvasH) { return Math.max(28, (canvasH - SIZE_ROW_H) / 3); }
        int headingY() { return inlineActions() ? sizeRowY - actionPitch(canvasH) : sizeRowY; }
        int instructionY() { return Math.max(canvasY + canvasH - SIZE_ROW_H, sizeRowY + 2 * actionPitch(canvasH)); }
        int instructionRuleY() { return (sizeRowY + instructionY() + SIZE_ROW_H) / 2; }

        static Layout compute(int x, int y, int width, int canvasW, int canvasH,
                              int statusLines, int statusLinePitch, boolean hasWarn) {
            return compute(x, y, width, canvasW, canvasH, statusLines, statusLinePitch, hasWarn, false);
        }

        static Layout compute(int x, int y, int width, int canvasW, int canvasH,
                              int statusLines, int statusLinePitch, boolean hasWarn, boolean inspector) {
            return compute(x, y, width, canvasW, canvasH, statusLines, statusLinePitch, hasWarn, inspector, false);
        }

        static Layout compute(int x, int y, int width, int canvasW, int canvasH,
                              int statusLines, int statusLinePitch, boolean hasWarn, boolean inspector, boolean nested) {
            int contentLeft = x + LEFT_PAD;
            int contentRight = x + width - RIGHT_PAD;
            int contentW = Math.max(1, contentRight - contentLeft);
            boolean sideBySide = contentW >= CONTROLS_W + COL_GAP + canvasW;

            int available = contentW - canvasW - COL_GAP;
            // Match the adjacent cards, including both ten-unit content insets.
            int column = com.aurora.client.ui.util.SplitLayout.columnWidth(contentW + 20) - 20;
            boolean hintColumn = inspector && column >= CONTROLS_W + 76 && column - canvasW >= 116;
            boolean inline = inspector && !hintColumn && available >= 2 * CONTROLS_W + 24;
            int labelY = y + TOP_PAD;
            int top = inspector ? (nested ? y + 36 : labelY + 2) : labelY;
            int gap = inspector && canvasH >= 96 ? 10 : ROW_GAP;
            int pitch = inline ? actionPitch(canvasH) : 0;
            int stack = inline ? pitch + SIZE_ROW_H : SIZE_ROW_H + CLEAR_BTN_H + gap;
            int statusH = statusLines > 0 ? 5 + statusLines * statusLinePitch : 0;
            int inset = inspector ? (hintColumn ? Math.max(0, (canvasH - stack - statusH) / 2) : 0) : LABEL_H + ROW_GAP;
            int sizeRowY = top + inset + pitch;
            int fieldY = sizeRowY + (SIZE_ROW_H - FIELD_H) / 2;
            // On wide rows keep drawing instructions beside the grid, lined up with the actions.
            int controlsWidth = inline ? available - 16 : hintColumn ? column : CONTROLS_W;
            int wx = inline ? contentLeft : contentLeft + controlsWidth - CONTROLS_W;
            int sepCenterX = wx + FIELD_W + SEP_W / 2;
            int hx = wx + FIELD_W + SEP_W;
            int applyBtnX = hx + FIELD_W + BTN_GAP;
            int applyBtnY = sizeRowY + (SIZE_ROW_H - CLEAR_BTN_H) / 2;

            int actionRowY = inline ? sizeRowY : sizeRowY + SIZE_ROW_H + gap;
            int clearBtnX = inline ? contentLeft + controlsWidth - CONTROLS_W : wx;
            int clearBtnY = actionRowY;
            int defaultBtnX = clearBtnX + CLEAR_BTN_W + BTN_GAP;
            int defaultBtnY = actionRowY;

            int labelMaxW;
            int canvasX, canvasY;
            int statusX, statusY, statusMaxW;
            int bodyBottom;

            if (sideBySide) {
                int leftColW = inspector ? controlsWidth : available;
                labelMaxW = leftColW;
                statusX = contentLeft;
                statusY = actionRowY + CLEAR_BTN_H + 5;
                statusMaxW = leftColW;
                int controlsH = inset + stack + statusH;
                int bodyH = Math.max(canvasH, controlsH);
                if (inline) bodyH = Math.max(bodyH, 3 * pitch + SIZE_ROW_H);
                canvasX = contentRight - canvasW;
                canvasY = top + (bodyH - canvasH) / 2;
                bodyBottom = top + bodyH;
            } else {
                labelMaxW = contentW;
                canvasX = contentLeft + Math.max(0, (contentW - canvasW) / 2);
                canvasY = actionRowY + CLEAR_BTN_H + 8;
                statusX = contentLeft;
                statusY = canvasY + canvasH + 5;
                statusMaxW = contentW;
                bodyBottom = canvasY + canvasH + statusH;
            }

            int warnPanelY = bodyBottom + 6;
            int totalH = (bodyBottom - y) + BOT_PAD + (hasWarn ? WARN_PANEL_H + 6 : 0);
            return new Layout(
                    sideBySide, hintColumn ? contentRight - column : -1, contentLeft, contentW,
                    labelY, labelMaxW,
                    sizeRowY, wx, sepCenterX, hx, fieldY,
                    applyBtnX, applyBtnY,
                    clearBtnX, clearBtnY, defaultBtnX, defaultBtnY,
                    canvasX, canvasY, canvasW, canvasH,
                    statusX, statusY, statusMaxW,
                    contentLeft, warnPanelY, contentW, totalH);
        }
    }

    /**
     * The vanilla crosshair shape: 15×15, a 1-px-thick plus with 9-px
     * arms centered at (7,7) — 17 fully-opaque pixels, replicated from
     * {@code minecraft:textures/gui/sprites/hud/crosshair.png}. The
     * Default button commits this pattern at 15×15. (Vanilla blends the
     * sprite inverted; Aurora's custom canvas paints it with the
     * configured crosshair color, as with any painted pattern.)
     */
    private static final int VANILLA_SIZE = 15;

    private static boolean[] vanillaPattern() {
        boolean[] px = new boolean[VANILLA_SIZE * VANILLA_SIZE];
        for (int i = 3; i <= 11; i++) {
            px[7 * VANILLA_SIZE + i] = true;   // horizontal arm: row 7, cols 3..11
            px[i * VANILLA_SIZE + 7] = true;   // vertical arm: col 7, rows 3..11
        }
        return px;
    }

    private final Supplier<boolean[]> getter;
    private final Consumer<boolean[]> setter;
    private final IntSupplier widthGetter;
    private final IntConsumer widthSetter;
    private final IntSupplier heightGetter;
    private final IntConsumer heightSetter;
    private int lastWidth = 240;

    // Drag state
    private boolean dragging = false;
    private int dragButton = -1;
    private int lastCellX = -1, lastCellY = -1;

    private int canvasX, canvasY;
    private int clearBtnX, clearBtnY;
    private int sizeRowY;
    private int defaultBtnX, defaultBtnY;
    private int warnPanelX, warnPanelY, warnPanelW;

    // §8.3 canonical symmetric hover (Phase B): enter animates from rest,
    // exit mirrors raw progress — the legacy snap-in constructors are gone.
    private final HoverAnim clearHoverAnim = HoverAnim.symmetric(140L);
    private final HoverAnim defaultHoverAnim = HoverAnim.symmetric(140L);
    private final HoverAnim applyHoverAnim = HoverAnim.symmetric(140L);

    // Semantic action adapters (Phase B full adoption — ordinary discrete
    // text actions, not the deferred compact glyph family): each button
    // gains Tab focus (Button-family hairline), Enter/Space activation,
    // narration metadata, and exactly-one activation click through
    // MinecraftSemanticFeedback. Long-lived; bounds follow the row each
    // render (the KeyList add-pill pattern).
    private com.aurora.client.ui.interaction.SemanticActionControl clearControl;
    private com.aurora.client.ui.interaction.SemanticActionControl defaultControl;
    private com.aurora.client.ui.interaction.SemanticActionControl applyControl;

    // Free-form resolution input
    private final EditBox widthField;
    private final EditBox heightField;
    private int applyBtnX, applyBtnY;

    /** Inline status line under the size row: validation errors and
     *  confirmations. {@code null} = nothing shown. */
    private String status = null;
    private boolean statusIsError = false;

    // ---- Measured-cost warning state ----
    /** Resolution pending benchmark, or null. */
    private int[] benchPending = null;
    private long benchmarkRequest;
    private BenchmarkResult benchResult;
    private BenchmarkResult pendingDecision;
    private record BenchmarkResult(long request, int width, int height, double regenMs, double scanMs, double runs) {}
    /** Measured resolution awaiting the user's Apply-anyway/Cancel call. */
    private int[] warnPending = null;
    private double warnMeasuredMs = 0.0;
    private int warnBtnApplyX, warnBtnCancelX, warnBtnY;

    // ---- Cached-grid state (performance fix) ----
    private final CanvasTexture texture = new CanvasTexture();
    /** Bumped on every mutation (paint/erase/clear/resize). */
    private long editVersion = 0;
    /** Last array instance rasterized — catches external swaps (profile
     *  apply, reset) that don't go through our mutators. */
    private boolean[] rasterArray = null;

    public PixelCanvasSetting(String label,
                              Supplier<boolean[]> getter, Consumer<boolean[]> setter,
                              IntSupplier widthGetter, IntConsumer widthSetter,
                              IntSupplier heightGetter, IntConsumer heightSetter) {
        super(label);
        this.getter = getter;
        this.setter = setter;
        this.widthGetter = widthGetter;
        this.widthSetter = widthSetter;
        this.heightGetter = heightGetter;
        this.heightSetter = heightSetter;
        Font font = Minecraft.getInstance().font;
        widthField = new EditBox(font, 0, 0, FIELD_W, FIELD_H, Component.literal("W"));
        heightField = new EditBox(font, 0, 0, FIELD_W, FIELD_H, Component.literal("H"));
        for (EditBox f : new EditBox[]{widthField, heightField}) {
            f.setMaxLength(3);
            f.setBordered(false);
            f.setTextColor(AuroraTheme.IOS_LABEL);
            // digits only, live-stripped
            f.setResponder(s -> {
                String clean = s.replaceAll("[^0-9]", "");
                if (clean.length() > 3) clean = clean.substring(0, 3);
                if (!clean.equals(s)) f.setValue(clean);
            });
        }
        GridDims d = currentDims();
        widthField.setValue(String.valueOf(d.w));
        heightField.setValue(String.valueOf(d.h));
    }

    private boolean[] pixels() {
        return getter.get();
    }

    /** Effective dims for the current pixel array (explicit fields win,
     *  legacy perfect-square fallback covers old configs/profiles). */
    private GridDims currentDims() {
        boolean[] px = pixels();
        return GridDims.resolve(px == null ? 0 : px.length,
                widthGetter.getAsInt(), heightGetter.getAsInt());
    }

    private static void drawDimension(GuiGraphicsExtractor g, Font font, EditBox field, int mx, int my) {
        if (!MaterialSurface.inspector() || field.isFocused()) {
            field.extractRenderState(g, mx, my, 0f);
            return;
        }
        int x = field.getX(), y = field.getY();
        MaterialSurface.inspectorField(g, x, y, FIELD_W, FIELD_H, field.isMouseOver(mx, my));
        AuroraFontRenderer.drawCentered(g, font, field.getValue(), x + FIELD_W / 2,
                AuroraFontRenderer.textY(font, y, FIELD_H), MaterialSurface.color(ThemeToken.ON_BACKGROUND));
    }

    private static void drawHint(GuiGraphicsExtractor g, Font font, int x, int y, String icon, String text) {
        if (font.width(text) > 96) text = icon.equals("edit") ? "Left-click draws" : "Right-click erases";
        MaterialIconRenderer.drawIcon(g, font, IconCatalog.glyph(icon), x + 5, y + 9, 12,
                MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY));
        g.text(font, text, x + 15, AuroraFontRenderer.textY(font, y, SIZE_ROW_H),
                MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
    }

    @Override protected void measureCompactChildren(int width) {
        lastWidth = width;
    }

    static int inspectorCellSize(int rowWidth, int width, int height) {
        int room = rowWidth - LEFT_PAD - RIGHT_PAD - CONTROLS_W - COL_GAP - 2 * CANVAS_PAD;
        int limit = Math.min(120, room);
        return Math.clamp(limit / Math.max(1, Math.max(width, height)), 1, CanvasTexture.MAX_CELL_PX);
    }

    private int editorCellSize(int width, int height) {
        return MaterialSurface.inspector() ? inspectorCellSize(lastWidth, width, height)
                : CanvasTexture.cellPxFor(width, height);
    }

    private int getCellPx() {
        GridDims d = currentDims();
        return editorCellSize(d.w, d.h);
    }

    private int getCanvasW() { return currentDims().w * getCellPx() + CANVAS_PAD * 2; }
    private int getCanvasH() { return currentDims().h * getCellPx() + CANVAS_PAD * 2; }

    private java.util.List<String> statusLinesFor(Font tr, int maxW) {
        if (status == null || status.isEmpty() || tr == null) return java.util.List.of();
        return com.aurora.client.ui.util.WordWrap.lines(status, Math.max(40, maxW), 2, tr::width);
    }

    private Layout layoutFor(int x, int y, int width, Font tr) {
        int cw = getCanvasW();
        int ch = getCanvasH();
        boolean inspector = MaterialSurface.inspector();
        // The reach editor still has a title inside Indicators. The main editor has its own header.
        boolean nested = section() == null || !section().titles(this);
        boolean hasWarn = warnPending != null || benchPending != null;
        int pitch = tr != null ? com.aurora.client.ui.util.AuroraFontRenderer.linePitch(tr) : 11;
        // First pass finds status column width; status wraps within it (0..2 lines).
        Layout probe = Layout.compute(x, y, width, cw, ch, 0, pitch, hasWarn, inspector, nested);
        int lines = statusLinesFor(tr, probe.statusMaxW()).size();
        if (inspector && lines == 0 && probe.sideBySide() && !probe.hasHintColumn() && !probe.inlineActions()) {
            lines = 2;
            pitch = 34;
        }
        return lines == 0 ? probe : Layout.compute(x, y, width, cw, ch, lines, pitch, hasWarn, inspector, nested);
    }

    private int getControlH() {
        return layoutFor(0, 0, lastWidth, Minecraft.getInstance().font).totalH();
    }

    @Override public int baseHeight() { return getControlH(); }

    /**
     * Beside its controls the canvas can only end on a cell row: the controls column when it is the
     * taller part, else the last whole row of cells within {@code limit}.
     */
    @Override public int restCut(int limit, int width) {
        // The row's real width: the resting fit runs at layout, before the first render sets lastWidth.
        Layout l = layoutFor(0, 0, width, Minecraft.getInstance().font);
        int controlsBottom = l.clearBtnY() + CLEAR_BTN_H;
        int cell = getCellPx();
        int top = l.canvasY() + CANVAS_PAD;
        int cut = controlsBottom <= limit ? controlsBottom : -1;
        if (cell <= 0) return cut;
        for (int row = 1; row <= currentDims().h; row++) {
            int bottom = top + row * cell;
            if (bottom > limit) break;
            cut = Math.max(cut, bottom);
        }
        return cut;
    }
    @Override public int height()    { return getControlH() + descriptionHeight(lastWidth); }

    /**
     * Pre-dim surface (§6 convention 6): drives the W/H numeric fields' own
     * glass passes (EditBoxMixin carries the frame-stamp scheme), positioned
     * from the row geometry — the same rects render computes. The fields
     * only render when not disabled (render guards them), so the pass
     * guards identically.
     */
    @Override
    public void renderGlassPass(GuiGraphicsExtractor ctx, int x, int y, int width) {
        if (!com.aurora.client.ui.component.GlassSurface.passOpen()) return; // legacy frame order
        if (isDisabled()) return;
        Font tr = Minecraft.getInstance().font;
        if (tr == null) return;
        Layout lo = layoutFor(x, y, width, tr);
        widthField.setX(lo.wx());
        widthField.setY(lo.fieldY());
        widthField.setWidth(FIELD_W);
        heightField.setX(lo.hx());
        heightField.setY(lo.fieldY());
        heightField.setWidth(FIELD_W);
        if (widthField instanceof com.aurora.client.ui.component.GlassEditBox gw) gw.aurora$renderGlassPass(ctx);
        if (heightField instanceof com.aurora.client.ui.component.GlassEditBox gh) gh.aurora$renderGlassPass(ctx);
    }

    @Override
    public void render(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        lastWidth = width;
        Font tr = Minecraft.getInstance().font;
        if (tr == null) return;
        boolean disabled = isDisabled();

        probePerFillCost(ctx);
        consumeBenchmarkResult();
        decideBenchmark();

        Layout lo = layoutFor(x, y, width, tr);
        sizeRowY = lo.sizeRowY();
        applyBtnX = lo.applyBtnX();
        applyBtnY = lo.applyBtnY();
        clearBtnX = lo.clearBtnX();
        clearBtnY = lo.clearBtnY();
        defaultBtnX = lo.defaultBtnX();
        defaultBtnY = lo.defaultBtnY();
        canvasX = lo.canvasX();
        canvasY = lo.canvasY();
        warnPanelX = lo.warnPanelX();
        warnPanelY = lo.warnPanelY();
        warnPanelW = lo.warnPanelW();

        // Label (fitted within left column so it never collides with the canvas)
        if (MaterialSurface.inspector()) {
            int rule = com.aurora.client.theme.ThemeManager.withAlpha(MaterialSurface.color(ThemeToken.ON_BACKGROUND), 0x18);
            if (section() == null || !section().titles(this)) {
                var role = AuroraFontRenderer.Role.HEADING;
                var title = AuroraFontRenderer.role(AuroraFontRenderer.ellipsizeRole(tr, label, lo.labelMaxW(), role), role);
                int top = AuroraFontRenderer.roleTextY(tr, lo.labelY(), LABEL_H, role);
                int color = disabled ? MaterialSurface.color(ThemeToken.ON_BACKGROUND_MUTED) : MaterialSurface.inspectorInk();
                ctx.text(tr, title, lo.contentLeft(), top, color, false);
                ctx.fill(lo.contentLeft(), y + 25, lo.contentLeft() + lo.contentW(), y + 26, rule);
                trackLabelHover(tooltipKey(), this::currentDescription, lo.contentLeft(), top, tr.width(title),
                        tr.lineHeight, mouseX, mouseY, disabled);
            }
            if (lo.hasHintColumn()) {
                int divider = (lo.wx() + CONTROLS_W + lo.hintX()) / 2;
                ctx.fill(divider, lo.canvasY(), divider + 1, lo.canvasY() + lo.canvasH(), rule);
            }
        } else {
            renderLabelWithTooltip(ctx, AuroraFontRenderer.ellipsize(tr, label, lo.labelMaxW(), 0), lo.contentLeft(),
                    AuroraFontRenderer.textY(tr, lo.labelY(), LABEL_H), AuroraTheme.TEXT_PRIMARY, mouseX, mouseY, disabled);
        }

        // ---- Free-form resolution row: [W] × [H] [Apply] ----
        if (lo.inlineActions() || lo.wx() > lo.contentLeft()) {
            int text = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
            int headingY = lo.headingY();
            int patternX = lo.inlineActions() ? lo.clearBtnX() : lo.contentLeft();
            int patternY = lo.inlineActions() ? headingY : lo.clearBtnY();
            ctx.text(tr, "Grid size", lo.contentLeft(), AuroraFontRenderer.textY(tr, headingY, SIZE_ROW_H), text, false);
            ctx.text(tr, "Pattern", patternX, AuroraFontRenderer.textY(tr, patternY, CLEAR_BTN_H), text, false);
        }
        widthField.setX(lo.wx());
        widthField.setY(lo.fieldY());
        widthField.setWidth(FIELD_W);
        int sepW = tr.width("×");
        ctx.text(tr, "×", lo.sepCenterX() - sepW / 2,
                com.aurora.client.ui.util.AuroraFontRenderer.textY(tr, lo.sizeRowY(), SIZE_ROW_H),
                AuroraTheme.TEXT_SECONDARY, false);
        heightField.setX(lo.hx());
        heightField.setY(lo.fieldY());
        heightField.setWidth(FIELD_W);
        drawApplyButton(ctx, tr, mouseX, mouseY, disabled);

        if (!disabled) {
            drawDimension(ctx, tr, widthField, mouseX, mouseY);
            drawDimension(ctx, tr, heightField, mouseX, mouseY);
        }

        // ---- Action row: [Clear] [Default] — flush left and right with the size row above ----
        boolean clearHover = !disabled && Widget.inBounds(mouseX, mouseY, clearBtnX, clearBtnY, CLEAR_BTN_W, CLEAR_BTN_H);
        float chT = clearHoverAnim.update(clearHover);

        int clearFill   = disabled ? 0x22FFFFFF : AuroraAnim.lerpArgb(AuroraTheme.PANEL_OFF, AuroraTheme.PANEL_OFF_HOVER, chT);
        int clearBorder = disabled ? 0x33FFFFFF : AuroraAnim.lerpArgb(AuroraTheme.BORDER_OFF, AuroraTheme.BORDER_OFF_HOVER, chT);
        int clearText   = disabled ? AuroraTheme.TEXT_DIM : AuroraAnim.lerpArgb(AuroraTheme.TEXT_SECONDARY, AuroraTheme.TEXT_PRIMARY, chT);

        drawFace(ctx, tr, clearBtnX, clearBtnY, CLEAR_BTN_W, CLEAR_BTN_H, "Clear", clearFill, clearBorder, clearText, chT, disabled);
        if (clearControl == null) clearControl = createControl("Clear Canvas",
                "Erase every painted pixel from the custom crosshair canvas.", this::clearCanvas);
        clearControl.setBounds(clearBtnX, clearBtnY, CLEAR_BTN_W, CLEAR_BTN_H);
        clearControl.updatePointer(mouseX, mouseY);
        drawFocusHairline(ctx, clearControl, clearBtnX, clearBtnY, CLEAR_BTN_W, CLEAR_BTN_H, disabled);

        drawDefaultButton(ctx, tr, mouseX, mouseY, disabled);

        // Status line — wrapped cleanly in its column, never colliding with the canvas
        java.util.List<String> statusLines = statusLinesFor(tr, lo.statusMaxW());
        if (!statusLines.isEmpty()) {
            int pitch = com.aurora.client.ui.util.AuroraFontRenderer.linePitch(tr);
            int sy = lo.statusY();
            int color = statusIsError ? STATUS_ERR : STATUS_INFO;
            for (String line : statusLines) {
                ctx.text(tr, line, lo.statusX(), sy, color, false);
                sy += pitch;
            }
        }

        // On smaller canvases the status line and instructions share a slot.
        if (MaterialSurface.inspector() && lo.hasHintColumn()) {
            int hx = lo.hintX();
            drawHint(ctx, tr, hx, lo.sizeRowY(), "edit", "Left-click to draw");
            drawHint(ctx, tr, hx, lo.clearBtnY(), "ink_eraser", "Right-click to erase");
        } else if (MaterialSurface.inspector() && lo.sideBySide() && statusLines.isEmpty()) {
            int divider = lo.inlineActions() ? lo.instructionRuleY() : lo.statusY() + 8;
            ctx.fill(lo.contentLeft(), divider, lo.contentLeft() + lo.statusMaxW(), divider + 1,
                    com.aurora.client.theme.ThemeManager.withAlpha(MaterialSurface.color(ThemeToken.ON_BACKGROUND), 0x18));
            int hintY = lo.inlineActions() ? lo.instructionY() : divider + 10;
            drawHint(ctx, tr, lo.contentLeft(), hintY, "edit", "Left-click to draw");
            drawHint(ctx, tr, lo.inlineActions() ? lo.clearBtnX() : lo.contentLeft(),
                    lo.inlineActions() ? hintY : hintY + 28, "ink_eraser", "Right-click to erase");
        }

        // ---- Canvas ----
        boolean inspector = MaterialSurface.inspector();
        if (inspector) {
            MaterialSurface.inspectorField(ctx, canvasX, canvasY, lo.canvasW(), lo.canvasH(), false);
        } else {
            AuroraShapes.panel(ctx, canvasX, canvasY, lo.canvasW(), lo.canvasH(), AuroraTheme.PANEL_INSET, 0);
            AuroraShapes.outline(ctx, canvasX, canvasY, lo.canvasW(), lo.canvasH(), disabled ? 0x33FFFFFF : AuroraTheme.BORDER_OFF, 0);
        }

        boolean[] pixels = pixels();
        GridDims dims = currentDims();
        int cellPx = editorCellSize(dims.w, dims.h);

        if (dims.matches(pixels)) {
            // Cached raster: ONE blit per frame; regenerate only when the
            // pixels, dims, cell scale or disabled state changed.
            if (pixels != rasterArray) editVersion++; // external swap (profile/reset)
            long key = dims.w * 1_000_003L * 31L
                    ^ dims.h * 7919L
                    ^ cellPx * 104729L
                    ^ (disabled ? 0x55555555L : 0L)
                    ^ editVersion * 1_000_000_007L
                    ^ (inspector ? ~com.aurora.client.theme.ThemeManager.generation() : 0L);
            if (!texture.isCurrent(key)) {
                if (inspector) {
                    int panel = MaterialSurface.color(ThemeToken.MATERIAL_PANEL) | 0xff000000;
                    int ink = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
                    texture.regenerate(key, pixels, dims.w, dims.h, cellPx, disabled,
                            AuroraAnim.lerpArgb(panel, ink, .15f), AuroraAnim.lerpArgb(panel, ink, .06f));
                } else texture.regenerate(key, pixels, dims.w, dims.h, cellPx, disabled);
                rasterArray = pixels;
            }
            // At fractional scale a texel boundary can land on a pixel center. Bias the sample
            // slightly so interpolation error never breaks ties in opposite directions across a row.
            if (inspector) {
                ctx.pose().pushMatrix();
                ctx.pose().translate(.03125f, .03125f);
            }
            texture.blit(ctx, canvasX + CANVAS_PAD, canvasY + CANVAS_PAD, dims.w, dims.h, cellPx);
            if (inspector) ctx.pose().popMatrix();
        }

        // ---- Warning panel (bench running / measured cost over threshold) ----
        if (benchPending != null || warnPending != null) {
            int wpx = warnPanelX;
            int wpy = warnPanelY;
            int wpw = warnPanelW;
            RenderUtil.drawSquircle(ctx, wpx, wpy, wpw, WARN_PANEL_H, AuroraTheme.RADIUS_SMALL, 0x66301808);
            RenderUtil.drawSquircleOutline(ctx, wpx, wpy, wpw, WARN_PANEL_H, AuroraTheme.RADIUS_SMALL, 1.0f, 0xFFB98900);
            String l1;
            if (benchPending != null) {
                l1 = "Measuring render cost at " + benchPending[0] + "×" + benchPending[1] + "…";
            } else {
                l1 = warnPending[0] + "×" + warnPending[1] + " measured at "
                        + String.format(java.util.Locale.ROOT, "%.1f", warnMeasuredMs)
                        + " ms per redraw — may impact FPS while editing.";
            }
            int textW = Math.max(40, wpw - 16);
            ctx.text(tr, com.aurora.client.ui.util.AuroraFontRenderer.ellipsize(tr, l1, textW, 0),
                    wpx + 8, wpy + 6, AuroraTheme.TEXT_PRIMARY, false);
            String l2 = hardwareContext();
            ctx.text(tr, com.aurora.client.ui.util.AuroraFontRenderer.ellipsize(tr, l2, textW, 0),
                    wpx + 8, wpy + 6 + tr.lineHeight + 2, STATUS_INFO, false);

            warnBtnY = wpy + 6 + (tr.lineHeight + 2) * 2 + 2;
            warnBtnApplyX = wpx + 8;
            warnBtnCancelX = warnBtnApplyX + 92;
            drawWarnButton(ctx, tr, warnBtnApplyX, warnBtnY, 86, 16, "Apply Anyway",
                    mouseX, mouseY, warnPending == null);
            drawWarnButton(ctx, tr, warnBtnCancelX, warnBtnY, 64, 16, "Cancel",
                    mouseX, mouseY, warnPending == null);
        }

        renderDescription(ctx, x, y + lo.totalH(), width);
    }

    private void drawApplyButton(GuiGraphicsExtractor ctx, Font tr, int mouseX, int mouseY, boolean disabled) {
        boolean hover = !disabled && Widget.inBounds(mouseX, mouseY, applyBtnX, applyBtnY, APPLY_W, CLEAR_BTN_H);
        float t = applyHoverAnim.update(hover);
        int fill   = disabled ? 0x22FFFFFF : AuroraAnim.lerpArgb(AuroraTheme.PANEL_OFF, AuroraTheme.PANEL_OFF_HOVER, t);
        int border = disabled ? 0x33FFFFFF : AuroraAnim.lerpArgb(AuroraTheme.BORDER_OFF, AuroraTheme.BORDER_OFF_HOVER, t);
        int text   = disabled ? AuroraTheme.TEXT_DIM : AuroraAnim.lerpArgb(AuroraTheme.TEXT_SECONDARY, AuroraTheme.TEXT_PRIMARY, t);
        drawFace(ctx, tr, applyBtnX, applyBtnY, APPLY_W, CLEAR_BTN_H, "Apply", fill, border, text, t, disabled);
        if (applyControl == null) applyControl = createControl("Apply Resolution",
                "Apply the entered canvas width and height.", this::onApplyClicked);
        applyControl.setBounds(applyBtnX, applyBtnY, APPLY_W, CLEAR_BTN_H);
        applyControl.updatePointer(mouseX, mouseY);
        drawFocusHairline(ctx, applyControl, applyBtnX, applyBtnY, APPLY_W, CLEAR_BTN_H, disabled);
    }

    private void drawDefaultButton(GuiGraphicsExtractor ctx, Font tr, int mouseX, int mouseY, boolean disabled) {
        boolean hover = !disabled && Widget.inBounds(mouseX, mouseY, defaultBtnX, defaultBtnY, DEFAULT_W, CLEAR_BTN_H);
        float t = defaultHoverAnim.update(hover);
        int fill   = disabled ? 0x22FFFFFF : AuroraAnim.lerpArgb(AuroraTheme.PANEL_OFF, AuroraTheme.PANEL_OFF_HOVER, t);
        int border = disabled ? 0x33FFFFFF : AuroraAnim.lerpArgb(AuroraTheme.BORDER_OFF, AuroraTheme.BORDER_OFF_HOVER, t);
        int text   = disabled ? AuroraTheme.TEXT_DIM : AuroraAnim.lerpArgb(AuroraTheme.TEXT_SECONDARY, AuroraTheme.TEXT_PRIMARY, t);
        drawFace(ctx, tr, defaultBtnX, defaultBtnY, DEFAULT_W, CLEAR_BTN_H, "Default", fill, border, text, t, disabled);
        if (defaultControl == null) defaultControl = createControl("Restore Default Shape",
                "Restore the vanilla 15×15 crosshair shape.", this::applyVanillaDefault);
        defaultControl.setBounds(defaultBtnX, defaultBtnY, DEFAULT_W, CLEAR_BTN_H);
        defaultControl.updatePointer(mouseX, mouseY);
        drawFocusHairline(ctx, defaultControl, defaultBtnX, defaultBtnY, DEFAULT_W, CLEAR_BTN_H, disabled);
    }

    /** The Button-family geometry-following focus hairline (EnumSetting's
     *  idiom): visible without hover, never while disabled. */
    private void drawFocusHairline(GuiGraphicsExtractor ctx,
                                   com.aurora.client.ui.interaction.SemanticActionControl control,
                                   int bx, int by, int bw, int bh, boolean disabled) {
        if (disabled || control == null || !control.isFocused()) return;
        RenderUtil.drawRoundedOutlineAA(ctx, bx, by, bw, bh, MaterialSurface.inspector() ? bh / 2f : AuroraTheme.RADIUS_SMALL, 1.0f,
                com.aurora.client.theme.ThemeManager.withAlpha(
                        com.aurora.client.theme.ThemeManager.color(com.aurora.client.theme.ThemeToken.ACCENT), 0x99));
    }

    /** Lazy semantic-control factory (the KeyList add-pill pattern). */
    private com.aurora.client.ui.interaction.SemanticActionControl createControl(
            String name, String description, Runnable onActivate) {
        return new com.aurora.client.ui.interaction.SemanticActionControl(
                com.aurora.client.ui.interaction.SemanticAction.button(
                        Component.literal(name),
                        () -> Component.literal(description),
                        () -> Component.empty(),
                        () -> !isDisabled(),
                        onActivate),
                com.aurora.client.ui.interaction.MinecraftSemanticFeedback.INSTANCE,
                null,
                com.aurora.client.ui.interaction.SemanticActionControl.PointerRouting.MANUAL);
    }

    /** The row's three semantic actions, in visual/read order
     *  (Clear sits in the label row above the size row's Apply/Default). */
    @Override
    public java.util.List<com.aurora.client.ui.interaction.SemanticActionControl> interactionControls() {
        // Lazily materialize so the list exists before the first render
        // (the host registers at screen open, which precedes render).
        if (clearControl == null) clearControl = createControl("Clear Canvas",
                "Erase every painted pixel from the custom crosshair canvas.", this::clearCanvas);
        if (defaultControl == null) defaultControl = createControl("Restore Default Shape",
                "Restore the vanilla 15×15 crosshair shape.", this::applyVanillaDefault);
        if (applyControl == null) applyControl = createControl("Apply Resolution",
                "Apply the entered canvas width and height.", this::onApplyClicked);
        return java.util.List.of(clearControl, applyControl, defaultControl);
    }

    private void drawWarnButton(GuiGraphicsExtractor ctx, Font tr, int bx, int by, int bw, int bh,
                                String lbl, int mouseX, int mouseY, boolean enabled) {
        boolean hover = enabled && Widget.inBounds(mouseX, mouseY, bx, by, bw, bh);
        int fill = enabled ? (hover ? 0x66FFFFFF : 0x44FFFFFF) : 0x22FFFFFF;
        int text = enabled ? AuroraTheme.TEXT_PRIMARY : AuroraTheme.TEXT_DIM;
        drawFace(ctx, tr, bx, by, bw, bh, lbl, fill, 0x44FFFFFF, text, hover ? 1f : 0f, !enabled);
    }

    /**
     * One row button. Unified screens use the shared raised field face that every other
     * setting-row button wears (dropdowns, keybind pills, row actions), with a centred,
     * fitted label; legacy screens keep the outlined flat chip.
     */
    private static void drawFace(GuiGraphicsExtractor ctx, Font tr, int bx, int by, int bw, int bh, String label,
                                 int fill, int border, int text, float hover, boolean disabled) {
        int textY = com.aurora.client.ui.util.AuroraFontRenderer.textY(tr, by, bh);
        if (com.aurora.client.ui.component.MaterialSurface.unified()) {
            if (MaterialSurface.inspector()) {
                boolean apply = !disabled && label.equals("Apply");
                if (apply) text = MaterialSurface.inspectorInk();
                if (!disabled && label.equals("Clear")) text = AuroraAnim.lerpArgb(MaterialSurface.color(ThemeToken.STATUS_ERROR),
                        MaterialSurface.color(ThemeToken.ON_BACKGROUND), .25f);
                int outline = hover > 0 && !disabled ? MaterialSurface.inspectorInk()
                        : com.aurora.client.theme.ThemeManager.withAlpha(text, apply ? 0x88 : 0x58);
                MaterialSurface.cached(ctx, bx, by, bw, bh, bh / 2f,
                        apply ? MaterialSurface.selectedFill() : 0, outline, 0, false);
            } else MaterialSurface.field(ctx, bx, by, bw, bh, AuroraTheme.RADIUS_SMALL, hover, disabled);
            int room = Math.max(0, bw - 2 * com.aurora.client.ui.util.TextAlignment.FACE_PAD);
            com.aurora.client.ui.util.AuroraFontRenderer.drawCentered(ctx, tr,
                    com.aurora.client.ui.util.AuroraFontRenderer.ellipsize(tr, label, room, 1), bx + bw / 2f, textY, text);
            return;
        }
        RenderUtil.drawSquircle(ctx, bx, by, bw, bh, AuroraTheme.RADIUS_SMALL, fill);
        RenderUtil.drawSquircleOutline(ctx, bx, by, bw, bh, AuroraTheme.RADIUS_SMALL, 1.0f, border);
        ctx.text(tr, label, bx + (bw - tr.width(label)) / 2, textY, text, false);
    }

    /** Supplementary context line for the warning — explicitly NOT the
     *  basis of the cost decision (that is the measured ms), just shown
     *  for orientation. Cached after first use. */
    private String hwContext = null;

    private String hardwareContext() {
        if (hwContext == null) {
            String gpu = "unknown GPU";
            try {
                String r = com.aurora.client.adapter.NativeUi.gpuRenderer();
                if (r != null && !r.isBlank()) gpu = r.trim();
            } catch (Throwable ignored) {
            }
            hwContext = gpu + " · " + Runtime.getRuntime().availableProcessors() + " CPU cores (cost above is measured)";
        }
        return hwContext;
    }

    // ===== Resolution input: validation / benchmark / apply =====

    /** Parses and validates the two fields; null + status message on bad input. */
    private int[] parseFields() {
        String ws = widthField.getValue().trim();
        String hs = heightField.getValue().trim();
        if (ws.isEmpty() || hs.isEmpty()) {
            status = "Enter width and height."; statusIsError = true;
            return null;
        }
        int w, h;
        try {
            w = Integer.parseInt(ws);
            h = Integer.parseInt(hs);
        } catch (NumberFormatException e) {
            status = "Width and height must be numbers."; statusIsError = true;
            return null;
        }
        if (w <= 0 || h <= 0) {
            status = "Width and height must be at least 1."; statusIsError = true;
            return null;
        }
        if (w > MAX_DIM || h > MAX_DIM) {
            status = "Maximum resolution is " + MAX_DIM + "×" + MAX_DIM + "."; statusIsError = true;
            return null;
        }
        return new int[]{w, h};
    }

    private void onApplyClicked() {
        int[] wh = parseFields();
        if (wh == null) return;
        GridDims cur = currentDims();
        if (wh[0] == cur.w && wh[1] == cur.h) {
            status = "Already " + wh[0] + "×" + wh[1] + "."; statusIsError = false;
            return;
        }
        // Only growing the grid can raise the cost — shrinking is always safe.
        if (wh[0] * wh[1] > cur.w * cur.h) {
            startBenchmark(wh[0], wh[1]);
        } else {
            applyResize(wh[0], wh[1]);
        }
    }

    private void startBenchmark(int w, int h) {
        if (benchPending != null) return; // one flight at a time
        int cellPx = editorCellSize(w, h);
        benchPending = new int[]{w, h};
        status = null;
        long request;
        synchronized (this) {
            request = ++benchmarkRequest;
        }
        Thread t = new Thread(() -> {
            // Measured-on-this-machine components at the requested size:
            // (a) the editor's per-edit raster regen, (b) the in-game
            // per-frame run scan. The scan's fill submissions are priced
            // in decideBenchmark with the locally measured per-fill cost.
            double regenMs = CanvasTexture.measureRasterMs(w, h, cellPx, BENCH_ITERATIONS);
            double[] scan = CanvasTexture.measureHudScan(w, h, BENCH_ITERATIONS);
            synchronized (this) {
                if (request != benchmarkRequest) return;
                benchResult = new BenchmarkResult(request, w, h, regenMs, scan[0], scan[1]);
            }
        }, "Aurora-CanvasCostProbe");
        t.setDaemon(true);
        t.start();
    }

    /** Render-thread handoff of the off-thread benchmark result. */
    private void consumeBenchmarkResult() {
        synchronized (this) {
            BenchmarkResult result = benchResult;
            benchResult = null;
            if (result == null || result.request() != benchmarkRequest) return;
            pendingDecision = result;
        }
        decideBenchmark();
    }

    /** Composites the measured parts and warns/applies. Re-entered each
     *  frame until the per-fill probe has finished, so the composite
     *  always prices the fill submissions with a real measurement. */
    private void decideBenchmark() {
        BenchmarkResult res = pendingDecision;
        if (res == null || res.request() != benchmarkRequest) return;
        if (measuredPerFillMs <= 0) return; // probe still pending (it runs while benchPending != null)

        pendingDecision = null;
        int w = res.width(), h = res.height();
        double regenMs = res.regenMs(), scanMs = res.scanMs();
        double runs = res.runs();
        double fillMs = runs * measuredPerFillMs;
        double totalMs = regenMs + scanMs + fillMs;

        if (benchPending != null && benchPending[0] == w && benchPending[1] == h) {
            benchPending = null;
        }
        AuroraClientLog.log(w, h, totalMs, regenMs, scanMs, fillMs, (long) runs, hardwareContext());
        if (totalMs > WARN_THRESHOLD_MS) {
            warnPending = new int[]{w, h};
            warnMeasuredMs = totalMs;
            status = null;
        } else {
            applyResize(w, h);
        }
    }

    /** One-time machine probe of the real per-fill() submission cost:
     *  512 fully transparent, off-screen fills — identical allocation +
     *  submission work, invisible output. Runs on the render thread the
     *  first time a benchmark is pending; ~1 ms once per session. */
    private void probePerFillCost(GuiGraphicsExtractor ctx) {
        if (measuredPerFillMs > 0 || benchPending == null) return;
        long t0 = System.nanoTime();
        for (int i = 0; i < PERFILL_PROBE_FILLS; i++) {
            ctx.fill(-1000, -1000, -990, -990, 0x00000000);
        }
        measuredPerFillMs = (System.nanoTime() - t0) / 1_000_000.0 / PERFILL_PROBE_FILLS;
        com.aurora.client.AuroraClient.LOGGER.info(
                "[canvas-cost] per-fill() submission cost on this machine: {} ms",
                String.format(java.util.Locale.ROOT, "%.4f", measuredPerFillMs));
    }

    /** Clear action (unchanged semantics): zero the pixel array in place,
     *  one edit-version bump, one save. */
    private void clearCanvas() {
        boolean[] pixels = pixels();
        if (pixels != null) {
            for (int i = 0; i < pixels.length; i++) pixels[i] = false;
            editVersion++;
            AuroraConfig.save();
        }
    }

    /** Commits the vanilla 15×15 crosshair shape (Default button). A
     *  fixed, curated pattern — skips the measured-cost flow, and cancels
     *  any in-flight benchmark/warning for a manual entry. */
    private void applyVanillaDefault() {
        invalidateBenchmark();
        setter.accept(vanillaPattern());
        widthSetter.accept(VANILLA_SIZE);
        heightSetter.accept(VANILLA_SIZE);
        widthField.setValue(String.valueOf(VANILLA_SIZE));
        heightField.setValue(String.valueOf(VANILLA_SIZE));
        editVersion++;
        warnPending = null;
        widthField.setFocused(false);
        heightField.setFocused(false);
        releaseFocus();
        AuroraConfig.save();
        status = "Restored the vanilla " + VANILLA_SIZE + "×" + VANILLA_SIZE + " crosshair shape.";
        statusIsError = false;
    }

    /** Commits the new resolution: re-center-copies the old pattern,
     *  writes dims + pixels, saves. */
    private void applyResize(int newW, int newH) {
        GridDims old = currentDims();
        boolean[] oldPixels = pixels();
        boolean[] newPixels = new boolean[newW * newH];

        if (oldPixels != null && old.matches(oldPixels)) {
            int offX = newW / 2 - old.w / 2;
            int offY = newH / 2 - old.h / 2;
            for (int py = 0; py < old.h; py++) {
                for (int px = 0; px < old.w; px++) {
                    if (oldPixels[py * old.w + px]) {
                        int nx = px + offX;
                        int ny = py + offY;
                        if (nx >= 0 && nx < newW && ny >= 0 && ny < newH) {
                            newPixels[ny * newW + nx] = true;
                        }
                    }
                }
            }
        } else {
            newPixels[newH / 2 * newW + newW / 2] = true;
        }

        setter.accept(newPixels);
        widthSetter.accept(newW);
        heightSetter.accept(newH);
        editVersion++;
        warnPending = null;
        AuroraConfig.save();
        status = "Grid set to " + newW + "×" + newH + ".";
        statusIsError = false;
    }

    /** Tiny indirection so the benchmark log line reads cleanly. */
    private static final class AuroraClientLog {
        static void log(int w, int h, double totalMs, double regenMs, double scanMs,
                        double fillMs, long runs, String hw) {
            com.aurora.client.AuroraClient.LOGGER.info(
                    "[canvas-cost] {}x{} measured {} ms/frame total on this machine "
                            + "(redraw {} + in-game scan {} + {} fills×{} ) ({})",
                    w, h,
                    String.format(java.util.Locale.ROOT, "%.2f", totalMs),
                    String.format(java.util.Locale.ROOT, "%.2f", regenMs),
                    String.format(java.util.Locale.ROOT, "%.2f", scanMs),
                    String.format(java.util.Locale.ROOT, "%.2f", fillMs), runs, hw);
        }
    }

    // ===== Input routing =====

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button, int rowX, int rowY, int rowWidth) {
        if (isDisabled()) return false;

        // Warning panel (C-8 modality): the panel owns its region — clicks
        // inside it never leak through to the canvas or other controls.
        // The buttons act only in the decision state (warnPending); during
        // measuring they are painted disabled and their clicks are
        // consumed-but-inert, the disabled-button discipline everywhere
        // else (the pre-C-8 fall-through let a measuring-state click on
        // the disabled buttons escape the panel).
        if ((warnPending != null || benchPending != null) && button == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) {
            int wpy = warnPanelY;
            int wpx = warnPanelX;
            int wpw = warnPanelW;
            if (mouseX >= wpx && mouseX < wpx + wpw && mouseY >= wpy && mouseY < wpy + WARN_PANEL_H) {
                if (warnPending != null && mouseY >= warnBtnY && mouseY < warnBtnY + 16) {
                    if (mouseX >= warnBtnApplyX && mouseX < warnBtnApplyX + 86) {
                        applyResize(warnPending[0], warnPending[1]);
                        return true;
                    }
                    if (mouseX >= warnBtnCancelX && mouseX < warnBtnCancelX + 64) {
                        warnPending = null;
                        status = "Kept current resolution.";
                        statusIsError = false;
                        return true;
                    }
                }
                return true; // panel body / measuring-state buttons: inert, consumed
            }
        }

        // Resolution fields.
        if (button == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT && mouseY >= sizeRowY && mouseY < sizeRowY + SIZE_ROW_H) {
            boolean onW = mouseX >= widthField.getX() && mouseX < widthField.getX() + FIELD_W;
            boolean onH = mouseX >= heightField.getX() && mouseX < heightField.getX() + FIELD_W;
            if (onW || onH) {
                widthField.setFocused(onW);
                heightField.setFocused(onH);
                requestFocus();
                return true;
            }
            widthField.setFocused(false);
            heightField.setFocused(false);

            if (Widget.inBounds(mouseX, mouseY, applyBtnX, applyBtnY, APPLY_W, CLEAR_BTN_H)) {
                // Semantic host owns activation (one activation click, enabled
                // gate, narration); consume-but-inert on rejection.
                if (applyControl != null && applyControl.isAvailable()) {
                    return applyControl.activateFromPointer(mouseX, mouseY, button);
                }
                onApplyClicked();
                return true;
            }
        }

        // Default button: restore the vanilla 15×15 pattern.
        if (button == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT
                && Widget.inBounds(mouseX, mouseY, defaultBtnX, defaultBtnY, DEFAULT_W, CLEAR_BTN_H)) {
            if (defaultControl != null && defaultControl.isAvailable()) {
                return defaultControl.activateFromPointer(mouseX, mouseY, button);
            }
            applyVanillaDefault();
            return true;
        }

        // Clear button.
        if (button == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT
                && Widget.inBounds(mouseX, mouseY, clearBtnX, clearBtnY, CLEAR_BTN_W, CLEAR_BTN_H)) {
            if (clearControl != null && clearControl.isAvailable()) {
                return clearControl.activateFromPointer(mouseX, mouseY, button);
            }
            clearCanvas();
            return true;
        }

        // Canvas hits.
        int[] cell = cellAt(mouseX, mouseY);
        if (cell == null) return false;
        if (button != com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT && button != com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_RIGHT) return false;

        widthField.setFocused(false);
        heightField.setFocused(false);
        releaseFocus();

        fillLine(cell[0], cell[1], cell[0], cell[1], button == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
        dragging = true;
        dragButton = button;
        lastCellX = cell[0];
        lastCellY = cell[1];
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dx, double dy,
                                int rowX, int rowY, int rowWidth) {
        if (!dragging || button != dragButton || isDisabled()) return false;

        int[] cell = cellAt(mouseX, mouseY);
        if (cell == null) {
            return true;
        }
        if (cell[0] == lastCellX && cell[1] == lastCellY) return true;

        fillLine(lastCellX, lastCellY, cell[0], cell[1], button == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
        lastCellX = cell[0];
        lastCellY = cell[1];
        return true;
    }

    @Override
    public void onInteractionAvailabilityChanged(boolean available) {
        if (available) return;
        if (widthField != null) widthField.setFocused(false);
        if (heightField != null) heightField.setFocused(false);
        dragging = false;
        dragButton = -1;
        releaseFocus();
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (dragging && button == dragButton) {
            dragging = false;
            dragButton = -1;
            lastCellX = -1;
            lastCellY = -1;
            AuroraConfig.save();
            return true;
        }
        return false;
    }

    @Override
    public boolean onKeyPress(net.minecraft.client.input.KeyEvent _kev) {
        for (EditBox f : new EditBox[]{widthField, heightField}) {
            if (f.isFocused()) {
                if (_kev.key() == com.mojang.blaze3d.platform.InputConstants.KEY_RETURN) {
                    onApplyClicked();
                    return true;
                }
                // C-8 Escape rule: unfocus + consume while a W/H field is
                // active (vanilla EditBox ignores Escape, so the press used
                // to fall through and close the whole screen); the second
                // press reaches the screen.
                if (_kev.key() == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) {
                    widthField.setFocused(false);
                    heightField.setFocused(false);
                    releaseFocus();
                    return true;
                }
                return f.keyPressed(_kev);
            }
        }
        return false;
    }

    @Override
    public boolean onCharTyped(net.minecraft.client.input.CharacterEvent _ev) {
        for (EditBox f : new EditBox[]{widthField, heightField}) {
            if (f.isFocused()) {
                return f.charTyped(_ev);
            }
        }
        return false;
    }

    // ===== Detail-screen lifecycle =====

    @Override
    public void onDetailScreenOpen() {
        // Normalize legacy configs: if the dim fields don't describe the
        // pixel array (old perfect-square data), adopt the resolved dims
        // so the schema converges on first visit.
        boolean[] px = pixels();
        GridDims d = GridDims.resolve(px == null ? 0 : px.length,
                widthGetter.getAsInt(), heightGetter.getAsInt());
        if (px != null && px.length != d.w * d.h) {
            // unresolvable array — reset to factory default canvas
            boolean[] fresh = new boolean[GridDims.DEFAULT * GridDims.DEFAULT];
            fresh[GridDims.DEFAULT / 2 * GridDims.DEFAULT + GridDims.DEFAULT / 2] = true;
            setter.accept(fresh);
            widthSetter.accept(GridDims.DEFAULT);
            heightSetter.accept(GridDims.DEFAULT);
            editVersion++;
            d = GridDims.of(GridDims.DEFAULT, GridDims.DEFAULT);
        } else if (widthGetter.getAsInt() != d.w || heightGetter.getAsInt() != d.h) {
            widthSetter.accept(d.w);
            heightSetter.accept(d.h);
        }
        widthField.setValue(String.valueOf(d.w));
        heightField.setValue(String.valueOf(d.h));
        status = null;
        warnPending = null;
        invalidateBenchmark();
    }

    @Override
    public void onDetailScreenClose() {
        invalidateBenchmark();
        widthField.setFocused(false);
        heightField.setFocused(false);
        releaseFocus();
        texture.retire();
        rasterArray = null;
    }

    private synchronized void invalidateBenchmark() {
        benchmarkRequest++;
        benchPending = null;
        benchResult = null;
        pendingDecision = null;
    }

    // ===== Painting =====

    private int[] cellAt(double mouseX, double mouseY) {
        int gridLeft = canvasX + CANVAS_PAD;
        int gridTop  = canvasY + CANVAS_PAD;
        int relX = (int) Math.floor(mouseX - gridLeft);
        int relY = (int) Math.floor(mouseY - gridTop);
        if (relX < 0 || relY < 0) return null;
        int cellPx = getCellPx();
        int gx = relX / cellPx;
        int gy = relY / cellPx;
        GridDims d = currentDims();
        if (gx < 0 || gx >= d.w) return null;
        if (gy < 0 || gy >= d.h) return null;
        return new int[] { gx, gy };
    }

    private void fillLine(int x0, int y0, int x1, int y1, boolean setOn) {
        boolean[] pixels = pixels();
        if (pixels != null && stroke(pixels, currentDims().w, x0, y0, x1, y1, setOn)) editVersion++;
    }

    /** Bresenham visits one pixel per step of the longer axis, including both endpoints. */
    static boolean stroke(boolean[] pixels, int width, int x0, int y0, int x1, int y1, boolean setOn) {
        if (width <= 0 || Math.min(x0, x1) < 0 || Math.max(x0, x1) >= width
                || Math.min(y0, y1) < 0 || Math.max(y0, y1) >= pixels.length / width) return false;
        int dx = Math.abs(x1 - x0);
        int dy = Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1;
        int sy = y0 < y1 ? 1 : -1;
        int err = dx - dy;

        boolean changed = false;
        for (int remaining = Math.max(dx, dy); remaining >= 0; remaining--) {
            int index = y0 * width + x0;
            changed |= pixels[index] != setOn;
            pixels[index] = setOn;
            int e2 = 2 * err;
            if (e2 > -dy) { err -= dy; x0 += sx; }
            if (e2 < dx)  { err += dx; y0 += sy; }
        }
        return changed;
    }
}

