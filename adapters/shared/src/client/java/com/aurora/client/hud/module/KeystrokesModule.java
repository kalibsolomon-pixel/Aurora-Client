package com.aurora.client.hud.module;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.impl.ClickTrackerFeature;
import com.aurora.client.hud.HudAnchor;
import com.aurora.client.hud.KeycapRenderer;
import com.aurora.client.ui.text.SdfTextSupport;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.util.AuroraKey;
import com.aurora.client.theme.KeycapProfile;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.mojang.blaze3d.platform.InputConstants;
import com.aurora.client.adapter.NativeFabric;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * Keystrokes overlay — flat (Lunar-style) or sculpted Cherry-profile keycaps in one
 * cohesive panel. Every style travels while pressed and picks up the configured accent.
 *
 * <p>Layout, top to bottom (every row optional):
 * <pre>
 *        [W]
 *   [A] [S] [D]          movement (follows vanilla movement binds)
 *   [L]  [M]  [R]        mouse buttons, arranged like a mouse
 *      L: 4  R: 2        rolling CPS (1-second window)
 *   [  space  ]          jump
 *   [SNEAK] [SPRINT]     sneak / sprint binds
 *   [Q] [E] [F] ...      user-configured extra keys, rows of three
 * </pre>
 *
 * <p>Input detection reuses the parts of this mod that already work:
 * movement/mouse/space/sneak via polled vanilla {@code KeyMapping.isDown()}
 * (rebind-aware, doesn't consume presses), CPS via {@link ClickTrackerFeature}'s
 * event-based trackers, extra keys via raw GLFW state through {@link AuroraKey}.
 *
 * <p>Rendering budget: no per-frame allocations. Labels are cached (refreshed
 * every 2 s to pick up rebinding), the CPS string is rebuilt at most 10x/s via
 * {@link CachedValue}, key shapes are cached device-resolution templates (one
 * blit each), and the press animation is one interruptible ease-out per slot.
 */
public class KeystrokesModule extends HudModule {
    public static final String ID = "keystrokes";

    // ---- Intrinsic geometry (scale = 1) ----
    /** Square key cell edge. */
    private static final int CELL = 22;
    /** Gap between keys and between rows. */
    private static final int GAP = 3;
    /** Cluster width: three key columns. */
    private static final int WIDTH = CELL * 3 + GAP * 2;
    private static final int SPACE_H = 16;
    private static final int CPS_H = 11;
    private static final int EXTRA_COLS = 3;
    /** Rendered extra-key slot cap. */
    public static final int MAX_EXTRA_KEYS = 12;

    // ---- Slot indices into press[] / labels[] ----
    private static final int SLOT_W = 0, SLOT_A = 1, SLOT_S = 2, SLOT_D = 3;
    private static final int SLOT_LMB = 4, SLOT_MMB = 5, SLOT_RMB = 6;
    private static final int SLOT_SPACE = 7, SLOT_SNEAK = 8, SLOT_SPRINT = 9;
    private static final int SLOT_EXTRA0 = 10;
    private static final int SLOTS = SLOT_EXTRA0 + MAX_EXTRA_KEYS;

    // ---- Palette ----
    /** Idle key fill: ~18% white glass over the backing panel. */
    private static int idleBackground() {
        return com.aurora.client.theme.ThemeManager.withAlpha(com.aurora.client.theme.ThemeManager.color(
                com.aurora.client.theme.ThemeToken.SURFACE),0xEE);
    }

    // ---- Press motion (premium-design press/recovery vocabulary) ----
    /** Press lands fast so the cap tracks the finger; release settles a little slower. */
    static final long PRESS_NS = 70_000_000L, RELEASE_NS = 140_000_000L;

    private final float[] press = new float[SLOTS];
    private final float[] pressFrom = new float[SLOTS];
    private final boolean[] pressTarget = new boolean[SLOTS];
    private final long[] pressStart = new long[SLOTS], pressLeg = new long[SLOTS];
    private int visibleMask;
    private final KeycapRenderer keycaps = new KeycapRenderer();

    // ---- Label cache (bind names change only when keys are rebound) ----
    private static final long LABEL_REFRESH_NS = 2_000_000_000L;
    private final String[] labels = new String[SLOTS];
    private final int[] labelWidths = new int[SLOTS];
    private final float[] labelInkMid = new float[SLOTS];
    private final Component[] slotComponents = new Component[SLOTS];
    private final com.aurora.client.hud.HudTextPainter.Slot[] legendSlots = createTextSlots(SLOTS);
    private final com.aurora.client.hud.HudTextPainter.Slot[] cpsSlots = createTextSlots(3);
    private net.minecraft.network.chat.Style slotComponentStyle;
    private int labelRevision;
    private int rowWidestRevision = -1, rowWidestMask = -1;
    private int widestMove, widestMouse, widestSpace, widestSneakSprint, widestCustom;
    private final HudTextCache textCache = new HudTextCache(3);
    private long labelStampNs;
    private boolean labelStampSet;

    private static com.aurora.client.hud.HudTextPainter.Slot[] createTextSlots(int n) {
        var slots = new com.aurora.client.hud.HudTextPainter.Slot[n];
        for (int i = 0; i < n; i++) slots[i] = new com.aurora.client.hud.HudTextPainter.Slot();
        return slots;
    }
    private long labelStyleKey = Long.MIN_VALUE;
    private Font labelFont;
    private net.minecraft.locale.Language labelLanguage;
    private int labelExtraFingerprint = Integer.MIN_VALUE;

    /** Pre-baked "N CPS" labels for 0..63 so CPS polling allocates nothing in steady state. */
    private static final String[] CPS_LABELS = new String[64];
    private static final long CPS_REFRESH_MS = 100L;
    private long nextCpsMs = Long.MIN_VALUE;
    private int lastLeftCps = Integer.MIN_VALUE;
    private int lastRightCps = Integer.MIN_VALUE;
    private String cachedCpsLine = "L: 0   R: 0";
    private String cachedLeftCps = "0 CPS";
    private String cachedRightCps = "0 CPS";
    private int cachedCpsLineWidth = -1, cachedLeftCpsWidth = -1, cachedRightCpsWidth = -1;
    private float cachedCpsLineInkMid = Float.NaN, cachedLeftCpsInkMid = Float.NaN, cachedRightCpsInkMid = Float.NaN;
    private Font cpsMetricFont;
    private net.minecraft.locale.Language cpsMetricLanguage;
    private long cpsMetricStyleKey = Long.MIN_VALUE;
    private final StringBuilder cpsSb = new StringBuilder(20);

    // Per-frame render invariants hoisted once in renderContent (render thread only).
    private boolean frameKeycap;
    private int frameIdle;
    private long frameThemeGen;
    private float frameDensity;
    private float frameGuiScale;
    private net.minecraft.network.chat.Style frameActiveStyle;
    private boolean frameSdf;
    private com.aurora.client.ui.util.TextAlignment.Ink frameInk;

    // Single-slot cache for idle FLAT keystrokes backgrounds (0 B/frame, 1 ColoredQuads draw instead of 7 texture blits).
    private final int[] flatKeyRect = new int[4];
    private int[] flatBuf = new int[SLOTS * 2 * 5];
    private int flatLen;
    private int flatMinX, flatMinY, flatMaxX, flatMaxY;
    private float flatM00, flatM01, flatM10, flatM11, flatM20, flatM21;
    private float flatGui, flatDensity;
    private int flatX, flatY, flatMask, flatExtraCount, flatMouseH, flatCapColor, flatPlateColor;
    private boolean flatShowMid, flatShowCpsPlate;
    private net.minecraft.client.gui.navigation.ScreenRectangle flatScissor;
    private FlatQuadElement flatCached;

    private static String cpsLabel(int value) {
        if (value >= 0 && value < CPS_LABELS.length) {
            String s = CPS_LABELS[value];
            if (s == null) CPS_LABELS[value] = s = value + " CPS";
            return s;
        }
        return value + " CPS";
    }

    private void refreshCps() {
        long now = System.currentTimeMillis();
        if (now < nextCpsMs) return;
        nextCpsMs = now + CPS_REFRESH_MS;
        int left = ClickTrackerFeature.LEFT.get();
        int right = ClickTrackerFeature.RIGHT.get();
        if (left == lastLeftCps && right == lastRightCps) return;
        lastLeftCps = left;
        lastRightCps = right;
        cachedLeftCps = cpsLabel(left);
        cachedRightCps = cpsLabel(right);
        cpsSb.setLength(0);
        cpsSb.append("L: ").append(left).append("   R: ").append(right);
        cachedCpsLine = cpsSb.toString();
        cachedCpsLineWidth = cachedLeftCpsWidth = cachedRightCpsWidth = -1;
        cachedCpsLineInkMid = cachedLeftCpsInkMid = cachedRightCpsInkMid = Float.NaN;
    }

    private void ensureCpsMetrics(Font font) {
        long sk = labelStyleKey;
        net.minecraft.locale.Language lang = net.minecraft.locale.Language.getInstance();
        if (font != cpsMetricFont || lang != cpsMetricLanguage || sk != cpsMetricStyleKey) {
            cpsMetricFont = font;
            cpsMetricLanguage = lang;
            cpsMetricStyleKey = sk;
            cachedCpsLineWidth = cachedLeftCpsWidth = cachedRightCpsWidth = -1;
            cachedCpsLineInkMid = cachedLeftCpsInkMid = cachedRightCpsInkMid = Float.NaN;
        }
    }

    private static int mouseHeight(AuroraConfig cfg) { return CELL + (cfg.keystrokesShowCps ? 10 : 0); }

    public KeystrokesModule() {
        super(ID);
        this.anchor = HudAnchor.BOTTOM_LEFT;
        this.offsetX = 4;
        this.offsetY = 80;
    }

    @Override
    public void resetLayoutToDefaults() {
        if (restoreReleaseLayout()) return;
        this.anchor = HudAnchor.BOTTOM_LEFT;
        this.offsetX = 4;
        this.offsetY = 80;
        this.scale = 1.0f;
        this.enabled = true;
        this.locked = false;
    }

    @Override
    public boolean isConfigEnabled() {
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.keystrokesEnabled) return false;
        return cfg.keystrokesShowMovement || cfg.keystrokesShowMouse || cfg.keystrokesShowCps
                || cfg.keystrokesShowSpacebar || cfg.keystrokesShowExtra || extraCount(cfg) > 0;
    }

    @Override
    protected AuroraConfig.HudBackground backgroundMode() {
        return AuroraConfig.get().keystrokesBgMode;
    }

    @Override
    protected int backgroundColor() {
        return AuroraConfig.get().keystrokesBgColor;
    }

    /**
     * Backing-panel opacity only. Key fills and labels are unaffected so the
     * overlay stays legible even with the panel set to 0%.
     */
    @Override
    protected float backgroundAlpha() {
        double o = AuroraConfig.get().keystrokesBgOpacity;
        return (float) Math.max(0.0, Math.min(1.0, o));
    }

    @Override
    public int getWidth() {
        return WIDTH;
    }

    @Override
    public int getHeight() {
        AuroraConfig cfg = AuroraConfig.get();
        int h = 0;
        int rows = 0;
        if (cfg.keystrokesShowMovement) { h += CELL * 2; rows += 2; }
        if (cfg.keystrokesShowMouse)    { h += mouseHeight(cfg); rows += 1; }
        if (cfg.keystrokesShowCps && !cfg.keystrokesShowMouse)      { h += CPS_H;    rows += 1; }
        if (cfg.keystrokesShowSpacebar) { h += SPACE_H;  rows += 1; }
        if (cfg.keystrokesShowExtra)    { h += CELL;     rows += 1; }
        int ex = extraCount(cfg);
        if (ex > 0) {
            int r = (ex + EXTRA_COLS - 1) / EXTRA_COLS;
            h += r * CELL;
            rows += r;
        }
        if (rows == 0) return CELL; // keep the AABB non-degenerate
        return h + (rows - 1) * GAP;
    }

    @Override
    protected void renderContent(GuiGraphicsExtractor ctx, Minecraft client, int x, int y) {
        AuroraConfig cfg = AuroraConfig.get();
        Font font = client.font;
        Options opts = client.options;
        if (font == null || opts == null) return;

        boolean showMid = cfg.keystrokesShowMouse && cfg.keystrokesShowMiddleMouse;
        List<Integer> extra = cfg.keystrokesExtraKeys;
        int extraCount = extra == null ? 0 : Math.min(extra.size(), MAX_EXTRA_KEYS);

        // One clock per frame: every slot's ease-out and label TTL share this timestamp.
        long now = System.nanoTime();
        ensureLabels(font, opts, cfg, extraCount, now);

        // Slots that just became visible (a row toggled on) snap to their
        // live input state instead of easing in from a stale value.
        int mask = visibilityMask(cfg, extraCount);
        int newly = mask & ~visibleMask;
        visibleMask = mask;
        if (newly != 0) {
            for (int i = 0; i < SLOTS; i++) {
                if ((newly & (1 << i)) != 0) {
                    boolean down = slotDown(opts, extra, extraCount, i);
                    press[i] = pressFrom[i] = down ? 1f : 0f;
                    pressTarget[i] = down; pressLeg[i] = 0L;
                }
            }
        }

        int accent = accentColor(cfg);
        int labelColor = labelColor(cfg);
        frameKeycap = cfg.keystrokesKeyStyle == AuroraConfig.KeystrokesKeyStyle.KEYCAP;
        frameIdle = idleBackground();
        frameThemeGen = ThemeManager.generation();
        frameGuiScale = (float) client.getWindow().getGuiScale();
        var pose = ctx.pose();
        frameDensity = frameGuiScale * (float) Math.hypot(pose.m00(), pose.m01());
        frameActiveStyle = AuroraFontRenderer.getActiveStyle();
        net.minecraft.network.chat.Style legendStyle = frameActiveStyle == null
                ? net.minecraft.network.chat.Style.EMPTY : frameActiveStyle;
        frameSdf = SdfTextSupport.isSdfStyle(legendStyle);
        frameInk = AuroraFontRenderer.ink(font, frameActiveStyle);
        syncSlotComponents(frameActiveStyle);
        ensureRowWidest(mask);
        if (cfg.keystrokesShowCps) {
            refreshCps();
            ensureCpsMetrics(font);
        }

        // Advance all visible press animations up front so FLAT mode can submit every key
        // background in a single cached ColoredQuads draw before legends paint on top.
        boolean anyPressed = false;
        if (cfg.keystrokesShowMovement) {
            anyPressed |= advance(SLOT_W, down(opts.keyUp), now);
            anyPressed |= advance(SLOT_A, down(opts.keyLeft), now);
            anyPressed |= advance(SLOT_S, down(opts.keyDown), now);
            anyPressed |= advance(SLOT_D, down(opts.keyRight), now);
        }
        if (cfg.keystrokesShowMouse) {
            anyPressed |= advance(SLOT_LMB, down(opts.keyAttack), now);
            anyPressed |= advance(SLOT_RMB, down(opts.keyUse), now);
            if (showMid) anyPressed |= advance(SLOT_MMB, down(opts.keyPickItem), now);
        }
        if (cfg.keystrokesShowSpacebar) {
            anyPressed |= advance(SLOT_SPACE, down(opts.keyJump), now);
        }
        if (cfg.keystrokesShowExtra) {
            anyPressed |= advance(SLOT_SNEAK, down(opts.keyShift), now);
            anyPressed |= advance(SLOT_SPRINT, down(opts.keySprint), now);
        }
        for (int i = 0; i < extraCount; i++) {
            Integer boxed = extra.get(i);
            anyPressed |= advance(SLOT_EXTRA0 + i, boxed != null && AuroraKey.isKeyDown(boxed), now);
        }

        if (!frameKeycap) {
            submitFlatBackgrounds(ctx, cfg, x, y, showMid, extraCount, accent, anyPressed);
        }

        int cy = y;

        // ---- Movement (W centered over A S D) ----
        if (cfg.keystrokesShowMovement) {
            drawKey(ctx, font, x + CELL + GAP, cy, CELL, CELL, SLOT_W, accent, labelColor);
            cy += CELL + GAP;

            drawKey(ctx, font, x, cy, CELL, CELL, SLOT_A, accent, labelColor);
            drawKey(ctx, font, x + CELL + GAP, cy, CELL, CELL, SLOT_S, accent, labelColor);
            drawKey(ctx, font, x + (CELL + GAP) * 2, cy, CELL, CELL, SLOT_D, accent, labelColor);
            cy += CELL + GAP;
        }

        // ---- Mouse buttons (L / M / R, arranged like a mouse) ----
        if (cfg.keystrokesShowMouse) {
            int mouseH = mouseHeight(cfg);
            if (showMid) {
                drawKey(ctx, font, x, cy, CELL, mouseH, SLOT_LMB, accent, labelColor);
                drawKey(ctx, font, x + CELL + GAP, cy, CELL, mouseH, SLOT_MMB, accent, labelColor);
                drawKey(ctx, font, x + (CELL + GAP) * 2, cy, CELL, mouseH, SLOT_RMB, accent, labelColor);
            } else {
                int side = (WIDTH - GAP) / 2;
                drawKey(ctx, font, x, cy, side, mouseH, SLOT_LMB, accent, labelColor);
                drawKey(ctx, font, x + side + GAP, cy, WIDTH - side - GAP, mouseH, SLOT_RMB, accent, labelColor);
            }
            cy += mouseH + GAP;
        }

        // ---- CPS readout (event-based rolling 1-second counters) ----
        if (cfg.keystrokesShowCps && !cfg.keystrokesShowMouse) {
            var cpsComponent = textCache.text(0, cachedCpsLine, frameActiveStyle);
            if (cachedCpsLineWidth < 0) cachedCpsLineWidth = font.width(cpsComponent);
            if (Float.isNaN(cachedCpsLineInkMid)) cachedCpsLineInkMid = AuroraFontRenderer.inkMid(font, cpsComponent);
            if (frameKeycap) {
                keycaps.draw(ctx, x, cy, WIDTH, CPS_H, 0f, 0, frameIdle, accent, frameDensity, frameGuiScale, frameThemeGen);
                drawLegend(cpsSlots[0], ctx, font, cpsComponent, cachedCpsLineInkMid,
                        x + KeycapProfile.topX(WIDTH), cy + KeycapProfile.topY(CPS_H, 0),
                        KeycapProfile.topWidth(WIDTH), KeycapProfile.topHeight(CPS_H),
                        fitScale(KeycapProfile.topWidth(WIDTH), cachedCpsLineWidth, true), labelColor);
            } else {
                drawLegend(cpsSlots[0], ctx, font, cpsComponent, cachedCpsLineInkMid, x, cy, WIDTH, CPS_H,
                        fitScale(WIDTH, cachedCpsLineWidth, false), labelColor);
            }
            cy += CPS_H + GAP;
        }

        // ---- Spacebar ----
        if (cfg.keystrokesShowSpacebar) {
            drawKey(ctx, font, x, cy, WIDTH, SPACE_H, SLOT_SPACE, accent, labelColor);
            cy += SPACE_H + GAP;
        }

        // ---- Sneak / Sprint ----
        if (cfg.keystrokesShowExtra) {
            int side = (WIDTH - GAP) / 2;
            drawKey(ctx, font, x, cy, side, CELL, SLOT_SNEAK, accent, labelColor);
            drawKey(ctx, font, x + side + GAP, cy, WIDTH - side - GAP, CELL, SLOT_SPRINT, accent, labelColor);
            cy += CELL + GAP;
        }

        // ---- Extra keys (auto-arranged rows of three) ----
        int exRows = (extraCount + EXTRA_COLS - 1) / EXTRA_COLS;
        for (int r = 0; r < exRows; r++) {
            for (int c = 0; c < EXTRA_COLS; c++) {
                int i = r * EXTRA_COLS + c;
                if (i >= extraCount) break;
                drawKey(ctx, font, x + c * (CELL + GAP), cy, CELL, CELL,
                        SLOT_EXTRA0 + i, accent, labelColor);
            }
            cy += CELL + GAP;
        }
    }

    // ---- Batched device-snapped FLAT key backgrounds ----
    //
    // FLAT keys have square corners (r = 0), so ShapeRasterizer emits one exact device-pixel-snapped
    // rectangle per key. Batching all visible flat keys into one NativeShapeRenderer.ColoredQuads
    // element matches the per-template rasterization pixel for pixel while eliminating per-key
    // UiLayerCache textures, TextureManager lookups, BlitRenderStates, and pose pushes (0 B/frame idle).
    private static final int TPL_PAD = 1;

    private void submitFlatBackgrounds(GuiGraphicsExtractor ctx, AuroraConfig cfg, int x, int y,
                                       boolean showMid, int extraCount, int accent, boolean anyPressed) {
        var pose = ctx.pose();
        float m00 = pose.m00(), m01 = pose.m01(), m10 = pose.m10(), m11 = pose.m11(), m20 = pose.m20(), m21 = pose.m21();
        float gui = frameGuiScale;
        float density = frameDensity;
        int cap = frameIdle | 0xFF000000;
        boolean showCpsPlate = cfg.keystrokesShowCps && !cfg.keystrokesShowMouse;
        int mouseH = cfg.keystrokesShowMouse ? mouseHeight(cfg) : 0;
        var scissor = ctx.scissorStack.peek();

        if (!anyPressed && flatCached != null && flatM00 == m00 && flatM01 == m01 && flatM10 == m10 && flatM11 == m11
                && flatM20 == m20 && flatM21 == m21 && flatGui == gui && flatDensity == density
                && flatX == x && flatY == y && flatMask == visibleMask && flatExtraCount == extraCount
                && flatShowMid == showMid && flatShowCpsPlate == showCpsPlate && flatMouseH == mouseH
                && flatCapColor == cap && flatPlateColor == frameIdle
                && java.util.Objects.equals(flatScissor, scissor)) {
            ctx.guiRenderState.addGuiElement(flatCached);
            return;
        }

        int pressedCap = anyPressed ? blend(cap, accent | 0xFF000000, 0.85f) : cap;
        int padPx = Math.round(TPL_PAD * density);
        flatLen = 0;
        flatMinX = Integer.MAX_VALUE;
        flatMinY = Integer.MAX_VALUE;
        flatMaxX = Integer.MIN_VALUE;
        flatMaxY = Integer.MIN_VALUE;

        int cy = y;
        if (cfg.keystrokesShowMovement) {
            appendFlatKey(m00, m01, m10, m11, m20, m21, gui, density, padPx, x + CELL + GAP, cy, CELL, CELL, press[SLOT_W], cap, pressedCap);
            cy += CELL + GAP;
            appendFlatKey(m00, m01, m10, m11, m20, m21, gui, density, padPx, x, cy, CELL, CELL, press[SLOT_A], cap, pressedCap);
            appendFlatKey(m00, m01, m10, m11, m20, m21, gui, density, padPx, x + CELL + GAP, cy, CELL, CELL, press[SLOT_S], cap, pressedCap);
            appendFlatKey(m00, m01, m10, m11, m20, m21, gui, density, padPx, x + (CELL + GAP) * 2, cy, CELL, CELL, press[SLOT_D], cap, pressedCap);
            cy += CELL + GAP;
        }
        if (cfg.keystrokesShowMouse) {
            if (showMid) {
                appendFlatKey(m00, m01, m10, m11, m20, m21, gui, density, padPx, x, cy, CELL, mouseH, press[SLOT_LMB], cap, pressedCap);
                appendFlatKey(m00, m01, m10, m11, m20, m21, gui, density, padPx, x + CELL + GAP, cy, CELL, mouseH, press[SLOT_MMB], cap, pressedCap);
                appendFlatKey(m00, m01, m10, m11, m20, m21, gui, density, padPx, x + (CELL + GAP) * 2, cy, CELL, mouseH, press[SLOT_RMB], cap, pressedCap);
            } else {
                int side = (WIDTH - GAP) / 2;
                appendFlatKey(m00, m01, m10, m11, m20, m21, gui, density, padPx, x, cy, side, mouseH, press[SLOT_LMB], cap, pressedCap);
                appendFlatKey(m00, m01, m10, m11, m20, m21, gui, density, padPx, x + side + GAP, cy, WIDTH - side - GAP, mouseH, press[SLOT_RMB], cap, pressedCap);
            }
            cy += mouseH + GAP;
        }
        if (showCpsPlate) {
            appendFlatKey(m00, m01, m10, m11, m20, m21, gui, density, padPx, x, cy, WIDTH, CPS_H, 0f, frameIdle, frameIdle);
            cy += CPS_H + GAP;
        }
        if (cfg.keystrokesShowSpacebar) {
            appendFlatKey(m00, m01, m10, m11, m20, m21, gui, density, padPx, x, cy, WIDTH, SPACE_H, press[SLOT_SPACE], cap, pressedCap);
            cy += SPACE_H + GAP;
        }
        if (cfg.keystrokesShowExtra) {
            int side = (WIDTH - GAP) / 2;
            appendFlatKey(m00, m01, m10, m11, m20, m21, gui, density, padPx, x, cy, side, CELL, press[SLOT_SNEAK], cap, pressedCap);
            appendFlatKey(m00, m01, m10, m11, m20, m21, gui, density, padPx, x + side + GAP, cy, WIDTH - side - GAP, CELL, press[SLOT_SPRINT], cap, pressedCap);
            cy += CELL + GAP;
        }
        int exRows = (extraCount + EXTRA_COLS - 1) / EXTRA_COLS;
        for (int r = 0; r < exRows; r++) {
            for (int c = 0; c < EXTRA_COLS; c++) {
                int i = r * EXTRA_COLS + c;
                if (i >= extraCount) break;
                appendFlatKey(m00, m01, m10, m11, m20, m21, gui, density, padPx, x + c * (CELL + GAP), cy, CELL, CELL, press[SLOT_EXTRA0 + i], cap, pressedCap);
            }
            cy += CELL + GAP;
        }
        if (flatLen == 0) return;
        float invGui = 1f / gui;
        var bounds = com.aurora.client.ui.util.NativeShapeRenderer.transformedBounds(
                invGui, 0f, 0f, invGui, 0f, 0f, flatMinX, flatMinY, flatMaxX, flatMaxY, scissor);
        if (bounds == null) return;
        FlatQuadElement element = new FlatQuadElement(invGui, java.util.Arrays.copyOf(flatBuf, flatLen), scissor, bounds);
        ctx.guiRenderState.addGuiElement(element);
        if (!anyPressed) {
            flatM00 = m00; flatM01 = m01; flatM10 = m10; flatM11 = m11; flatM20 = m20; flatM21 = m21;
            flatGui = gui; flatDensity = density; flatX = x; flatY = y; flatMask = visibleMask;
            flatExtraCount = extraCount; flatShowMid = showMid; flatShowCpsPlate = showCpsPlate;
            flatMouseH = mouseH; flatCapColor = cap; flatPlateColor = frameIdle;
            flatScissor = scissor; flatCached = element;
        }
    }

    /** Device-pixel bounds [x0, y0, x1, y1] of one flat key, matching MapMarkers.blitPixels + ShapeRasterizer(r=0). */
    static void flatKeyDeviceRect(float m00, float m01, float m10, float m11, float m20, float m21,
                                  float gui, float density, int padPx, int kx, int ky, int kw, int kh, int[] out4) {
        float sx = kx - TPL_PAD, sy = ky - TPL_PAD;
        int px = Math.round((m00 * sx + m10 * sy + m20) * gui);
        int py = Math.round((m01 * sx + m11 * sy + m21) * gui);
        out4[0] = px + padPx;
        out4[1] = py + padPx;
        out4[2] = px + Math.round((TPL_PAD + kw) * density);
        out4[3] = py + Math.round((TPL_PAD + kh) * density);
    }

    private void appendFlatKey(float m00, float m01, float m10, float m11, float m20, float m21,
                               float gui, float density, int padPx,
                               int kx, int ky, int kw, int kh, float t, int idleColor, int pressedColor) {
        flatKeyDeviceRect(m00, m01, m10, m11, m20, m21, gui, density, padPx, kx, ky, kw, kh, flatKeyRect);
        int x0 = flatKeyRect[0];
        int y0 = flatKeyRect[1];
        int x1 = flatKeyRect[2];
        int y1 = flatKeyRect[3];
        if (x1 <= x0 || y1 <= y0) return;
        if (x0 < flatMinX) flatMinX = x0;
        if (y0 < flatMinY) flatMinY = y0;
        if (x1 > flatMaxX) flatMaxX = x1;
        if (y1 > flatMaxY) flatMaxY = y1;
        int srcAlpha = pressedColor >>> 24;
        if (t >= 0.996f && srcAlpha == 255) {
            pushFlatQuad(x0, y0, x1, y1, pressedColor);
        } else {
            pushFlatQuad(x0, y0, x1, y1, idleColor);
            if (t > 0.004f && srcAlpha > 0) {
                int alpha = Math.round(Math.min(1f, t) * srcAlpha);
                if (alpha > 0) pushFlatQuad(x0, y0, x1, y1, (alpha << 24) | (pressedColor & 0x00FFFFFF));
            }
        }
    }

    private void pushFlatQuad(int x0, int y0, int x1, int y1, int color) {
        if (flatLen + 5 > flatBuf.length) flatBuf = java.util.Arrays.copyOf(flatBuf, flatBuf.length * 2);
        flatBuf[flatLen] = x0;
        flatBuf[flatLen + 1] = y0;
        flatBuf[flatLen + 2] = x1;
        flatBuf[flatLen + 3] = y1;
        flatBuf[flatLen + 4] = color;
        flatLen += 5;
    }

    private record FlatQuadElement(float invGui, int[] quads,
                                   net.minecraft.client.gui.navigation.ScreenRectangle scissorArea,
                                   net.minecraft.client.gui.navigation.ScreenRectangle bounds)
            implements com.aurora.client.ui.util.NativeShapeRenderer.ColoredQuads {
        @Override public boolean invert() { return false; }
        @Override public void buildVertices(com.mojang.blaze3d.vertex.VertexConsumer out) {
            for (int i = 0; i < quads.length; i += 5) {
                float x0 = quads[i] * invGui, y0 = quads[i + 1] * invGui;
                float x1 = quads[i + 2] * invGui, y1 = quads[i + 3] * invGui;
                int c = quads[i + 4];
                out.addVertex(x1, y1, 0f).setColor(c);
                out.addVertex(x1, y0, 0f).setColor(c);
                out.addVertex(x0, y0, 0f).setColor(c);
                out.addVertex(x0, y1, 0f).setColor(c);
            }
        }
    }

    /**
     * Draws one key. FLAT backgrounds are submitted in a single batched pass before this runs;
     * KEYCAP paints each sculpted Cherry cap here. Both place their legend through {@link #drawLegend}.
     */
    private void drawKey(GuiGraphicsExtractor ctx, Font font, int x, int y, int w, int h,
                         int slot, int accent, int labelColor) {
        float t = press[slot];
        boolean keycap = frameKeycap;
        float ax, ay, aw, ah;
        if (keycap) {
            keycaps.draw(ctx, x, y, w, h, 0f, t, frameIdle, accent, frameDensity, frameGuiScale, frameThemeGen);
            ax = x + KeycapProfile.topX(w); ay = y + KeycapProfile.topY(h, t);
            aw = KeycapProfile.topWidth(w); ah = KeycapProfile.topHeight(h);
        } else {
            ax = x; ay = y; aw = w; ah = h;
        }
        boolean mouseWithCps = slot >= SLOT_LMB && slot <= SLOT_RMB && h > CELL;
        float labelH = mouseWithCps ? Math.max(1, ah - CPS_LINE) : ah;
        Component comp = slotComponents[slot];
        if (comp != null && labelWidths[slot] > 0)
            drawLegend(legendSlots[slot], ctx, font, comp, labelInkMid[slot],
                    ax, ay, aw, labelH, legendScale(slot, aw, keycap), labelColor);
        if (mouseWithCps && slot != SLOT_MMB) {
            boolean left = slot == SLOT_LMB;
            String count = left ? cachedLeftCps : cachedRightCps;
            var text = textCache.text(left ? 1 : 2, count, frameActiveStyle);
            int tw = left ? cachedLeftCpsWidth : cachedRightCpsWidth;
            if (tw < 0) {
                tw = font.width(text);
                if (left) cachedLeftCpsWidth = tw; else cachedRightCpsWidth = tw;
            }
            float mid = left ? cachedLeftCpsInkMid : cachedRightCpsInkMid;
            if (Float.isNaN(mid)) {
                mid = AuroraFontRenderer.inkMid(font, text);
                if (left) cachedLeftCpsInkMid = mid; else cachedRightCpsInkMid = mid;
            }
            drawLegend(cpsSlots[left ? 1 : 2], ctx, font, text, mid, ax, ay + labelH, aw, Math.min(CPS_LINE, ah),
                    Math.min(CPS_SCALE, fitScale(aw, tw, keycap)), labelColor);
        }
    }

    /** Height of the CPS line under a mouse legend, GUI px. */
    private static final int CPS_LINE = 10;
    /** CPS counts read smaller than legends. */
    private static final float CPS_SCALE = .75f;
    /** Equal clearance on both sides of a legend, GUI px: a flat face, and a keycap's narrower top. */
    private static final float LEGEND_PAD = 3f, KEYCAP_LEGEND_PAD = 1.5f;

    private static float fitScale(float areaW, int advance, boolean keycap) {
        float pad = keycap ? KEYCAP_LEGEND_PAD : LEGEND_PAD;
        return advance <= 0 ? 1f : Math.min(1f, (areaW - 2 * pad) / advance);
    }

    /**
     * Rounds raster glyphs down to whole device pixels per font pixel when that costs at most
     * 15% of the fitting size.
     */
    private static float quantize(float scale, float density) {
        float snapped = (float) Math.floor(scale * density + 1e-4f) / density;
        return snapped >= scale * .85f ? snapped : scale;
    }

    private void ensureRowWidest(int mask) {
        if (rowWidestRevision == labelRevision && rowWidestMask == mask) return;
        rowWidestRevision = labelRevision;
        rowWidestMask = mask;
        widestMove = widestInRange(SLOT_W, SLOT_D, mask);
        widestMouse = widestInRange(SLOT_LMB, SLOT_RMB, mask);
        widestSpace = labelWidths[SLOT_SPACE];
        widestSneakSprint = widestInRange(SLOT_SNEAK, SLOT_SPRINT, mask);
        widestCustom = widestInRange(SLOT_EXTRA0, SLOTS - 1, mask);
    }

    private int widestInRange(int from, int to, int mask) {
        int widest = 0;
        for (int s = from; s <= to; s++) {
            if ((mask & (1 << s)) != 0) widest = Math.max(widest, labelWidths[s]);
        }
        return widest;
    }

    /**
     * One size per row: every legend in the row (W/A/S/D, the mouse buttons, Shift/Ctrl, the
     * extra keys) takes the scale its widest member needs, so neighbours never differ in size.
     */
    private float legendScale(int slot, float areaW, boolean keycap) {
        int widest;
        if (slot <= SLOT_D) widest = Math.max(widestMove, labelWidths[slot]);
        else if (slot <= SLOT_RMB) widest = Math.max(widestMouse, labelWidths[slot]);
        else if (slot == SLOT_SPACE) widest = widestSpace;
        else if (slot <= SLOT_SPRINT) widest = Math.max(widestSneakSprint, labelWidths[slot]);
        else widest = Math.max(widestCustom, labelWidths[slot]);
        return fitScale(areaW, widest, keycap);
    }

    private void syncSlotComponents(net.minecraft.network.chat.Style activeStyle) {
        if (slotComponentStyle == activeStyle || java.util.Objects.equals(slotComponentStyle, activeStyle)) return;
        slotComponentStyle = activeStyle;
        for (int s = 0; s < SLOTS; s++) {
            String text = labels[s];
            if (text == null || text.isEmpty()) {
                slotComponents[s] = null;
            } else {
                var c = Component.literal(text);
                slotComponents[s] = activeStyle == null ? c : c.withStyle(activeStyle);
            }
        }
    }

    /**
     * Centres the visible ink on the key face. Raster glyphs benefit from device-pixel
     * snapping. Distance-field glyphs keep the exact fit and move with the face at fractional
     * positions during a press.
     */
    private void drawLegend(com.aurora.client.hud.HudTextPainter.Slot textSlot,
                            GuiGraphicsExtractor ctx, Font font, Component text, float inkMid,
                            float x, float y, float w, float h, float scale, int color) {
        if (w <= 0 || h <= 0) return;
        boolean sdf = frameSdf;
        float density = sdf ? 1f : frameDensity;
        if (!sdf) scale = quantize(scale, density);
        float tx = x + w / 2f - scale * inkMid;
        float ty = y + h / 2f - scale * frameInk.center();
        if (!sdf) {
            tx = Math.round(tx * density) / density;
            ty = Math.round(ty * density) / density;
        }
        com.aurora.client.hud.HudTextPainter.draw(textSlot, ctx, font, text, tx, ty, scale, color);
    }


    /**
     * Interruptible ease-out toward the pressed/released state. A new target
     * starts from the currently visible value, and the leg is shortened in
     * proportion to the remaining distance, so rapid taps never snap or restart.
     */
    private boolean advance(int slot, boolean isDown, long now) {
        if (isDown != pressTarget[slot]) {
            pressTarget[slot] = isDown;
            pressFrom[slot] = press[slot];
            pressStart[slot] = now;
            float distance = Math.abs((isDown ? 1f : 0f) - press[slot]);
            pressLeg[slot] = Math.max(1L, Math.round((isDown ? PRESS_NS : RELEASE_NS) * (double) distance));
        }
        float v = pressValue(pressFrom[slot], isDown, now - pressStart[slot], pressLeg[slot]);
        press[slot] = v;
        return v > 0.004f;
    }

    /** Pure press curve: ease-out cubic from {@code from} to the target over {@code leg} ns. */
    static float pressValue(float from, boolean down, long elapsed, long leg) {
        float target = down ? 1f : 0f;
        if (leg <= 0L || elapsed >= leg) return target;
        float raw = Math.max(0f, elapsed / (float) leg);
        float eased = 1f - (1f - raw) * (1f - raw) * (1f - raw);
        return from + (target - from) * eased;
    }

    private static boolean down(KeyMapping km) {
        return km != null && km.isDown();
    }

    /** Per-channel ARGB lerp. */
    private static int blend(int from, int to, float t) {
        if (t <= 0f) return from;
        if (t >= 1f) return to;
        int a1 = (from >>> 24) & 0xFF, r1 = (from >>> 16) & 0xFF;
        int g1 = (from >>> 8) & 0xFF, b1 = from & 0xFF;
        int a2 = (to >>> 24) & 0xFF, r2 = (to >>> 16) & 0xFF;
        int g2 = (to >>> 8) & 0xFF, b2 = to & 0xFF;
        int a = a1 + Math.round((a2 - a1) * t);
        int r = r1 + Math.round((r2 - r1) * t);
        int g = g1 + Math.round((g2 - g1) * t);
        int b = b1 + Math.round((b2 - b1) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int visibilityMask(AuroraConfig cfg, int extraCount) {
        int mask = 0;
        if (cfg.keystrokesShowMovement) mask |= 0x0F; // W A S D
        if (cfg.keystrokesShowMouse) {
            mask |= (1 << SLOT_LMB) | (1 << SLOT_RMB);
            if (cfg.keystrokesShowMiddleMouse) mask |= 1 << SLOT_MMB;
        }
        if (cfg.keystrokesShowSpacebar) mask |= 1 << SLOT_SPACE;
        if (cfg.keystrokesShowExtra) mask |= (1 << SLOT_SNEAK) | (1 << SLOT_SPRINT);
        for (int i = 0; i < extraCount; i++) mask |= 1 << (SLOT_EXTRA0 + i);
        return mask;
    }

    /** Live input state for one slot — used to seed newly-visible slots. */
    private static boolean slotDown(Options opts, List<Integer> extra, int extraCount, int slot) {
        return switch (slot) {
            case SLOT_W -> down(opts.keyUp);
            case SLOT_A -> down(opts.keyLeft);
            case SLOT_S -> down(opts.keyDown);
            case SLOT_D -> down(opts.keyRight);
            case SLOT_LMB -> down(opts.keyAttack);
            case SLOT_MMB -> down(opts.keyPickItem);
            case SLOT_RMB -> down(opts.keyUse);
            case SLOT_SPACE -> down(opts.keyJump);
            case SLOT_SNEAK -> down(opts.keyShift);
            case SLOT_SPRINT -> down(opts.keySprint);
            default -> {
                int i = slot - SLOT_EXTRA0;
                if (i < 0 || i >= extraCount || extra == null) yield false;
                Integer boxed = extra.get(i);
                yield boxed != null && AuroraKey.isKeyDown(boxed);
            }
        };
    }

    /**
     * The pressed-key accent. An explicit {@code keystrokesAccentColor}
     * (non-zero) wins; the default {@code 0} follows the theme accent, so
     * the highlight matches whatever accent the user picked (R6 Part 2 —
     * this used to be a hardcoded azure no theme setting could reach).
     */
    private static int accentColor(AuroraConfig cfg) {
        int c = cfg.keystrokesAccentColor;
        return c == 0 ? com.aurora.client.theme.ThemeManager.color(
                com.aurora.client.theme.ThemeToken.ACCENT) : c;
    }

    /** Per-feature key label override, inheriting legacy HUD color until customized. */
    private static int labelColor(AuroraConfig cfg) {
        return cfg.keystrokesTextColor == null ? ThemeManager.color(ThemeToken.ON_SURFACE) : cfg.keystrokesTextColor;
    }

    private static int extraCount(AuroraConfig cfg) {
        List<Integer> list = cfg.keystrokesExtraKeys;
        return list == null ? 0 : Math.min(list.size(), MAX_EXTRA_KEYS);
    }

    // ---- Label cache -------------------------------------------------

    private void ensureLabels(Font font, Options opts, AuroraConfig cfg, int extraCount, long nowNs) {
        long styleKey = AuroraFontRenderer.metricsKey();
        int extraFp = extraKeysFingerprint(cfg.keystrokesExtraKeys, extraCount);
        net.minecraft.locale.Language lang = net.minecraft.locale.Language.getInstance();
        if (styleKey == labelStyleKey && font == labelFont && lang == labelLanguage
                && extraFp == labelExtraFingerprint && labelStampSet && nowNs - labelStampNs < LABEL_REFRESH_NS) return;
        net.minecraft.network.chat.Style activeStyle = AuroraFontRenderer.getActiveStyle();
        boolean metricsValid = labelStampSet && styleKey == labelStyleKey && font == labelFont
                && lang == labelLanguage && java.util.Objects.equals(slotComponentStyle, activeStyle);
        labelStyleKey = styleKey;
        labelFont = font;
        labelLanguage = lang;
        labelExtraFingerprint = extraFp;
        labelStampNs = nowNs;
        labelStampSet = true;
        slotComponentStyle = activeStyle;

        boolean changed = false;
        changed |= putLabel(font, SLOT_W, bindLabel(opts.keyUp, "W"), activeStyle, metricsValid);
        changed |= putLabel(font, SLOT_A, bindLabel(opts.keyLeft, "A"), activeStyle, metricsValid);
        changed |= putLabel(font, SLOT_S, bindLabel(opts.keyDown, "S"), activeStyle, metricsValid);
        changed |= putLabel(font, SLOT_D, bindLabel(opts.keyRight, "D"), activeStyle, metricsValid);
        changed |= putLabel(font, SLOT_LMB, "LMB", activeStyle, metricsValid);
        changed |= putLabel(font, SLOT_MMB, "MMB", activeStyle, metricsValid);
        changed |= putLabel(font, SLOT_RMB, "RMB", activeStyle, metricsValid);
        changed |= putLabel(font, SLOT_SPACE, bindLabel(opts.keyJump, "SPACE"), activeStyle, metricsValid);
        changed |= putLabel(font, SLOT_SNEAK, bindLabel(opts.keyShift, "SHIFT"), activeStyle, metricsValid);
        changed |= putLabel(font, SLOT_SPRINT, bindLabel(opts.keySprint, "CTRL"), activeStyle, metricsValid);

        List<Integer> extra = cfg.keystrokesExtraKeys;
        for (int i = 0; i < MAX_EXTRA_KEYS; i++) {
            String s = "";
            if (i < extraCount && extra != null) {
                Integer boxed = extra.get(i);
                int code = boxed == null ? AuroraKey.UNBOUND : boxed;
                if (code != AuroraKey.UNBOUND) s = rawKeyName(code);
            }
            changed |= putLabel(font, SLOT_EXTRA0 + i, s, activeStyle, metricsValid);
        }
        if (changed || !metricsValid) labelRevision++;
    }

    private static int extraKeysFingerprint(List<Integer> extra, int count) {
        int h = count;
        if (extra != null) {
            for (int i = 0; i < count; i++) {
                Integer v = extra.get(i);
                h = 31 * h + (v == null ? -1 : v);
            }
        }
        return h;
    }

    private boolean putLabel(Font font, int slot, String text, net.minecraft.network.chat.Style activeStyle,
                             boolean metricsValid) {
        if (metricsValid && text.equals(labels[slot])) return false;
        labels[slot] = text;
        if (text.isEmpty()) {
            labelWidths[slot] = 0;
            labelInkMid[slot] = 0f;
            slotComponents[slot] = null;
            return true;
        }
        var literal = Component.literal(text);
        Component comp = activeStyle == null ? literal : literal.withStyle(activeStyle);
        slotComponents[slot] = comp;
        labelWidths[slot] = font.width(comp);
        labelInkMid[slot] = AuroraFontRenderer.inkMid(font, comp);
        return true;
    }

    /** Display name of a vanilla bind, trimmed to keep key cells compact. */
    private static String bindLabel(KeyMapping km, String fallback) {
        try {
            if (km != null) {
                InputConstants.Key key = NativeFabric.getBoundKeyOf(km);
                if (key != null && !key.equals(InputConstants.UNKNOWN)) {
                    String s = key.getDisplayName().getString();
                    if (s != null) {
                        s = shortKeyName(s);
                        if (!s.isEmpty()) return s;
                    }
                }
            }
        } catch (Exception ignored) {
            // Fall through to the static fallback label.
        }
        return fallback;
    }

    private static String rawKeyName(int storedKey) {
        try {
            String s = com.aurora.client.adapter.NativeKeyboard.key(storedKey).getDisplayName().getString();
            if (s != null && !(s = shortKeyName(s)).isEmpty()) return s;
        } catch (Exception ignored) {
        }
        return "?" + storedKey;
    }

    /**
     * Keycap legend for a vanilla key name: side prefixes dropped and common
     * modifiers abbreviated ("Left Shift" → "Shift", "Right Control" → "Ctrl"),
     * so caps read like a keyboard instead of a truncated "Left Shi".
     */
    static String shortKeyName(String name) {
        String s = name.trim();
        if (s.startsWith("Left ")) s = s.substring(5);
        else if (s.startsWith("Right ")) s = s.substring(6);
        s = switch (s) {
            case "Control" -> "Ctrl";
            case "Escape" -> "Esc";
            case "Backspace" -> "Bksp";
            case "Caps Lock" -> "Caps";
            case "Page Up" -> "PgUp";
            case "Page Down" -> "PgDn";
            case "Delete" -> "Del";
            case "Insert" -> "Ins";
            default -> s;
        };
        return s.length() > 8 ? s.substring(0, 8) : s;
    }
}
