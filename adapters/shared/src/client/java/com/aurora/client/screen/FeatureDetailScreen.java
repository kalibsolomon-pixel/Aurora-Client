package com.aurora.client.screen;

import com.aurora.client.diagnostics.FeatureSample;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.ui.util.MenuScaleContext;
import com.aurora.client.util.ScrollFade;
import com.mojang.blaze3d.platform.InputConstants;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.screen.setting.FeatureSetting;
import com.aurora.client.screen.setting.ThemePreviewSetting;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.component.WindowPose;
import com.aurora.client.ui.interaction.SemanticActionControl;
import com.aurora.client.ui.interaction.SemanticControlGroup;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.ui.util.WindowMotion;
import com.aurora.client.util.SmoothScroll;
import com.aurora.client.ui.layout.ScreenLayout;
import com.aurora.client.ui.util.ClipBand;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.UiLayerCache;
import com.aurora.client.util.AuroraTheme;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Shared split host for features, settings pages and nested feature editors.
 * The sidebar owns navigation. The inspector page arranges the registry's settings.
 *
 * <p>Glass rollout: every detail screen now uses the glass material (the
 * former {@code GLASS_PILOT_IDS} staged set is retired — glass is the
 * default look mod-wide). Per-setting glass flags default to on as well;
 * the registry's historical pilot flags are redundant no-ops.
 *
 * <p>§6 convention 6, structural (2026-09-10): this screen runs the guarded
 * frame skeleton — {@code GlassSurface.beginGlassPass} → every surface
 * (window, pills, segments, buttons, fields) → {@code GlassSurface.overlayDim}
 * → cached chrome blit + content — the same discipline
 * {@code ManagerListScreen} enforced first. The one deliberate exemption:
 * {@code EnumSetting}'s expanded popup is an above-the-dim surface and
 * paints in the content pass through {@code GlassSurface.aboveDimControl}.
 */
public class FeatureDetailScreen extends NativeGui.ScreenBase implements ThemedScreen, LayoutScreen {
    @Override public boolean unifiedTheme() { return true; }
    @Override public boolean parentGlassOnly() { return true; }


    private int LIST_W = 320;
    // Rows keep the shared frame room on the left and the scrollbar's column on the right.
    private static final int ROW_LEFT = com.aurora.client.ui.util.UiDensity.FRAME_EDGE;
    private static final int ROW_RIGHT = 14;
    // The split pane can use the outer frame gutter for its scroll track.
    private int rowRight() { return ROW_RIGHT; }
    /** Shared detail body width used by both the live screen and idle warmup. */
    static int detailBodyWidth(com.aurora.client.ui.util.SplitLayout layout) {
        return layout.detail().width() - ROW_LEFT - ROW_RIGHT;
    }
    /** Settings paint from {@code SettingRowLayout}'s 8 px pad outside their row box. */
    private static final int SETTING_PAD = 8;
    private static int settingX(int listX) { return listX + ROW_LEFT - SETTING_PAD; }
    private static int rowX(ScreenLayout.Box box) { return (int) box.x() - SETTING_PAD; }
    private static int rowWidth(ScreenLayout.Box box) { return (int) box.width() + 2 * SETTING_PAD; }
    private int settingW() { return LIST_W - ROW_LEFT - rowRight() + 2 * SETTING_PAD; }
    private static final int SCROLLBAR_INSET = com.aurora.client.ui.util.UiDensity.FRAME_EDGE + com.aurora.client.ui.util.UiDensity.SCROLLBAR_W;
    private int TOP_PAD = 60;
    private int ROW_GAP = 6;

    private static final int DONE_W = 64;
    private static final int DONE_H = 22;
    private static final int DONE_RIGHT_MARGIN = 16;
    private static final int DONE_TOP_MARGIN = 14;

    /**
     * Title band: the feature name sits above the window, left-aligned at
     * the content column's text margin (window left + the 12px indent every
     * row label uses). Vertically it shares the Done/Reset row's band.
     */
    private static final int TITLE_Y = 16;
    /** Title band plus the feature's single-line summary (§12.1, Q34a), measured in {@link #layoutHeader}. */
    private int headerH = com.aurora.client.ui.util.UiDensity.HEADER;
    private List<String> descriptionLines = List.of();
    private String fullHeaderDescription, groupSummary;
    private Component titleText, summaryText, headerLineText;
    private int fittedTitleRoom = -1, titleWidth, summaryWidth;
    private long fittedTitleMetrics = Long.MIN_VALUE;
    private Component currentTitle;
    private String headerLine;
    private boolean quarantinedHeader;
    private int quarantineBtnW;
    private static final int QUARANTINE_BTN_H = 16;
    private ButtonWidget quarantineBtn;
    private int bodyOffset() {
        return headerH + 4 + split.groupGap();
    }

    /** Fits the description to one line (full text on hover, Q34a) plus the health/credit line. */
    private void layoutHeader() {
        int width = Math.max(1, LIST_W - ROW_LEFT - rowRight());
        var catalog = com.aurora.client.feature.FeatureCatalog.feature(meta.id);
        String summary = catalog != null && !catalog.summary().isBlank() ? catalog.summary() : meta.description;
        groupSummary = sidebar.content.groupSummary();
        summary = groupSummary != null ? groupSummary : InspectorPage.summary(meta.id, summary);
        fullHeaderDescription = (meta.description != null && !meta.description.isBlank()) ? meta.description : summary;
        if (catalog != null && !sidebar.content.settings) {
            fullHeaderDescription += "\n" + catalog.fairPlay().label + ". " + catalog.fairPlayNote()
                    + (catalog.fairPlay() == com.aurora.client.feature.FeatureCatalog.FairPlay.INFORMATION_ADVANTAGE
                    ? " Check your server's rules before enabling." : "");
        }
        if (this.font == null || summary == null || summary.isBlank()) {
            descriptionLines = List.of();
        } else {
            descriptionLines = List.of(AuroraFontRenderer.ellipsizeCaption(this.font, summary, width));
            summaryText = AuroraFontRenderer.caption(descriptionLines.getFirst());
            summaryWidth = this.font.width(summaryText);
        }
        quarantinedHeader = com.aurora.client.health.CrashQuarantine.isQuarantined(meta.id);
        quarantineBtnW = (quarantinedHeader && this.font != null)
                ? Math.min(Math.max(66, this.font.width("Turn back on") + 14), Math.max(66, width / 2))
                : 0;
        int headerLineW = quarantinedHeader ? Math.max(1, width - quarantineBtnW - 8) : width;
        headerLine = meta.headerLine() == null || meta.headerLine().isEmpty() || this.font == null ? null
                : AuroraFontRenderer.ellipsizeCaption(this.font, meta.headerLine(), headerLineW);
        headerLineText = headerLine == null ? null : AuroraFontRenderer.caption(headerLine);
        int extraRowH = quarantinedHeader
                ? Math.max(descriptionPitch(), QUARANTINE_BTN_H + 2)
                : (headerLine == null ? 0 : descriptionPitch());
        int bodyLinesH = descriptionLines.size() * descriptionPitch() + extraRowH;
        headerH = com.aurora.client.ui.util.UiDensity.HEADER + (bodyLinesH == 0 ? 0 : 4 + bodyLinesH);
    }
    /** The description and credit lines are captions (§4.1): supporting text a step below body. */
    private int descriptionPitch() { return AuroraFontRenderer.captionPitch(this.font); }

    private final SplitMenu.Sidebar sidebar;
    private boolean navigatedInPlace;
    void openFilter(String filter) { sidebar.openFilter(filter); }
    private com.aurora.client.ui.util.SplitLayout split;
    @Override public boolean splitInspector() { return true; }

    FeatureDetailScreen(Screen parent, SplitMenu.Sidebar sidebar) {
        super(Component.literal(sidebar.content.meta.displayName));
        this.currentTitle = Component.literal(sidebar.content.meta.displayName);
        this.parent = parent;
        this.meta = sidebar.content.meta;
        this.sidebar = sidebar;
        if (!sidebar.content.settings) {
            openedProfile = AuroraConfig.get().activeProfile;
            initialValues = meta.preferences().snapshot(AuroraConfig.get());
        }
        this.windowMotion = new WindowMotion();
    }

    @Override public Component getTitle() { return currentTitle; }

    private String openedProfile;
    private Object[] initialValues;

    void focusMaster() {
        scroll.set(0);
        sidebar.focusMaster();
    }

    void arrangeFeatures() { sidebar.arrange(); }

    void revealMatch(String match, String fallback) {
        FeatureSetting header = null;
        for (var row : meta.settings) {
            if (row.label.equals(fallback)) header = row;
            for (var part : row.rowParts()) {
                if (part.label.equals(match)) {
                    reveal(row);
                    return;
                }
            }
        }
        reveal(header);
    }

    private final Screen parent;
    private FeatureMetadata meta;
    /** τ = 20 ms, snap 0.25, wheel step 30, subtle rubber-band overscroll. */
    private final SmoothScroll scroll = new SmoothScroll(20.0).boundedMotion().rubberBand();
    private final WindowMotion windowMotion;
    private final ScreenLayout rowsLayout = new ScreenLayout();
    private final ScreenLayout fixedLayout = new ScreenLayout();
    private int[] rowHeights;
    private List<FeatureSetting> cachedTrackSettings;
    private boolean cachedTrackFullWidth;
    private int cachedTrackWidth;
    private long layoutFontKey = Long.MIN_VALUE;
    private int layoutWidth = -1, layoutTop, layoutHeight;
    private double layoutScale;
    private FeatureSetting layoutPinned;
    private final java.util.Set<SemanticActionControl> previousControls =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    private final java.util.Set<SemanticActionControl> currentControls =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    @Override public ScreenLayout contentLayout() { return rowsLayout; }
    @Override public ScreenLayout fixedLayout() { return fixedLayout; }
    @Override public double layoutScroll() { return (int) scroll.current(); }
    private FeatureSetting activeDragSetting = null;
    private FeatureSetting fixedHeaderSetting;
    private int bodyTop() { return TOP_PAD + (fixedHeaderSetting == null ? 0 : fixedHeaderSetting.fixedHeaderHeight()); }
    private boolean compact() { return true; }
    private com.aurora.client.ui.util.UiDensity.Rect compactFrame;
    /** Body height below the header and above the shared scroll footer. */
    private int restBody;
    /** A scrolling body whose rest edge cuts through a tall row, so the bottom fade shows at rest too. */
    private boolean restCut;

    private void refreshLayout() {
        boolean scoped = com.aurora.client.ui.util.AuroraFontRenderer.enterWindowScope(this);
        try {
            refreshLayoutScoped();
        } finally {
            if (scoped) com.aurora.client.ui.util.AuroraFontRenderer.exitWindowScope();
        }
    }

    private void refreshLayoutScoped() {
        long fontKey = FeatureSetting.compactMeasurementKey();
        Object anchor = null;
        double anchorOffset = 0;
        if (compact() && (layoutFontKey != fontKey || !java.util.Objects.equals(groupSummary, sidebar.content.groupSummary()))) {
            // Keep the focused row (or the first visible row) at the same viewport offset.
            var focus = FeatureSetting.getFocused();
            for (int i = 0; i < rowsLayout.size(); i++) {
                var box = rowsLayout.at(i);
                if (!rowsLayout.visible(box, layoutScroll())) continue;
                if (anchor != null && (focus == null || box.key() != focus.row())) continue;
                anchor = box.key();
                anchorOffset = box.y(0) - rowsLayout.viewport().y - scroll.current();
            }
            sidebar.content.resize(compactFrame.width() - ROW_LEFT - rowRight(), split.previewHeight());
            layoutHeader();
            TOP_PAD = compactFrame.y() + bodyOffset();
        }
        var settings = meta.settings;
        com.aurora.client.screen.setting.SectionHeaderSetting.markLeading(settings);
        boolean changed = rowHeights == null || rowHeights.length != settings.size();
        if (changed) {
            rowHeights = new int[settings.size()];
            java.util.Arrays.fill(rowHeights, -1);
        }
        boolean fullWidth = sidebar.content.fullWidthSliders();
        int track;
        if (cachedTrackSettings == settings && cachedTrackFullWidth == fullWidth) {
            track = cachedTrackWidth;
        } else {
            track = fullWidth ? 260 : FeatureSetting.pageTrackWidth(settings);
            cachedTrackSettings = settings;
            cachedTrackFullWidth = fullWidth;
            cachedTrackWidth = track;
        }
        FeatureSetting pinned = null;
        long nowNs = System.nanoTime();
        boolean reduced = AuroraConfig.get().reducedMotion;
        boolean sectionAnimating = false;
        boolean isCompact = compact();
        boolean inspector = isCompact && MaterialSurface.inspector();
        long measureKey = fontKey * 2 + (inspector ? 1 : 0);
        int innerBaseW = settingW() - 2 * SETTING_PAD;
        for (int index = 0; index < settings.size(); index++) {
            FeatureSetting setting = settings.get(index);
            int measured = -1;
            if (setting.isVisible()) {
                if (isCompact) {
                    setting.pageTrack(track);
                    setting.measureCompact(sidebar.content.contentWidth(setting, innerBaseW) + 2 * SETTING_PAD,
                            this.font, inspector, measureKey);
                }
                boolean pin = pinned == null && setting.fixedHeaderHeight() > 0;
                setting.pinHeader(pin);
                if (pin) pinned = setting;
                measured = setting.height() - (pin ? setting.fixedHeaderHeight() : 0);
                var sec = setting.section();
                if (sec != null) {
                    float ep = sec.expandProgress(nowNs, reduced);
                    if (ep < 1f) {
                        sectionAnimating = true;
                        measured = Math.max(1, Math.round(measured * ep));
                    }
                }
                if (setting instanceof com.aurora.client.screen.setting.SectionHeaderSetting hdr) {
                    int tail = hdr.collapsingTailHeight(nowNs, reduced);
                    if (tail > 0) {
                        sectionAnimating = true;
                        measured += tail;
                    }
                }
            } else if (rowHeights[index] >= 0) {
                for (SemanticActionControl control : setting.controlsWithReset()) {
                    control.setAvailable(false);
                    if (this.getFocused() == control) this.setFocused(null);
                }
                setting.onInteractionAvailabilityChanged(false);
                if (FeatureSetting.getFocused() != null && FeatureSetting.getFocused().row() == setting) FeatureSetting.clearFocus();
                if (activeDragSetting == setting) activeDragSetting = null;
            }
            changed |= measured != rowHeights[index];
            rowHeights[index] = measured;
        }
        fixedHeaderSetting = pinned;
        double scale = com.aurora.client.ui.util.MenuScaleContext.activeScale();
        int listX = compactFrame.x();
        int top = bodyTop();
        if (!changed && !sectionAnimating && layoutFontKey == fontKey && layoutWidth == LIST_W && layoutTop == top
                && layoutHeight == this.height && layoutScale == scale && layoutPinned == pinned
                && rowsLayout.viewport().x == listX + ROW_LEFT) {
            FeatureSetting.setHostBand(rowsLayout.viewport());
            return;
        }
        layoutFontKey = fontKey;
        layoutWidth = LIST_W;
        layoutTop = top;
        layoutHeight = this.height;
        layoutScale = scale;
        layoutPinned = pinned;
        int nextTop = top;
        rowsLayout.begin(null);
        sidebar.content.begin(top, split.groupGap());
        for (int index = 0; index < settings.size(); index++) {
            int rowHeight = rowHeights[index];
            if (rowHeight < 0) continue;
            FeatureSetting setting = settings.get(index);
            if (setting instanceof com.aurora.client.screen.setting.SectionHeaderSetting hdr && hdr.expanded()) {
                int secSum = 0;
                for (int k = index + 1; k < settings.size(); k++) {
                    FeatureSetting child = settings.get(k);
                    if (child instanceof com.aurora.client.screen.setting.SectionHeaderSetting) break;
                    if (child.isVisible()) secSum += child.height() + ROW_GAP;
                }
                hdr.recordExpandedHeight(secSum);
            }
            nextTop = sidebar.content.place(rowsLayout, setting, meta.id + "/" + index, listX + ROW_LEFT,
                    LIST_W - ROW_LEFT - rowRight(), rowHeight, ROW_GAP);
        }
        int extent = Math.max(0, nextTop - top - ROW_GAP);
        if (compact()) fitBody(extent);
        rowsLayout.finish(new ClipBand(listX + ROW_LEFT, top, LIST_W - ROW_LEFT - rowRight(), bodyBottom() - top), extent);
        if (anchor != null) {
            var box = rowsLayout.bounds(anchor);
            if (box != null) scroll.set(Math.clamp(box.y(0) - top - anchorOffset, 0, rowsLayout.maxScroll()));
        }
        var fixedBand = new ClipBand(listX + ROW_LEFT, TOP_PAD, LIST_W - ROW_LEFT - rowRight(), top - TOP_PAD);
        fixedLayout.begin(fixedBand);
        if (pinned != null) fixedLayout.place(pinned, meta.id + "/pinned", fixedBand.x, fixedBand.y,
                fixedBand.width, fixedBand.height, true);
        fixedLayout.finish(fixedBand, 0);
        FeatureSetting.setHostBand(rowsLayout.viewport());
    }

    private void fitBody(int extent) {
        int top = bodyTop();
        int inset = com.aurora.client.ui.util.SplitLayout.FOOTER;
        restBody = compactFrame.y() + compactFrame.height() - top - inset - 2;
        restCut = extent > restBody;
    }

    private int bodyBottom() { return compact() ? bodyTop() + restBody + 2 : Math.max(bodyTop() + 1, this.height - 30); }
    private int settingY(FeatureSetting setting, int bodyY) { return bodyY - (setting == fixedHeaderSetting ? setting.fixedHeaderHeight() : 0); }


    /** Independent caches: stationary chrome and scrolling body shapes. */
    private final UiLayerCache rowCache = new UiLayerCache();

    /** Shared themed window panel (glow + fill + outline), drawn into the static cache. */

    /**
     * The Done/Reset chrome buttons — kept as fields so the glass pass can
     * drive their surfaces pre-dim (ButtonWidget.renderGlassPass), the same
     * way ManagerListScreen drives its toolbar pair.
     */
    private ButtonWidget doneBtn;
    private ButtonWidget resetBtn;

    /**
     * Press-again confirmation for Reset (design language §8.7): the first
     * press arms (label "Confirm reset", the shared destructive styling), a
     * second press within the window resets, and the timeout, Escape or any
     * other click disarms. {@link #syncResetButton} polls the state each
     * frame so the timeout restores the label with no timer.
     */
    private final com.aurora.client.ui.interaction.ArmedAction resetConfirm = new com.aurora.client.ui.interaction.ArmedAction();
    /** The label/styling state {@link #syncResetButton} last applied (change detection only). */
    private boolean resetBtnArmed;
    /** Transient bottom-center confirmation after a completed reset (the manager screens' Toast). */
    private final com.aurora.client.ui.component.Toast resetToast = new com.aurora.client.ui.component.Toast();

    // Transient frame-timing instrumentation (debug level only).
    private long lastPerfLogMs = 0L;
    private long lastPerfFills = 0L;
    /**
     * True until the first {@link #init()} completes. Minecraft re-runs
     * {@code init()} on window resize as well as on open, so we gate the
     * one-shot {@link FeatureSetting#onDetailScreenOpen()} notifications
     * on this flag — otherwise a resize would wipe a search query the
     * player is mid-typing. A new screen instance is created for every
     * open, so this correctly resets per visit.
     */
    private boolean firstInit = true;

    /**
     * C-4: the controls this screen last registered per setting — the diff
     * baseline for DYNAMIC control sets (ItemScale's per-row removes). The
     * per-frame sweep below compares each setting's fresh
     * {@code interactionControls()} against it and registers/unregisters the
     * delta through the widget lifecycle, so a row added or removed
     * mid-session gets exactly one control and no semantic child outlives
     * its row (a removed control that held focus drops it here).
     */
    private final java.util.Map<FeatureSetting, java.util.List<SemanticActionControl>>
            registeredSettingControls = new java.util.IdentityHashMap<>();
    private final java.util.Map<FeatureSetting, Integer> settingIndices = new java.util.IdentityHashMap<>();
    /** Guards lifecycle teardown because onClose() replaces the screen and
     *  Minecraft then calls removed() on the same instance. */
    private boolean transientStateClosed = false;
    private int initWidth = -1, initHeight = -1, initScaleKey = Integer.MIN_VALUE;
    private long initThemeGen = Long.MIN_VALUE, initMetricsKey = Long.MIN_VALUE;
    private String initActiveProfile;
    private boolean initModuleCategories;
    private InspectorPage pendingReturnPage;
    private boolean pendingReturnFocusSearch;

    private void rebuildSettingIndices() {
        settingIndices.clear();
        var settings = meta.settings;
        for (int i = 0, n = settings.size(); i < n; i++) {
            settingIndices.put(settings.get(i), i);
        }
    }

    private void assignSettingTabOrder(FeatureSetting setting, List<SemanticActionControl> controls) {
        int base = 3000 + settingIndices.getOrDefault(setting, 999) * 4096;
        for (int j = 0, m = controls.size(); j < m; j++) {
            controls.get(j).setTabOrderGroup(base + j);
        }
    }

    boolean isClosing() {
        return windowMotion.isClosing();
    }

    void prepareReturn(InspectorPage next, boolean focusSearch) {
        this.pendingReturnPage = next;
        this.pendingReturnFocusSearch = focusSearch;
    }

    private void refreshEditBaseline(boolean pageChanged) {
        var cfg = AuroraConfig.get();
        if (sidebar.content.settings) {
            openedProfile = null;
            initialValues = null;
        } else if (pageChanged || initialValues == null
                || !java.util.Objects.equals(openedProfile, cfg.activeProfile)) {
            openedProfile = cfg.activeProfile;
            initialValues = meta.preferences().snapshot(cfg);
        }
    }

    @Override
    protected void repositionElements() {
        boolean returning = transientStateClosed;
        InspectorPage target = pendingReturnPage;
        boolean wantFocus = pendingReturnFocusSearch;
        pendingReturnPage = null;
        pendingReturnFocusSearch = false;
        if (!returning) {
            // Live resize / GUI scale change while this screen is active: keep search text,
            // scroll anchor, key capture, and edit baseline intact.
            super.repositionElements();
            return;
        }
        var cfg = AuroraConfig.get();
        if (!windowMotion.isClosing()
                && !sidebar.isArranging()
                && width == initWidth && height == initHeight
                && MenuScaleContext.activeScaleKey() == initScaleKey
                && ThemeManager.generation() == initThemeGen
                && AuroraFontRenderer.metricsKey() == initMetricsKey
                && java.util.Objects.equals(initActiveProfile, cfg.activeProfile)
                && initModuleCategories == cfg.moduleCategories) {
            transientStateClosed = false;
            if (target != null && target != sidebar.content) {
                if (target.settings != sidebar.content.settings) {
                    switchTab(target, wantFocus);
                } else {
                    switchPage(target);
                    if (wantFocus) navigatedInPlace();
                }
            } else {
                refreshEditBaseline(false);
                layoutFontKey = Long.MIN_VALUE;
                refreshLayout();
                scroll.set(Math.clamp(sidebar.savedScroll(), 0, rowsLayout.maxScroll()));
                for (FeatureSetting s : meta.settings) s.onDetailScreenOpen();
                if (wantFocus) navigatedInPlace();
            }
            return;
        }
        boolean pageChanged = target != null && target != sidebar.content;
        if (pageChanged) {
            recordEdits();
            sidebar.content = target;
            this.meta = target.meta;
            this.currentTitle = Component.literal(target.meta.displayName);
            this.fittedTitleRoom = -1;
            this.titleText = null;
        }
        super.repositionElements();
        // Rebuild return path skips firstInit: refresh destination baseline, scroll, and open hooks.
        transientStateClosed = false;
        refreshEditBaseline(pageChanged);
        scroll.set(Math.clamp(sidebar.savedScroll(), 0, rowsLayout.maxScroll()));
        for (FeatureSetting s : meta.settings) s.onDetailScreenOpen();
        if (wantFocus) navigatedInPlace();
    }

    public FeatureDetailScreen(Screen parent, FeatureMetadata meta) {
        this(parent, new SplitMenu(parent).forFeature(meta));
        if (sidebar.content.settings) revealMatch(null, meta.displayName);
    }

    /**
     * Search reveal (2026-11-12): a setting a search result matched. On the
     * first frame its section opens and the list scrolls it into view; it
     * then wears a fading accent outline for {@link #REVEAL_MS}.
     */
    private FeatureSetting pendingReveal;
    private FeatureSetting revealed;
    private long revealStartMs;
    private static final long REVEAL_MS = 1600L;

    /** Scrolls {@code setting} (or the paired row holding it) into view and briefly outlines it (see {@link #pendingReveal}). Returns this screen. */
    public FeatureDetailScreen reveal(FeatureSetting setting) {
        if (setting != null && meta.settings.contains(setting.row())) {
            pendingReveal = setting.row();
            sidebar.content.prepareReveal(pendingReveal);
            if (pendingReveal.section() != null) pendingReveal.section().expandForReveal();
        }
        return this;
    }

    private int pageArrowX() {
        var viewport = rowsLayout.viewport();
        return viewport.x + viewport.width / 2;
    }

    private void drawBodyFades(GuiGraphicsExtractor ctx, int x, int width, int top, int bottom,
                               float scale, double maxScroll, int surface) {
        double offset = scroll.current();
        ScrollFade.drawTop(ctx, x, width, top, Math.max(1, Math.round(ScrollFade.FADE_PX * scale)),
                offset * scale, surface);
        // Leave complete rows untouched at rest.
        if (offset > 0 || restCut) {
            int depth = 12;
            ScrollFade.drawBottom(ctx, x, width, bottom, Math.max(1, Math.round(depth * scale)),
                    (maxScroll - offset) * scale, surface);
        }
    }

    /** The reveal outline: accent, fading out over its last half. */
    private void paintReveal(GuiGraphicsExtractor ctx, int x, int y, int w, int h) {
        long age = System.currentTimeMillis() - revealStartMs;
        if (age >= REVEAL_MS) {
            revealed = null;
            return;
        }
        float fade = Math.min(1f, 2f * (1f - age / (float) REVEAL_MS));
        int accent = MaterialSurface.color(ThemeToken.ACCENT);
        com.aurora.client.ui.util.RenderUtil.drawRoundedOutlineAA(ctx, x, y, w, h,
                AuroraTheme.RADIUS_SMALL, 1f,
                ThemeManager.withAlpha(accent, Math.round((accent >>> 24) * fade)));
    }

    /** The sidebar opened a destination on this screen: hand typing back to Instant Search, as a fresh screen would. */
    void navigatedInPlace() {
        navigatedInPlace = true;
        sidebar.focusInstantSearch(this);
    }

    /** In-place Features ↔ Settings tab switch keeping this screen and sidebar widgets alive. */
    void switchTab(InspectorPage next, boolean focusSearch) {
        if (next == null || next == sidebar.content) return;
        switchPage(next);
        if (resetBtn != null) {
            if (next.settings) {
                NativeGui.visible(resetBtn, false);
                resetBtn.active = false;
                if (this.getFocused() == resetBtn) this.setFocused(null);
                this.removeWidget(resetBtn);
            } else {
                NativeGui.visible(resetBtn, true);
                resetBtn.active = true;
                if (!this.children().contains(resetBtn)) this.addRenderableWidget(resetBtn);
                placeReset();
            }
        }
        sidebar.refreshListForTab(this::addWidget);
        if (focusSearch) navigatedInPlace();
        else if (this.getFocused() != null) this.setFocused(null);
    }

    /**
     * In-place destination switch: keeps this screen, sidebar, EditBox, Done/Reset buttons,
     * and all ~50 sidebar widgets alive while swapping only the active inspector page.
     */
    void switchPage(InspectorPage next) {
        if (next == null || next == sidebar.content) return;
        recordEdits();
        sidebar.rememberScroll(scroll.current());
        FeatureSetting.clearHostBand();
        FeatureSetting.clearFocus();
        for (FeatureSetting s : meta.settings) {
            s.pinHeader(false);
            s.onDetailScreenClose();
        }
        for (var controls : registeredSettingControls.values()) {
            for (SemanticActionControl c : controls) {
                if (this.getFocused() == c) this.setFocused(null);
                this.removeWidget(c);
            }
        }
        registeredSettingControls.clear();
        if (this.quarantineBtn != null) {
            if (this.getFocused() == this.quarantineBtn) this.setFocused(null);
            this.removeWidget(this.quarantineBtn);
            this.quarantineBtn = null;
        }

        this.meta = next.meta;
        this.currentTitle = Component.literal(next.meta.displayName);
        sidebar.swapContent(next, this::addWidget, this::removeWidget);
        if (!next.settings) {
            openedProfile = AuroraConfig.get().activeProfile;
            initialValues = meta.preferences().snapshot(AuroraConfig.get());
        } else {
            openedProfile = null;
            initialValues = null;
        }
        resetConfirm.disarm();
        syncResetButton();
        activeDragSetting = null;
        fixedHeaderSetting = null;
        pendingReveal = null;
        revealed = null;
        fittedTitleRoom = -1;
        titleText = null;
        layoutFontKey = Long.MIN_VALUE;
        rowHeights = null;

        com.aurora.client.screen.setting.SectionHeaderSetting.bind(meta.settings, meta.id);
        if (compact() && split != null && compactFrame != null) {
            sidebar.content.expandColumns();
            sidebar.content.resize(compactFrame.width() - ROW_LEFT - rowRight(), split.previewHeight());
            refreshLayout();
            if (quarantinedHeader) {
                int qRowY = compactFrame.y() + com.aurora.client.ui.util.UiDensity.HEADER + 4
                        + descriptionLines.size() * descriptionPitch();
                int qBtnX = compactFrame.x() + LIST_W - com.aurora.client.ui.util.UiDensity.FRAME_EDGE - quarantineBtnW;
                this.quarantineBtn = ButtonWidget.semantic(
                        qBtnX, qRowY, quarantineBtnW, QUARANTINE_BTN_H,
                        Component.literal("Turn back on"),
                        "Remove crash quarantine and turn this feature back on.",
                        () -> {
                            com.aurora.client.health.CrashQuarantine.unquarantine(meta.id, AuroraConfig.get());
                            if (!meta.isEnabled()) {
                                meta.setEnabled(true);
                                AuroraConfig.save();
                            }
                            resetToast.flash("Turned " + meta.displayName + " back on", 1800L);
                            this.rebuildWidgets();
                        }).glassStyle(com.aurora.client.ui.component.Button.GlassStyle.STAINED).primary(true);
                this.quarantineBtn.setTabOrderGroup(2002);
                this.addRenderableWidget(this.quarantineBtn);
            }
        }
        rebuildSettingIndices();
        for (FeatureSetting setting : meta.settings) {
            if (!setting.isVisible()) continue;
            var controls = setting.controlsWithReset();
            assignSettingTabOrder(setting, controls);
            registeredSettingControls.put(setting, controls);
            for (SemanticActionControl control : controls) {
                control.setFocused(false);
                control.setAvailable(false);
                this.addWidget(control);
            }
        }
        scroll.set(Math.clamp(sidebar.savedScroll(), 0, rowsLayout.maxScroll()));
        for (FeatureSetting s : meta.settings) {
            s.onDetailScreenOpen();
        }
    }

    /** Pulsar owns its dashboard. All Aurora feature links use the same inspector. */
    public static Screen destination(Screen parent, FeatureMetadata meta) {
        if ("pulsar".equals(meta.id)) return new dev.phenomena.gui.screens.PhenomenaScreen(parent);
        return new FeatureDetailScreen(parent, meta);
    }

    @Override
    protected void init() {
        com.aurora.client.screen.setting.SectionHeaderSetting.bind(meta.settings, meta.id);
        if (compact()) {
            split = com.aurora.client.ui.util.SplitLayout.resolve(width, height);
            compactFrame = split.detail();
            sidebar.content.expandColumns();
            sidebar.content.resize(compactFrame.width() - ROW_LEFT - rowRight(), split.previewHeight());
            sidebar.init(this, split, font, this::addWidget);
            LIST_W = compactFrame.width();
            ROW_GAP = com.aurora.client.ui.util.UiDensity.ROW_GAP;
            layoutFontKey = Long.MIN_VALUE;
            refreshLayout();
        }
        // Done — the rollout's vanilla-backed representative (Phase A): the
        // SemanticAction owns the behavior callback while vanilla keeps the
        // pointer/keyboard/focus routing AND the click sound (the action is
        // SemanticSound.NONE, so nothing doubles), and its description
        // supplements the button narration. Reset stays legacy (destructive,
        // excluded from this rollout).
        this.doneBtn = ButtonWidget.semantic(
                this.width - DONE_W - DONE_RIGHT_MARGIN, DONE_TOP_MARGIN,
                DONE_W, DONE_H,
                Component.literal("Done"),
                "Close this screen and return.",
                this::onClose).glassStyle(com.aurora.client.ui.component.Button.GlassStyle.STAINED).primary(true);
        // Done is the screen's primary action, accent-filled; Reset beside it is a quiet ghost
        // (owner decision 2026-11-14, superseding the 2026-10-19 neutral-Done ruling).
        this.doneBtn.setTabOrderGroup(2001);
        this.addRenderableWidget(this.doneBtn);

        // Reset-to-defaults button immediately to the left of Done. Persists
        // immediately so the change is visible to other open screens. Phase A:
        // vanilla-backed semantic like Done (destructive — the semantic layer
        // only names it; colors/labels/behavior are untouched). Destructive
        // confirmation (design language §8.7): press again within 3 s to
        // fire; Escape or any other click disarms. The button is sized from
        // the WIDER of its two labels so "Confirm reset" never ellipsizes or
        // shifts Done ("Confirm reset" measures ~50 px at the compact 8 px
        // raster against the 28 px label room of a 48 px HEADER_BUTTON_W).
        int resetW = compact() ? 70 : Math.max(70, this.font.width("Confirm reset") + 22);
        int resetX = this.width - DONE_W - DONE_RIGHT_MARGIN - resetW - 6;
        this.resetBtn = ButtonWidget.semantic(
                resetX, DONE_TOP_MARGIN,
                resetW, DONE_H,
                Component.literal(resetConfirm.isArmed() ? "Confirm reset" : "Reset"),
                "Resets this feature's settings to their defaults and saves. Press again to confirm.",
                () -> {
                    if (resetConfirm.press()) {
                        meta.reset();
                        AuroraConfig.save();
                        resetToast.flash("Reset " + meta.displayName, 1500L);
                    }
                    syncResetButton();
                }).glassBackground(true).theming(com.aurora.client.ui.component.Button.Theming.GHOST); // secondary to Done (2026-11-14)
        this.resetBtn.setTabOrderGroup(2000);
        this.resetBtn.destructive(resetConfirm.isArmed());
        if (sidebar.content.settings) {
            NativeGui.visible(resetBtn, false);
            resetBtn.active = false;
        } else this.addRenderableWidget(this.resetBtn);

        // Custom-painted semantic controls join vanilla's child/narratable
        // lifecycle without joining its render list. Their setting remains
        // the sole pixel and clipped-pointer owner.
        if (compact()) {
            int bw = com.aurora.client.ui.util.UiDensity.HEADER_BUTTON_W, bh = com.aurora.client.ui.util.UiDensity.HEADER_BUTTON_H;
            doneBtn.setWidth(bw); doneBtn.setHeight(bh);
            doneBtn.setX(compactFrame.x() + LIST_W - bw - rowRight());
            doneBtn.setY(compactFrame.y() + Math.round(com.aurora.client.ui.util.UiDensity.headerY(bh)));
            // Reset keeps Done's height and right-edge anchor but sizes to its current label, so the
            // ghost word sits beside Done (council 2026-11-18: a box sized for "Confirm reset" left
            // "Reset" floating 30 px away). Arming grows it leftwards; Done never moves.
            resetBtn.setHeight(bh);
            resetBtn.setY(doneBtn.getY());
            placeReset();
            if (quarantinedHeader) {
                int qRowY = compactFrame.y() + com.aurora.client.ui.util.UiDensity.HEADER + 4
                        + descriptionLines.size() * descriptionPitch();
                int qBtnX = compactFrame.x() + LIST_W - com.aurora.client.ui.util.UiDensity.FRAME_EDGE - quarantineBtnW;
                this.quarantineBtn = ButtonWidget.semantic(
                        qBtnX, qRowY, quarantineBtnW, QUARANTINE_BTN_H,
                        Component.literal("Turn back on"),
                        "Remove crash quarantine and turn this feature back on.",
                        () -> {
                            com.aurora.client.health.CrashQuarantine.unquarantine(meta.id, AuroraConfig.get());
                            if (!meta.isEnabled()) {
                                meta.setEnabled(true);
                                AuroraConfig.save();
                            }
                            resetToast.flash("Turned " + meta.displayName + " back on", 1800L);
                            this.rebuildWidgets();
                        }).glassStyle(com.aurora.client.ui.component.Button.GlassStyle.STAINED).primary(true);
                this.quarantineBtn.setTabOrderGroup(2002);
                this.addRenderableWidget(this.quarantineBtn);
            } else {
                this.quarantineBtn = null;
            }
        }
        com.aurora.client.ui.util.AsyncPreviewTextures.preload(com.aurora.client.ui.util.AsyncPreviewTextures.BOREALIS);
        resetBtnArmed = resetConfirm.isArmed();
        registeredSettingControls.clear();
        rebuildSettingIndices();
        for (FeatureSetting setting : meta.settings) {
            if (!setting.isVisible()) continue;
            var controls = setting.controlsWithReset();
            assignSettingTabOrder(setting, controls);
            registeredSettingControls.put(setting, controls);
            for (SemanticActionControl control : controls) {
                control.setFocused(false);
                control.setAvailable(false);
                this.addWidget(control);
            }
        }
        var cfg = AuroraConfig.get();
        initWidth = width;
        initHeight = height;
        initScaleKey = MenuScaleContext.activeScaleKey();
        initThemeGen = ThemeManager.generation();
        initMetricsKey = AuroraFontRenderer.metricsKey();
        initActiveProfile = cfg.activeProfile;
        initModuleCategories = cfg.moduleCategories;

        // Notify every setting the first time this screen instance is
        // initialized (i.e. on open) so stateful settings (e.g. a search
        // field) can claim initial focus / reset themselves. Skipped on
        // subsequent init() calls (window resize) so a player mid-typing
        // doesn't lose their query. Settings are long-lived singletons
        // shared across opens, so onDetailScreenOpen() is the natural
        // place to (re)initialize per-open transient state.
        transientStateClosed = false;
        if (firstInit) {
            firstInit = false;
            scroll.set(Math.clamp(sidebar.savedScroll(), 0, rowsLayout.maxScroll()));
            windowMotion.beginOpen(System.nanoTime());
            for (FeatureSetting s : meta.settings) {
                s.onDetailScreenOpen();
            }
        }
    }

    /**
     * True when the main render target holds a live world — i.e. the glass
     * capture source is valid. Mirrors {@code BlurPanelRenderer}'s own
     * menu-context guard so this screen never drops the vanilla backdrop in
     * a context where glass cannot engage (no level loaded: the renderer
     * declines and the opaque fallback wants the vanilla backdrop).
     */
    private boolean liveWorldBackdrop() {
        return this.minecraft != null && this.minecraft.level != null;
    }

    /**
     * Re-labels and re-styles Reset from the confirmation state — called on
     * press and once per frame, so the 3 s timeout restores "Reset" with no
     * timer. Armed state is carried by the LABEL and the shared destructive
     * styling (the resting ghost becomes the destructive field face with its
     * red label); never by a new tint (§6 convention 9).
     */
    private void syncResetButton() {
        if (resetBtn == null) return;
        boolean armed = resetConfirm.isArmed();
        if (armed == resetBtnArmed) return;
        resetBtnArmed = armed;
        resetBtn.setMessage(Component.literal(armed ? "Confirm reset" : "Reset"));
        resetBtn.destructive(armed);
        if (compact()) placeReset();
    }

    /** Reset's width follows its label; its right edge stays 6 px left of Done. */
    private void placeReset() {
        boolean scoped = com.aurora.client.ui.util.AuroraFontRenderer.enterWindowScope(this);
        try {
            int resetBw = this.font.width(resetBtn.getMessage()) + 22; // the painter ellipsizes past w - 20
            resetBtn.setWidth(resetBw);
            resetBtn.setX(doneBtn.getX() - resetBw - 6);
        } finally {
            if (scoped) com.aurora.client.ui.util.AuroraFontRenderer.exitWindowScope();
        }
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        // With a live world behind the screen, skip vanilla's background
        // sandwich (full-screen blur + dark gradient) — the glass panels
        // must sample the LIVE world, not an already-darkened,
        // already-blurred backdrop. With no level loaded the glass renderer
        // declines anyway (its menu-context guard) and the opaque fallback
        // wants the vanilla backdrop as before, so the override is
        // conditional on the same validity check the renderer uses.
        if(MaterialSurface.unified() && GlassSurface.renderMenuPanorama(this,g,delta)) return;
        if (liveWorldBackdrop()) return;
        super.extractBackground(g, mouseX, mouseY, delta);
    }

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
        syncResetButton(); // the confirm timeout restores the label with no timer
        if (pendingReveal instanceof com.aurora.client.screen.setting.SectionHeaderSetting header) header.expandForReveal();
        else if (pendingReveal != null && pendingReveal.section() != null) {
            pendingReveal.section().expandForReveal();
            if (!pendingReveal.isVisible()) pendingReveal = pendingReveal.section();
        }
        refreshLayout();
        int listX = rowsLayout.viewport().x - ROW_LEFT;
        int totalRowsH = rowsLayout.extent();
        double maxScroll = rowsLayout.maxScroll();
        if (pendingReveal != null) {
            var target = rowsLayout.bounds(pendingReveal);
            float offset = target == null ? 0 : target.top() - bodyTop();
            // A third of the way down the body, so the rows above give context.
            scroll.set(Math.max(0, Math.min(maxScroll, offset - (bodyBottom() - bodyTop()) / 3.0)));
            revealed = pendingReveal;
            revealStartMs = System.currentTimeMillis();
            pendingReveal = null;
        }

        scroll.reducedMotion(AuroraConfig.get().reducedMotion);
        scroll.advance(maxScroll);

        // ---- One stationary container window ----
        final int WINDOW_PAD_TOP    = 10;
        final int WINDOW_PAD_BOTTOM = 10;

        int windowY = compact() ? compactFrame.y() : TOP_PAD - WINDOW_PAD_TOP;
        int windowH = compact() ? compactFrame.height() : bodyBottom() - windowY + WINDOW_PAD_BOTTOM;

        long winNow = System.nanoTime();
        boolean winReduced = AuroraConfig.get().reducedMotion || !sidebar.opensWindow;
        float winP = windowMotion.progress(winNow, winReduced);

        // ---- 1. Glass pass — every glass surface paints BEFORE the dim ----
        // (§6 convention 6, structural: the ManagerListScreen skeleton.) The
        // pass opens here so each surface's rim finish defers past the dim;
        // GlassSurface.overlayDim below closes it, paints the dim, and
        // flushes the deferred rims. Live GPU glass UNDER the cached layer:
        // the dim veils the panel and its surroundings equally — the backdrop
        // must not read brighter inside the panel than outside it. The window
        // panel uses the depressed treatment (main containers read as
        // recessed); its tint is the ordinary WINDOW_FILL fill, whose alpha
        // already carries the theme's Background Opacity — still exactly one
        // application point. When the renderer declines (no world, screenshot
        // suppression, tiny/clipped panel, failure), the unified material's
        // cached face stays the same. Legacy chrome includes that fallback.
        GlassSurface.beginGlassPass();
        int frameX = split.frame().x();
        int frameW = split.frame().width();
        float frameRadius = MaterialSurface.WINDOW_RADIUS;
        boolean gp = WindowPose.push(ctx, frameX + frameW / 2f, windowY + windowH / 2f, winP);
        try {
            GlassSurface.container(ctx, frameX, windowY, frameW, windowH, frameRadius);
        } finally {
            if (gp) ctx.pose().popMatrix();
        }

        // ---- Static-layer caches: rows' cacheable shapes (legacy non-unified path only) ----
        // Unified theme settings paint all tracks and controls through cached MaterialTemplates
        // in renderOverlay(), so renderShapes() emits zero pixels; skipping rowCache avoids
        // allocating, clearing and re-uploading a multi-MB empty texture on every scroll frame.
        int rowX = listX + ROW_LEFT, rowY = bodyTop();
        int rowW = LIST_W - ROW_LEFT - rowRight(), rowH = Math.max(1, bodyBottom() - rowY);
        boolean useRowCache = !MaterialSurface.unified();
        if (useRowCache) {
            float guiScale = com.aurora.client.ui.util.MenuScaleContext.activeScale();
            int scaleKey = com.aurora.client.ui.util.MenuScaleContext.activeScaleKey();
            rowCache.ensureRegion(Math.round(rowX * guiScale), Math.round(rowY * guiScale),
                    Math.max(1, Math.round(rowW * guiScale)), Math.max(1, Math.round(rowH * guiScale)));
            int fingerprint = 0;
            for (FeatureSetting s : meta.settings) if (s.isVisible()) fingerprint = fingerprint * 31 + s.shapeFingerprint();
            long baseVersion = ThemeManager.generation() * 1_000_003L ^ ((long) scaleKey * 65537L);
            long rowVersion = baseVersion ^ ((long) fingerprint * 100_000_009L)
                    ^ ((long) totalRowsH * 31L) ^ ((long) (int) scroll.current() * 104729L) ^ bodyTop();

            if (!rowCache.isCurrent(rowVersion)) {
                rowCache.clear();
                RenderUtil.RectSink prev = RenderUtil.beginCapture(rowCache.sink());
                try {
                    for (FeatureSetting s : meta.settings) {
                        var box = rowsLayout.bounds(s);
                        if (box != null && rowsLayout.visible(box, layoutScroll()))
                            s.renderShapes(ctx, rowX(box), settingY(s, (int) box.y(layoutScroll())), rowWidth(box), 0, 0);
                    }
                } finally {
                    RenderUtil.endCapture(prev);
                }
                rowCache.commit(rowVersion);
            }
        }

        // Per-setting glass pass — after the capture pass above (a tint fill
        // painted during capture would rasterize into the cache) and before
        // the dim + cached blit, so cached content rasterized into the cache
        // stacks on top of the glass. The screen walks each row's CURRENT
        // geometry (same walk the overlay loop below uses, so a scroll
        // frame's pass paints exactly where the content will) and every
        // glass-painting setting takes it from there: the preview card, the
        // pill widgets (enum trigger/keybind/key-list/item-scale "+"), the
        // segmented tracks and ButtonSetting rows via their embedded shared
        // components, and the search/numeric fields via EditBoxMixin's
        // frame-stamp split. Widgets gate on GlassSurface.passOpen()
        // themselves — which is now open — so on screens still on the legacy
        // frame order (AuroraScreen's inline Settings rows) the same widgets
        // keep painting in place inside render, unchanged. Falls back per
        // element when declined. EnumSetting's expanded popup is the one
        // deliberate above-the-dim surface (§9): it keeps painting in the
        // content pass through GlassSurface.aboveDimControl.
        if (fixedHeaderSetting != null)
            fixedHeaderSetting.renderFixedHeaderGlass(ctx, settingX(listX), (int) fixedLayout.at(0).top(), settingW());
        GlassSurface.enableScissor(ctx, listX + ROW_LEFT, bodyTop(), listX + LIST_W - rowRight(), bodyBottom());
        double curScroll = layoutScroll();
        for (int i = 0, n = rowsLayout.size(); i < n; i++) {
            var box = rowsLayout.at(i);
            FeatureSetting setting = (FeatureSetting) box.key();
            int gy = (int) box.y(curScroll);
            int gh = (int) box.height();
            boolean rowVisible = rowsLayout.visible(box, curScroll);
            var controls = setting.controlsWithReset();
            // C-4 dynamic-set diff: reconcile every transition including transitions to/from empty lists
            // — zero allocation on the unchanged path (identity compare against the setting's cached list).
            var prev = registeredSettingControls.get(setting);
            if (!sameControlList(prev, controls)) {
                if (controls.isEmpty()) registeredSettingControls.remove(setting);
                else {
                    assignSettingTabOrder(setting, controls);
                    registeredSettingControls.put(setting, controls);
                }
                previousControls.clear();
                currentControls.clear();
                if (prev != null) previousControls.addAll(prev);
                currentControls.addAll(controls);
                for (SemanticActionControl c : controls) {
                    if (!previousControls.contains(c)) {
                        c.setFocused(false);
                        c.setAvailable(false);
                        this.addWidget(c);
                    }
                }
                if (prev != null) for (SemanticActionControl c : prev) {
                    if (!currentControls.contains(c)) {
                        if (this.getFocused() == c) this.setFocused(null);
                        this.removeWidget(c);
                    }
                }
            }
            if (!controls.isEmpty()) {
                boolean available = setting == fixedHeaderSetting || rowVisible;
                for (SemanticActionControl control : controls) {
                    control.setAvailable(available);
                    boolean pinned = setting == fixedHeaderSetting && setting.fixedHeaderControls().contains(control);
                    control.setScrollFocusTarget(!pinned && setting.controlVisible(control));
                    if (!available) control.setBounds((int) box.x(), gy, (int) box.width(), gh);
                }
                setting.onInteractionAvailabilityChanged(available);
            }
            if (rowVisible) {
                setting.renderGlassPass(ctx, rowX(box), settingY(setting, gy), rowWidth(box));
            }
        }
        // Clear both availability and scroll-focus eligibility for any registered setting now hidden from rowsLayout.
        for (var entry : registeredSettingControls.entrySet()) {
            if (rowsLayout.bounds(entry.getKey()) == null) {
                for (var control : entry.getValue()) {
                    control.setAvailable(false);
                    control.setScrollFocusTarget(false);
                    if (this.getFocused() == control) this.setFocused(null);
                }
            }
        }

        GlassSurface.disableScissor(ctx);

        // Chrome buttons' surfaces — the ButtonWidget discipline from
        // ManagerListScreen; their super.render below then paints labels only.
        if (doneBtn != null) doneBtn.renderGlassPass(ctx);
        if (resetBtn != null && NativeGui.visible(resetBtn)) resetBtn.renderGlassPass(ctx);
        sidebar.glass(ctx);

        // ---- 2. Dim — closes the glass pass, veils every surface like it ----
        // veils the world, flushes the deferred rim finishes, and from here
        // on any glass body paint is reported as an ordering violation.
        GlassSurface.overlayDim(ctx, this.width, this.height);
        boolean winPosed = WindowPose.push(ctx, frameX + frameW / 2f, windowY + windowH / 2f, winP);
        try {
        // Stationary frame chrome sits above dim and outside the body scissor.
        MaterialSurface.parent(ctx, frameX, windowY, frameW, windowH, frameRadius,
                MaterialSurface.frameInset(frameRadius), winP);

        int effMouseX = mouseX;
        int effMouseY = mouseY;
        sidebar.paint(ctx, effMouseX, effMouseY, delta);
        // Only the body scrolls; the frame and search header have fixed geometry.
        var bodyClip = MenuScaleContext.enableScissor(ctx, listX + ROW_LEFT, bodyTop(), listX + LIST_W - rowRight(), bodyBottom());
        float overscroll = scroll.overscrollOffset();
        if (overscroll != 0f) {
            ctx.pose().pushMatrix();
            ctx.pose().translate(0f, -overscroll);
        }

        // Rows' cached shape layer — the second blit, under the boundary (legacy path only).
        if (useRowCache) rowCache.blitAt(ctx, rowX, rowY, rowW, rowH);

        sidebar.content.paintGroups(ctx, rowsLayout, curScroll);
        // Live overlay: text, hover feedback, animated values.
        for (int i = 0, n = rowsLayout.size(); i < n; i++) {
            var box = rowsLayout.at(i);
            if (!rowsLayout.visible(box, layoutScroll())) continue;
            FeatureSetting s = (FeatureSetting) box.key();
            int y = (int) box.y(curScroll);
            int h = (int) box.height();
            s.renderOverlay(ctx, rowX(box), settingY(s, y), rowWidth(box), effMouseX, effMouseY);
            if (s == revealed) paintReveal(ctx, (int) box.x(), y, (int) box.width(), h);
        }

        if (overscroll != 0f) ctx.pose().popMatrix();
        if (compact()) {
            // Rows fade into the window tint at both clip edges while more content lies beyond.
            int fadeSurface = MaterialSurface.color(ThemeToken.WINDOW_FILL);
            if (totalRowsH == 0)
                ctx.text(this.font, AuroraFontRenderer.caption(meta.id.equals("saturation_bar")
                                ? "Saturation drains before your hunger bar drops."
                                : "This feature has no additional settings."),
                        com.aurora.client.ui.util.UiDensity.detailTitleX(compactFrame),
                        AuroraFontRenderer.captionY(this.font, bodyTop() + 2, -1),
                        MaterialSurface.color(ThemeToken.ON_BACKGROUND_MUTED), false);
            if (bodyClip != null) {
                // The scissor rounds outwards. Use those exact edges for the fade too, so a
                // fractional menu scale cannot expose a bright row or column beyond the gradient.
                var pose = ctx.pose();
                float scaleY = pose.m11();
                pose.pushMatrix();
                try {
                    pose.identity();
                    drawBodyFades(ctx, bodyClip.left(), bodyClip.width(), bodyClip.top(), bodyClip.bottom(),
                            scaleY, maxScroll, fadeSurface);
                } finally {
                    pose.popMatrix();
                }
            } else {
                drawBodyFades(ctx, rowX, rowW, bodyTop(), bodyBottom(), 1f, maxScroll, fadeSurface);
            }
        }
        if (compact() && !sidebar.content.floatingEditors.isEmpty()) {
            for (FeatureSetting setting : sidebar.content.floatingEditors) {
                if (!setting.isVisible()) continue;
                for (FeatureSetting part : setting.rowParts()) {
                    if (!part.isVisible()) continue;
                    if (part instanceof com.aurora.client.screen.setting.EnumSetting<?> row && row.popupVisible())
                        row.renderFloatingOverlay(ctx, effMouseX, effMouseY);
                    if (part instanceof com.aurora.client.screen.setting.ColorSetting row) row.renderFloatingEditor(ctx);
                }
            }
        }
        ctx.disableScissor();
        if (compact()) {
            int titleX = listX + ROW_LEFT;
            // Title role (§4.1): the feature name in the heavier cut, centred on the Reset/Done row;
            // its description sits beneath in secondary text, the health or credit line last.
            boolean titleSwitch = !sidebar.content.settings && !meta.noSettingsToggle;
            int titleRight = NativeGui.visible(resetBtn) ? resetBtn.getX() : doneBtn.getX();
            float titleScale = 1.16f;
            int titleRoom = Math.max(0, titleRight - titleX - (titleSwitch ? 44 : 6));
            long titleMetrics = AuroraFontRenderer.metricsKey();
            if (titleRoom != fittedTitleRoom || fittedTitleMetrics != titleMetrics) {
                fittedTitleRoom = titleRoom;
                fittedTitleMetrics = titleMetrics;
                String breadcrumb = AuroraFontRenderer.ellipsizeRole(this.font, meta.displayName,
                        (int) (titleRoom / titleScale), AuroraFontRenderer.Role.TITLE);
                titleText = AuroraFontRenderer.role(breadcrumb, AuroraFontRenderer.Role.TITLE);
                titleWidth = Math.round(this.font.width(titleText) * titleScale);
            }
            int centerY = doneBtn.getY() + doneBtn.getHeight() / 2;
            if (titleSwitch) {
                int end = titleX + titleWidth;
                sidebar.paintTitleSwitch(ctx, end + 6, centerY, effMouseX, effMouseY);
                if ((meta.id.equals("ping") || meta.id.equals("cps")) && end + 49 < titleRight) {
                    String scope = AuroraFontRenderer.ellipsizeCaption(font, "Standalone HUD", titleRight - end - 49);
                    ctx.text(font, AuroraFontRenderer.caption(scope), end + 44, centerY - 4,
                            MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
                }
            }
            ctx.pose().pushMatrix();
            ctx.pose().translate(titleX, centerY);
            ctx.pose().scale(titleScale, titleScale);
            ctx.pose().translate(-titleX, -centerY);
            ctx.text(this.font, titleText, titleX,
                    AuroraFontRenderer.roleTextY(this.font, compactFrame.y() + com.aurora.client.ui.util.UiDensity.HEADER_TOP, com.aurora.client.ui.util.UiDensity.TOOL, AuroraFontRenderer.Role.TITLE),
                    MaterialSurface.color(ThemeToken.ON_BACKGROUND), false);
            ctx.pose().popMatrix();
            int captionH = AuroraFontRenderer.captionLineHeight(this.font);
            int lineY = AuroraFontRenderer.captionTextY(this.font, compactFrame.y() + com.aurora.client.ui.util.UiDensity.HEADER + 4,
                    captionH);
            for (String line : descriptionLines) {
                ctx.text(this.font, summaryText, titleX, lineY, MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
                int lineW = summaryWidth;
                if (fullHeaderDescription != null && !fullHeaderDescription.isBlank() && !line.equals(fullHeaderDescription)
                        && com.aurora.client.ui.component.TooltipPresenter.hit(titleX, lineY - 1, lineW, captionH + 2, effMouseX, effMouseY)) {
                    com.aurora.client.ui.component.TooltipPresenter.offer(meta, fullHeaderDescription,
                            titleX, lineY - 1, lineW, captionH + 2);
                }
                lineY += descriptionPitch();
            }
            if (headerLineText != null) {
                int headerLineY = (quarantinedHeader && quarantineBtn != null)
                        ? AuroraFontRenderer.captionTextY(this.font, quarantineBtn.getY(), QUARANTINE_BTN_H)
                        : lineY;
                ctx.text(this.font, headerLineText, titleX, headerLineY,
                        com.aurora.client.health.FeatureHealth.headlineFor(meta.id) != null
                                ? ThemeManager.color(ThemeToken.STATUS_WARNING) : MaterialSurface.color(ThemeToken.ON_BACKGROUND_MUTED), false);
            }
            int ruleY = compactFrame.y() + headerH + 3;
            ctx.fill(titleX, ruleY, listX + LIST_W - rowRight(), ruleY + 1,
                    ThemeManager.withAlpha(MaterialSurface.color(ThemeToken.ON_BACKGROUND), 0x30));
            if (maxScroll > 0) {
                var thumb = com.aurora.client.ui.component.ScrollbarChrome.thumb(scroll, bodyTop(), bodyBottom() - bodyTop(), maxScroll, 24, com.aurora.client.ui.util.MenuScaleContext.activeScale());
                int barX = listX + LIST_W - 9;
                com.aurora.client.ui.component.ScrollbarChrome.track(ctx, barX, bodyTop(), bodyBottom() - bodyTop(), ThemeToken.ON_BACKGROUND);
                com.aurora.client.ui.component.ScrollbarChrome.draw(ctx, barX, thumb, scroll.isDragging(), ThemeToken.ON_BACKGROUND);
                // When a group fits exactly, the fade alone cannot signal the next group.
                if (maxScroll - scroll.current() > 1) {
                    SplitMenu.pageArrow(ctx, font, pageArrowX(), bodyBottom(), effMouseX, effMouseY);
                }
            }
        }

        if (fixedHeaderSetting != null)
            fixedHeaderSetting.renderFixedHeader(ctx, settingX(listX), (int) fixedLayout.at(0).top(), settingW(), effMouseX, effMouseY);

        // Reconcile nested controls against their final painted bounds. Hidden rows
        // cannot retain keyboard availability; the pinned Add control owns its header.
        var bodyBand = FeatureSetting.hostBand();
        for (var entry : registeredSettingControls.entrySet()) {
            FeatureSetting setting = entry.getKey();
            if (!setting.isVisible()) continue;
            var controls = entry.getValue();
            if (controls == null) continue;
            for (SemanticActionControl control : controls) {
                boolean header = setting == fixedHeaderSetting && setting.fixedHeaderControls().contains(control)
                        && control.getY() >= TOP_PAD && control.getBottom() <= bodyTop();
                boolean visible = bodyBand.intersects(control.getX(), control.getY(), control.getWidth(), control.getHeight());
                control.setAvailable(control.isAvailable() && (header || visible) && setting.controlVisible(control));
                if (!control.isAvailable() && !control.isScrollFocusTarget() && this.getFocused() == control) this.setFocused(null);
            }
        }

        // Children: Done button.
        super.extractRenderState(ctx, effMouseX, effMouseY, delta);

        if (sidebar.suggestions.open()) sidebar.suggestions.draw(ctx, effMouseX, effMouseY);
        else com.aurora.client.ui.component.TooltipPresenter.drawInPanes(ctx, frameX, windowY, frameW, windowH,
                frameX + split.sidebar());
        } finally {
            if (winPosed) ctx.pose().popMatrix();
        }

        // Post-reset confirmation (the manager screens' toast): 1.5 s, bottom-center.
        resetToast.render(ctx, this.font, this.width, this.height,
                AuroraTheme.RADIUS_SMALL);

        logFramePerf();
    }


    /** Debug-only per-frame cost log: fill submissions + frame time, every 2s. */
    private void logFramePerf() {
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
        double fillsPerSec = (fills - lastPerfFills) * 1000.0 / dt;
        com.aurora.client.AuroraClient.LOGGER.debug("[ui-perf] detail screen: {} fills submitted/sec ({} total)", (long) fillsPerSec, fills);
        lastPerfLogMs = now;
        lastPerfFills = fills;
    }

    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent _ev, boolean _doubleClicked) {
        if (windowMotion.isClosing()) return true;
        double mouseX = _ev.x(); double mouseY = _ev.y(); int button = _ev.button();
        if (sidebar.suggestions.click(mouseX, mouseY, button)) return true;
        // A canonical capture owner (Keybind or KeyList) owns the next
        // pointer event as a cancellation gesture. Consume it before
        // vanilla children or a different row can act, so one click can
        // never both cancel capture and activate an unrelated control.
        if (com.aurora.client.screen.setting.FeatureSetting.cancelActiveCapture()) return true;
        refreshLayout();
        int listX = rowsLayout.viewport().x - ROW_LEFT;
        FeatureSetting owner = FeatureSetting.getFocused();
        boolean settingScoped = com.aurora.client.ui.util.AuroraFontRenderer.enterWindowScope(this);
        try {
            if (owner instanceof com.aurora.client.screen.setting.EnumSetting<?>
                    || owner instanceof com.aurora.client.screen.setting.ColorSetting) {
                if (FeatureSetting.hostBand().contains(mouseX, mouseY) && button == InputConstants.MOUSE_BUTTON_LEFT) {
                    // A paired half is laid out by its pair, which hands the press to the open half.
                    FeatureSetting row = owner.row();
                    var box = rowsLayout.bounds(row);
                    if (box != null && row.mouseClicked(mouseX, mouseY, button, rowX(box), settingY(row, (int) box.y(layoutScroll())), rowWidth(box))) {
                        if (owner instanceof com.aurora.client.screen.setting.ColorSetting) activeDragSetting = row;
                        return true;
                    }
                }
                if (owner.dismissPopup()) return true;
            }
        } finally {
            if (settingScoped) com.aurora.client.ui.util.AuroraFontRenderer.exitWindowScope();
        }
        FeatureSetting.clearFocus();
        if (this.getFocused() instanceof SemanticActionControl) this.setFocused(null);
        // An armed Reset disarms on any click that is not its own (design
        // language §8.7) — before dispatch, so the button's own press below
        // is the only click that can arm or fire it.
        if (resetConfirm.isArmed() && !resetBtn.isMouseOver(mouseX, mouseY)) {
            resetConfirm.disarm();
            syncResetButton();
        }
        if (button == InputConstants.MOUSE_BUTTON_LEFT) {
            if (sidebar.pageDown(mouseX, mouseY) || sidebar.beginDrag(mouseX, mouseY)) return true;
            if (rowsLayout.maxScroll() - scroll.current() > 1 && SplitMenu.overPageArrow(pageArrowX(), bodyBottom(), mouseX, mouseY)) {
                scroll.wheel(-1, rowsLayout.viewport().height * .8, rowsLayout.maxScroll());
                return true;
            }
        }
        navigatedInPlace = false;
        if (super.mouseClicked(_ev, _doubleClicked)) {
            // Vanilla focuses the clicked row after its action ran, which would swallow the next typed letters.
            if (navigatedInPlace) sidebar.focusInstantSearch(this);
            return true;
        }
        
        if (compact() && mouseX >= listX + LIST_W - rowRight() && mouseX < listX + LIST_W + 2 && mouseY >= bodyTop() && mouseY < bodyBottom()) {
            double max = rowsLayout.maxScroll();
            if (button == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT && max > 0) {
                scroll.beginThumbDrag(Math.max(0, Math.min(scroll.thumbHeight(bodyBottom() - bodyTop(), max, 24), mouseY - scroll.thumbY(bodyTop(), bodyBottom() - bodyTop(), max, 24))));
                return true;
            }
        }
        var fixed = fixedLayout.hitTest(mouseX, mouseY, 0);
        if (fixed != null) {
            boolean rowScoped = com.aurora.client.ui.util.AuroraFontRenderer.enterWindowScope(this);
            try {
                if (fixedHeaderSetting.mouseClicked(mouseX, mouseY, button, settingX(listX), (int) fixed.top(), settingW())) return true;
            } finally {
                if (rowScoped) com.aurora.client.ui.util.AuroraFontRenderer.exitWindowScope();
            }
        }
        var box = rowsLayout.hitTest(mouseX, mouseY, layoutScroll());
        if (box != null && box.key() instanceof FeatureSetting s) {
            boolean rowScoped = com.aurora.client.ui.util.AuroraFontRenderer.enterWindowScope(this);
            boolean handled;
            try {
                handled = s.mouseClicked(mouseX, mouseY, button, rowX(box), settingY(s, (int) box.y(layoutScroll())), rowWidth(box));
            } finally {
                if (rowScoped) com.aurora.client.ui.util.AuroraFontRenderer.exitWindowScope();
            }
            if (handled) {
                activeDragSetting = s;
                var controls = s.controlsWithReset();
                if (!controls.isEmpty()) {
                    SemanticActionControl hit = null;
                    for (SemanticActionControl c : controls) {
                        if (c.isAvailable() && mouseX >= c.getX() && mouseX < c.getRight()
                                && mouseY >= c.getY() && mouseY < c.getBottom()) {
                            hit = c;
                            break;
                        }
                    }
                    this.setFocused(hit != null ? hit : controls.get(0));
                }
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseDragged(net.minecraft.client.input.MouseButtonEvent _ev, double dx, double dy) {
        if (windowMotion.isClosing()) return true;
        double mouseX = _ev.x(); double mouseY = _ev.y(); int button = _ev.button();
        if (sidebar.suggestions.drag(mouseY)) return true;
        if (sidebar.drag(mouseY)) return true;
        if (compact() && scroll.isDragging()) {
            refreshLayout();
            scroll.dragThumb(mouseY, bodyTop(), rowsLayout.viewport().height, rowsLayout.maxScroll(), 24, false);
            return true;
        }
        if (activeDragSetting != null
                && rowsLayout.bounds(activeDragSetting) != null
                && activeDragSetting.mouseDragged(mouseX, mouseY, button, dx, dy, 0, 0, rowWidth(rowsLayout.bounds(activeDragSetting)))) {
            return true;
        }
        return super.mouseDragged(_ev, dx, dy);
    }

    @Override
    public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent _ev) {
        double mouseX = _ev.x(); double mouseY = _ev.y(); int button = _ev.button();
        sidebar.suggestions.release();
        scroll.endThumbDrag();
        sidebar.endDrag();
        if (activeDragSetting != null) {
            activeDragSetting.mouseReleased(mouseX, mouseY, button);
            activeDragSetting = null;
        }
        return super.mouseReleased(_ev);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        FeatureSetting focused = FeatureSetting.getFocused();
        if (sidebar.suggestions.wheel(vertical)) return true;
        if (sidebar.scroll(mouseX, vertical)) return true;
        if (focused != null && focused.onScroll(vertical)) return true;

        refreshLayout();
        scroll.wheel(vertical, 30, rowsLayout.maxScroll());
        return true;
    }

    @Override
    public boolean keyReleased(net.minecraft.client.input.KeyEvent _kev) {
        // A keybind combo's modifier released alone binds that key (KeyCombo).
        if (FeatureSetting.routeKeyRelease(_kev)) return true;
        return super.keyReleased(_kev);
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent _kev) {
        if (windowMotion.isClosing()) return true;
        for (FeatureSetting setting : meta.settings)
            if (setting.resetKeyPressed(this.getFocused(), _kev)) return true;
        FeatureSetting focused = FeatureSetting.getFocused();
        if (focused != null && focused.onKeyPress(_kev)) return true;
        // C-3 roving interceptor — before super (the invokespecial seam): a
        // grouped hosted control (today: AccentSetting's peer grid on the
        // Theme screen) owns its group's arrows, moving focus silently.
        var before = this.getFocused();
        if (sidebar.navigate(this, _kev)) return true;
        if (SemanticControlGroup.rove(before, _kev, this::setFocused)) {
            revealKeyboardFocus(before);
            return true;
        }
        // Escape unwinds one layer at a time: an armed Reset disarms and
        // CONSUMES the press (design language §8.7); the next Escape closes
        // the screen as before. A focused setting above (popup, capture)
        // already consumed its own Escape in onKeyPress.
        if (_kev.key() == InputConstants.KEY_ESCAPE && resetConfirm.isArmed()) {
            resetConfirm.disarm();
            syncResetButton();
            return true;
        }
        boolean handled = super.keyPressed(_kev);
        if (com.aurora.client.ui.interaction.FocusReveal.navigation(_kev)) revealKeyboardFocus(before);
        return handled;
    }

    private void revealKeyboardFocus(net.minecraft.client.gui.components.events.GuiEventListener before) {
        com.aurora.client.ui.interaction.FocusReveal.afterNavigation(before, getFocused(), scroll,
                rowsLayout, layoutScroll());
    }

    @Override
    public boolean charTyped(net.minecraft.client.input.CharacterEvent _ev) {
        FeatureSetting focused = FeatureSetting.getFocused();
        if (focused != null && focused.onCharTyped(_ev)) return true;
        if (FeatureSetting.hasActiveCapture()) return true;
        if (sidebar.searching()) return super.charTyped(_ev);
        for (FeatureSetting s : meta.settings) if (s.isVisible() && s.resumeSearch(_ev)) {
            this.setFocused(null); // the setting's EditBox now owns typing, not the former action
            return true;
        }
        return super.charTyped(_ev);
    }

    @Override
    public void onClose() {
        AuroraConfig.save();
        windowMotion.beginClose(System.nanoTime(), AuroraConfig.get().reducedMotion, () -> {
            closeTransientState();
            InspectorPage.resetAllTransientState();
            if (this.minecraft != null) com.aurora.client.adapter.NativeUi.setScreen(this.minecraft, parent);
        });
    }

    void recordEdits() {
        var cfg = AuroraConfig.get();
        if (initialValues == null || !java.util.Objects.equals(openedProfile, cfg.activeProfile)) return;
        var values = meta.preferences().snapshot(cfg);
        if (java.util.Arrays.equals(initialValues, values)) return;
        com.aurora.client.config.FeaturePreferences.edited(cfg, meta.id);
        initialValues = values;
        com.aurora.client.config.profile.ProfileManager.getInstance().saveEdits();
    }

    /**
     * Minecraft may replace a screen without invoking its onClose() method.
     * The removed() hook is therefore the final capture-lifecycle boundary;
     * the guard keeps the ordinary Done/Escape path exactly-once.
     */
    @Override
    public void removed() {
        recordEdits();
        sidebar.rememberScroll(scroll.current());
        closeTransientState();
        super.removed();
    }

    private void closeTransientState() {
        if (transientStateClosed) return;
        transientStateClosed = true;
        // Drop the published host band with the rest of the transient state
        // (C-8) — nothing of this screen may keep influencing another host's
        // popup placement.
        FeatureSetting.clearHostBand();
        // Give settings a chance to clear transient state (e.g. a search
        // query) before the screen tears down. Retain compact measurements
        // because measureCompact() already keys on width, font style, and layout.
        for (FeatureSetting s : meta.settings) {
            s.pinHeader(false);
            s.onDetailScreenClose();
        }
        rowCache.retire();
    }

    private static boolean sameControlList(java.util.List<SemanticActionControl> a,
                                           java.util.List<SemanticActionControl> b) {
        if (a == b) return true;
        boolean aEmpty = a == null || a.isEmpty();
        boolean bEmpty = b == null || b.isEmpty();
        if (aEmpty && bEmpty) return true;
        if (aEmpty || bEmpty || a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (a.get(i) != b.get(i)) return false;
        }
        return true;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
