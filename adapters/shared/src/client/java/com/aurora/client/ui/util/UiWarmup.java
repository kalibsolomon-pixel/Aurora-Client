package com.aurora.client.ui.util;

import com.aurora.client.AuroraClient;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.health.MixinHealth;
import com.aurora.client.screen.AuroraScreen;
import com.aurora.client.screen.FeatureIcons;
import com.aurora.client.screen.FeatureRegistry;
import com.aurora.client.screen.IconCatalog;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.render.blur.BlurPanelRenderer;
import com.aurora.client.ui.text.NativeSdfText;
import com.aurora.client.ui.text.SdfTextSupport;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Spreads one-time menu initialization (GPU pipeline compilation, FreeType icon face,
 * common menu icons at the active split-menu scale, active SDF font ASCII cells,
 * compact 3-slice window bevel &amp; inset templates, and decoded preview textures) across
 * idle frames (preferring title and loading screens) after {@link ShaderLoad#settled()}.
 *
 * <p>Re-arms automatically when scale, theme generation, font metrics, or retired templates
 * change. Individual steps isolate failures rather than aborting the remaining warmup.
 * Once complete, {@link #tick()} is a handful of integer comparisons (0.000 ms in steady-state
 * gameplay and zero fills/glass overhead under {@code tools/overhead_check.py}).
 */
public final class UiWarmup {
    private UiWarmup() {}

    // Compact 8-char chunks fit inside SdfTextSupport's per-frame warmup budget,
    // and we never advance past a chunk until every glyph in it has been rasterized.
    private static final String[] ASCII_CHUNKS = {
            "ABCDEFGH", "IJKLMNOP", "QRSTUVWX", "YZabcdef",
            "ghijklmn", "opqrstuv", "wxyz0123", "456789 .",
            ",:;-_/()", "%+×·…!?@", "#&*'\"[]{}", "<>\\|=~^`",
            "$°—–’•→✓"
    };

    private static final String[] COMMON_ICON_NAMES = {
            "search", "close", "check", "expand_more", "expand_less", "settings",
            "tune", "keyboard", "palette", "map", "speed", "monitoring", "extension",
            "visibility", "visibility_off", "zoom_in", "mouse", "center_focus_strong", "keyboard_return",
            "filter_alt", "drag_indicator", "view_quilt", "reorder", "person", "add",
            "public", "warning", "folder_open", "location_on", "add_location_alt", "refresh",
            "arrow_back", "edit", "unfold_more", "unfold_less", "radio_button_unchecked",
            "crop_square", "draw", "content_copy", "delete", "lock", "folder", "archive",
            "sort", "invert_colors", "share", "undo", "redo"
    };

    private static final String[] SETTINGS_PAGE_ICONS = {
            "tune", "keyboard", "palette", "map", "speed", "monitoring", "extension"
    };

    private static final String[] PACK_GLYPHS = {
            "\uE2C7", "\uE5D8", "\uE5DB", "\uE5C4", "\uE145", "\uE5CD", "\uE5CC", "\uE1A1"
    };

    /** Pure-Java core classes safe to load and initialize off the render thread. */
    private static final String[] CORE_PRELOAD_CLASSES = {
            "com.aurora.client.config.FeaturePreferences",
            "com.aurora.client.config.AnimationPreset",
            "com.aurora.client.config.InfoHud",
            "com.aurora.client.theme.WindowBevel",
            "com.aurora.client.theme.MaterialLighting",
            "com.aurora.client.ui.util.SplitLayout",
            "com.aurora.client.ui.util.SettingRowLayout",
            "com.aurora.client.ui.util.WordWrap",
            "com.aurora.client.ui.util.TextFit",
            "com.aurora.client.ui.util.WindowMotion",
            "com.aurora.client.ui.util.ListMotion",
            "com.aurora.client.util.SmoothScroll",
            "com.aurora.client.util.HoverAnim",
            "com.aurora.client.ui.util.TimedTransition",
            "com.aurora.client.ui.util.DampedSpring",
            "com.aurora.client.ui.util.SwitchGeometry",
            "com.aurora.client.ui.util.ShapeRasterizer",
            "com.aurora.client.resourcepack.PackFolderTree",
            "com.aurora.client.ui.layout.ScreenLayout",
            "com.aurora.client.worldmap.WaypointForm",
            "com.aurora.client.worldmap.WaypointQuery"
    };

    /** Client/UI classes preloaded and bytecode-verified off the render thread without running static initializers. */
    private static final String[] UI_CLASS_PRELOADS = {
            "com.aurora.client.screen.SplitMenu",
            "com.aurora.client.screen.SplitMenu$Sidebar",
            "com.aurora.client.screen.SplitMenu$Row",
            "com.aurora.client.screen.FeatureDetailScreen",
            "com.aurora.client.screen.InspectorPage",
            "com.aurora.client.screen.InspectorPreview",
            "com.aurora.client.screen.InspectorHudPreview",
            "com.aurora.client.screen.AnimationPreview",
            "com.aurora.client.screen.StatusRow",
            "com.aurora.client.screen.ProfileManagerScreen",
            "com.aurora.client.screen.ManagerListScreen",
            "com.aurora.client.screen.WaypointManagerScreen",
            "com.aurora.client.screen.ResourcePackManagerScreen",
            "com.aurora.client.screen.HudEditorScreen",
            "com.aurora.client.screen.SearchSuggestions",
            "com.aurora.client.screen.setting.FeatureSetting",
            "com.aurora.client.screen.setting.BooleanSetting",
            "com.aurora.client.screen.setting.SliderSetting",
            "com.aurora.client.screen.setting.EnumSetting",
            "com.aurora.client.screen.setting.ColorSetting",
            "com.aurora.client.screen.setting.KeybindSetting",
            "com.aurora.client.screen.setting.PairSetting",
            "com.aurora.client.screen.setting.SegmentedSetting",
            "com.aurora.client.screen.setting.SectionHeaderSetting",
            "com.aurora.client.screen.setting.ButtonSetting",
            "com.aurora.client.screen.setting.ThemeSliderSetting",
            "com.aurora.client.screen.setting.ThemeOpacitySetting",
            "com.aurora.client.screen.setting.AuroraPreviewSetting",
            "com.aurora.client.screen.setting.PixelCanvasSetting",
            "com.aurora.client.screen.setting.ParticleConfigSetting",
            "com.aurora.client.screen.setting.SearchListSetting",
            "com.aurora.client.ui.component.MaterialSurface",
            "com.aurora.client.ui.component.MaterialTemplates",
            "com.aurora.client.ui.component.SegmentedControl",
            "com.aurora.client.ui.component.Button",
            "com.aurora.client.ui.component.ButtonWidget",
            "com.aurora.client.ui.component.ToggleSwitch",
            "com.aurora.client.ui.component.ScrollbarChrome",
            "com.aurora.client.ui.component.ColorSwatch",
            "com.aurora.client.ui.component.TooltipPresenter",
            "com.aurora.client.ui.component.IconAction",
            "com.aurora.client.ui.component.Toast",
            "com.aurora.client.ui.component.ListStateView",
            "com.aurora.client.ui.component.GlassEditBox",
            "com.aurora.client.ui.interaction.SemanticActionControl",
            "com.aurora.client.ui.interaction.SemanticControlHost",
            "com.aurora.client.ui.interaction.SemanticControlGroup",
            "com.aurora.client.ui.interaction.FocusReveal",
            "com.aurora.client.ui.util.UiLayerCache",
            "com.aurora.client.ui.util.MenuScaleContext",
            "com.aurora.client.ui.util.DragReorder",
            "com.aurora.client.util.ScrollFade",
            "com.aurora.client.ui.component.WindowPose",
            "com.aurora.client.resourcepack.PackIconLoader",
            "net.minecraft.client.gui.screens.packs.PackSelectionModel"
    };

    private record IconTask(String glyph, float em, boolean nativeScale) {}

    private static final int FINAL_STEP = 14;
    private static volatile boolean done;
    private static int step;
    private static int activeScaleKey = Integer.MIN_VALUE;
    private static int activeSplitW = -1;
    private static int activeSplitH = -1;
    private static boolean activeWideSidebar;
    private static int activeGuiScale = -1;
    private static long activeThemeGen = Long.MIN_VALUE;
    private static long activeMetricsKey = Long.MIN_VALUE;
    private static boolean templatesNeedRewarm;

    private static List<IconTask> iconQueue;
    private static int iconCursor;
    private static List<Style> sdfStyles;
    private static int sdfStyleIdx;
    private static int sdfChunkIdx;
    private static int sdfRetries;
    private static int pageCursor;
    private static boolean asyncStarted;
    private static boolean classPreloadStarted;
    private static boolean previewUploadsDone;
    private static int failedStepsMask;

    /** Called once at client startup to kick off pure-CPU background preloads (0 render-thread cost). */
    public static void startAsyncPreloads() {
        IconCatalog.preloadAsync();
        if (!classPreloadStarted) {
            classPreloadStarted = true;
            ClassLoader cl = UiWarmup.class.getClassLoader();
            Thread.ofVirtual().name("Aurora-ClassPreload").start(() -> {
                for (String name : CORE_PRELOAD_CLASSES) {
                    try { Class.forName(name, true, cl); } catch (Throwable ignored) {}
                }
                for (String name : UI_CLASS_PRELOADS) {
                    try {
                        // getDeclaredConstructors() forces JVM bytecode verification off the render thread without running <clinit>.
                        Class.forName(name, false, cl).getDeclaredConstructors();
                    } catch (Throwable ignored) {}
                }
            });
        }
        if (asyncStarted) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getResourceManager() == null) return;
        asyncStarted = true;
        MaterialIconRenderer.preloadFontAsync();
        com.aurora.client.screen.ResourcePackManagerScreen.seedDiskSnapshotAsync(mc.getResourcePackDirectory());
        // Preload only the default Zoom/Crosshair/Theme backdrop; Borealis (3.3 MB) loads lazily on menu open.
        AsyncPreviewTextures.preload(AsyncPreviewTextures.POLAR_OCEAN);
    }

    /** Called when idle gameplay retires cached material templates so they can re-warm cleanly on non-gameplay screens. */
    public static void onTemplatesRetired() {
        templatesNeedRewarm = true;
    }

    /** Called on resource reload ({@link ShaderLoad#markApplied()}): re-runs pipeline &amp; texture warmup. */
    public static void invalidate() {
        done = false;
        step = 0;
        activeScaleKey = Integer.MIN_VALUE;
        activeSplitW = -1;
        activeSplitH = -1;
        activeWideSidebar = false;
        activeGuiScale = -1;
        activeThemeGen = Long.MIN_VALUE;
        activeMetricsKey = Long.MIN_VALUE;
        templatesNeedRewarm = false;
        iconQueue = null;
        iconCursor = 0;
        sdfStyles = null;
        sdfStyleIdx = 0;
        sdfChunkIdx = 0;
        sdfRetries = 0;
        pageCursor = 0;
        previewUploadsDone = false;
        asyncStarted = false;
        failedStepsMask = 0;
    }

    /**
     * Returns true only when an Aurora menu/manager screen is actively open — never blocks warmup
     * on the title screen ({@code AuroraTitleScreen}) or loading screens where idle frames are free.
     */
    private static boolean isActiveMenuHost(Screen screen) {
        return screen instanceof com.aurora.client.screen.FeatureDetailScreen
                || screen instanceof com.aurora.client.screen.ManagerListScreen<?>
                || screen instanceof com.aurora.client.screen.ResourcePackManagerScreen
                || screen instanceof com.aurora.client.screen.HudEditorScreen
                || screen instanceof com.aurora.client.screen.WaypointEditScreen
                || screen instanceof com.aurora.client.screen.ProfileOptionsScreen
                || screen instanceof com.aurora.client.screen.IconPickerScreen
                || screen instanceof com.aurora.client.screen.ColorPickerScreen
                || screen instanceof com.aurora.client.screen.ScreenshotManagerScreen
                || screen instanceof com.aurora.client.screen.ResourcePackBrowserScreen;
    }

    /** Frame-boundary incremental warmup (called from {@code GlassSurface.beginFrame()}). */
    public static void tick() {
        if (!ShaderLoad.settled()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getWindow() == null || mc.font == null) return;
        Screen screen = com.aurora.client.adapter.NativeUi.screen(mc);
        // Never run warmup during live play (including multiplayer chat/inventory/chests).
        // When a world is loaded, allow steps only on pause or level-loading screens.
        if (mc.level != null && !(screen instanceof net.minecraft.client.gui.screens.PauseScreen
                || screen instanceof net.minecraft.client.gui.screens.LevelLoadingScreen)) {
            return;
        }
        if (isActiveMenuHost(screen)) return;

        // Track active configuration keys throughout warmup (inside compact scope so the open screen
        // never flips compactUi() and spuriously resets warmup), including split geometry and GUI scale.
        MenuScale.Space space = MenuScaleContext.splitMenuSpace();
        int curScaleKey = space.scaleKey();
        int curSplitW = space.auroraWidth();
        int curSplitH = space.auroraHeight();
        boolean curWideSidebar = (SplitLayout.resolve(curSplitW, curSplitH).sidebar() - 24) >= 160;
        int curGuiScale = Math.max(1, mc.getWindow().getGuiScale());
        long curThemeGen = ThemeManager.generation();
        long curMetricsKey;
        AuroraFontRenderer.enterWarmupCompactScope();
        try {
            curMetricsKey = AuroraFontRenderer.metricsKey();
        } finally {
            AuroraFontRenderer.exitWarmupCompactScope();
        }
        if (activeScaleKey == Integer.MIN_VALUE) {
            activeScaleKey = curScaleKey;
            activeSplitW = curSplitW;
            activeSplitH = curSplitH;
            activeWideSidebar = curWideSidebar;
            activeGuiScale = curGuiScale;
            activeThemeGen = curThemeGen;
            activeMetricsKey = curMetricsKey;
        } else {
            boolean scaleChanged = curScaleKey != activeScaleKey;
            boolean guiScaleChanged = curGuiScale != activeGuiScale;
            boolean geometryChanged = curSplitW != activeSplitW || curSplitH != activeSplitH;
            boolean sidebarIconSizeChanged = curWideSidebar != activeWideSidebar;
            boolean themeChanged = curThemeGen != activeThemeGen;
            boolean metricsChanged = curMetricsKey != activeMetricsKey;
            if (scaleChanged || guiScaleChanged || geometryChanged || themeChanged || metricsChanged) {
                activeScaleKey = curScaleKey;
                activeSplitW = curSplitW;
                activeSplitH = curSplitH;
                activeWideSidebar = curWideSidebar;
                activeGuiScale = curGuiScale;
                activeThemeGen = curThemeGen;
                activeMetricsKey = curMetricsKey;
                done = false;
                templatesNeedRewarm = false;
                int targetStep = FINAL_STEP;
                if (scaleChanged) {
                    iconQueue = null;
                    iconCursor = 0;
                    pageCursor = 0;
                    targetStep = Math.min(targetStep, 5);
                }
                if (guiScaleChanged || sidebarIconSizeChanged) {
                    iconQueue = null;
                    iconCursor = 0;
                    targetStep = Math.min(targetStep, 7);
                }
                if (metricsChanged) {
                    sdfStyles = null;
                    sdfStyleIdx = 0;
                    sdfChunkIdx = 0;
                    sdfRetries = 0;
                    pageCursor = 0;
                    targetStep = Math.min(targetStep, 8);
                }
                if (themeChanged) {
                    pageCursor = 0;
                    targetStep = Math.min(targetStep, 9);
                }
                if (geometryChanged) {
                    pageCursor = 0;
                    targetStep = Math.min(targetStep, 10);
                }
                if (step > targetStep) step = targetStep;
            }
        }

        if (done) {
            if (templatesNeedRewarm && mc.level == null) {
                templatesNeedRewarm = false;
                try {
                    MaterialSurface.warmInset();
                    MaterialSurface.warmSplitWindow();
                } catch (Throwable ignored) {}
            }
            return;
        }

        if (!asyncStarted) {
            startAsyncPreloads();
            return;
        }

        boolean inWorld = mc.level != null;
        int currentStep = step;
        try {
            switch (currentStep) {
                case 0 -> {
                    NativeShapeRenderer.warmPipeline();
                    step++;
                }
                case 1 -> {
                    NativeSdfText.warmPipeline();
                    step++;
                }
                case 2 -> {
                    BlurPanelRenderer.warmPipeline(0);
                    step++;
                }
                case 3 -> {
                    BlurPanelRenderer.warmPipeline(1);
                    step++;
                }
                case 4 -> {
                    BlurPanelRenderer.warmPipeline(2);
                    step++;
                }
                case 5 -> {
                    AuroraBrand.warmMenuMark();
                    step++;
                }
                case 6 -> {
                    MaterialIconRenderer.warmFace();
                    step++;
                }
                case 7 -> {
                    if (warmIconStep(mc, inWorld ? 6 : 20)) step++;
                }
                case 8 -> {
                    if (warmSdfStep(mc)) step++;
                }
                case 9 -> {
                    MaterialSurface.warmInset();
                    step++;
                }
                case 10 -> {
                    MaterialSurface.warmSplitWindow();
                    step++;
                }
                case 11 -> {
                    AuroraScreen.warmCatalog();
                    com.aurora.client.screen.ResourcePackManagerScreen.warmPackMetaCache(mc);
                    step++;
                }
                case 12 -> {
                    warmSidebarTextStep(mc, space);
                    step++;
                }
                case 13 -> {
                    if (warmInspectorPagesStep(mc, space, inWorld ? 1 : 3)) step++;
                }
                case 14 -> {
                    if (!previewUploadsDone) {
                        if (AsyncPreviewTextures.uploadOneReady()) return;
                        if (AsyncPreviewTextures.hasPendingWork()) return;
                        previewUploadsDone = true;
                    }
                    templatesNeedRewarm = false;
                    step++;
                    done = true;
                }
                default -> done = true;
            }
        } catch (Throwable t) {
            // Isolate per-step failures: log once per step and continue with remaining stages.
            int bit = 1 << Math.min(30, currentStep);
            if ((failedStepsMask & bit) == 0) {
                failedStepsMask |= bit;
                AuroraClient.LOGGER.debug("[UiWarmup] Step {} skipped: {}", currentStep, t.toString());
            }
            step = currentStep + 1;
            if (step > FINAL_STEP) {
                done = true;
            }
        }
    }

    private static void warmSidebarTextStep(Minecraft mc, MenuScale.Space space) {
        if (space == null || space.auroraWidth() <= 0 || space.auroraHeight() <= 0) return;
        SplitLayout split = SplitLayout.resolve(space.auroraWidth(), space.auroraHeight());
        AuroraFontRenderer.enterWarmupCompactScope();
        MaterialSurface.enterWarmupUnifiedScope();
        try {
            AuroraScreen.warmSidebarText(split, mc.font);
        } finally {
            MaterialSurface.exitWarmupUnifiedScope();
            AuroraFontRenderer.exitWarmupCompactScope();
        }
    }

    private static boolean warmInspectorPagesStep(Minecraft mc, MenuScale.Space space, int pagesPerFrame) {
        int total = AuroraScreen.warmupPageCount();
        if (pageCursor >= total) return true;
        if (space == null || space.auroraWidth() <= 0 || space.auroraHeight() <= 0) return true;
        SplitLayout split = SplitLayout.resolve(space.auroraWidth(), space.auroraHeight());
        int detailBodyWidth = AuroraScreen.detailBodyWidth(split);
        int previewHeight = split.previewHeight();
        AuroraFontRenderer.enterWarmupCompactScope();
        MaterialSurface.enterWarmupUnifiedScope();
        try {
            int doneThisFrame = 0;
            while (pageCursor < total && doneThisFrame < pagesPerFrame) {
                int idx = pageCursor++;
                try {
                    AuroraScreen.warmInspectorPage(idx, detailBodyWidth, previewHeight, mc.font);
                } catch (Throwable t) {
                    AuroraClient.LOGGER.debug("[UiWarmup] Inspector page {} skipped: {}", idx, t.toString());
                }
                doneThisFrame++;
            }
        } finally {
            MaterialSurface.exitWarmupUnifiedScope();
            AuroraFontRenderer.exitWarmupCompactScope();
        }
        return pageCursor >= total;
    }

    private static boolean warmIconStep(Minecraft mc, int maxPerFrame) {
        MenuScale.Space space = MenuScaleContext.splitMenuSpace();
        float splitScale = space.menuScale();
        float guiScale = Math.max(1f, mc.getWindow().getGuiScale());
        if (iconQueue == null) {
            SplitLayout layout = SplitLayout.resolve(space.auroraWidth(), space.auroraHeight());
            float rowIconEm = (layout.sidebar() - 24) >= 160 ? 18f : 16f;
            List<IconTask> tasks = new ArrayList<>(160);
            Set<String> featureGlyphs = new LinkedHashSet<>();
            for (var meta : FeatureRegistry.modules()) {
                String g = FeatureIcons.get(meta.id);
                if (g != null && !g.isEmpty()) featureGlyphs.add(g);
            }
            for (String g : featureGlyphs) {
                tasks.add(new IconTask(g, rowIconEm, false));
            }
            for (String name : SETTINGS_PAGE_ICONS) {
                String g = IconCatalog.glyph(name);
                if (!g.isEmpty()) {
                    tasks.add(new IconTask(g, rowIconEm, false));
                    tasks.add(new IconTask(g, 16f, false));
                }
            }
            Set<String> commonGlyphs = new LinkedHashSet<>();
            for (String name : COMMON_ICON_NAMES) {
                String g = IconCatalog.glyph(name);
                if (!g.isEmpty()) commonGlyphs.add(g);
            }
            for (String g : commonGlyphs) {
                tasks.add(new IconTask(g, 16f, false));
            }
            // Preview / hint / reset / segmented icons at exact em sizes.
            tasks.add(new IconTask("\uf053", 12f, false)); // FeatureSetting reset arrow
            for (String name : new String[]{"search", "close", "check", "expand_more", "expand_less",
                    "filter_alt", "tune", "visibility", "visibility_off", "zoom_in", "mouse",
                    "center_focus_strong", "keyboard_return", "add", "radio_button_unchecked",
                    "crop_square", "draw", "invert_colors", "add_location_alt", "sort", "public"}) {
                String g = IconCatalog.glyph(name);
                if (!g.isEmpty()) tasks.add(new IconTask(g, 12f, false));
            }
            for (String name : new String[]{"zoom_in", "visibility", "radio_button_unchecked"}) {
                String g = IconCatalog.glyph(name);
                if (!g.isEmpty()) tasks.add(new IconTask(g, 11f, false));
            }
            String addGlyph = IconCatalog.glyph("add");
            if (!addGlyph.isEmpty()) tasks.add(new IconTask(addGlyph, 15f, false));
            String checkGlyph = IconCatalog.glyph("check");
            if (!checkGlyph.isEmpty()) tasks.add(new IconTask(checkGlyph, 10f, false));
            // Profile manager card icons (26 em) and Pack Manager icons at native GUI scale.
            for (String name : new String[]{"settings", "add", "person", "public", "keyboard"}) {
                String g = IconCatalog.glyph(name);
                if (!g.isEmpty()) tasks.add(new IconTask(g, 26f, false));
            }
            // Pack Manager exact icon em sizes at native GUI scale (14: folder/back/pack, 12: add/chevron, 11: up/down/close, 10: crumb chevron).
            tasks.add(new IconTask("\uE2C7", 14f, true));
            tasks.add(new IconTask("\uE5C4", 14f, true));
            tasks.add(new IconTask("\uE1A1", 14f, true));
            tasks.add(new IconTask("\uE145", 12f, true));
            tasks.add(new IconTask("\uE5CC", 12f, true));
            tasks.add(new IconTask("\uE5CC", 10f, true));
            tasks.add(new IconTask("\uE5D8", 11f, true));
            tasks.add(new IconTask("\uE5DB", 11f, true));
            tasks.add(new IconTask("\uE5CD", 11f, true));
            for (String g : PACK_GLYPHS) {
                tasks.add(new IconTask(g, 16f, true));
            }
            iconQueue = tasks;
            iconCursor = 0;
        }
        int warmed = 0;
        while (iconCursor < iconQueue.size() && warmed < maxPerFrame) {
            IconTask t = iconQueue.get(iconCursor++);
            if (MaterialIconRenderer.warmIcon(t.glyph(), t.em(), t.nativeScale() ? guiScale : splitScale)) {
                warmed++;
            }
        }
        if (iconCursor >= iconQueue.size()) {
            MaterialIconRenderer.flushPendingUploads();
            return true;
        }
        return false;
    }

    private static boolean warmSdfStep(Minecraft mc) {
        if (!SdfTextSupport.available()) return true;
        // Skip speculative multi-font resolution if the fast provider-select path is unavailable,
        // so disabling perfDeferAuroraFonts or a mixin failure never stalls idle frames.
        if (!AuroraConfig.get().perfDeferAuroraFonts || MixinHealth.failed("FontSetDeferredMixin")) return true;
        if (sdfStyles == null) {
            sdfStyles = AuroraFontRenderer.distinctSdfWarmupStyles();
            sdfStyleIdx = 0;
            sdfChunkIdx = 0;
            sdfRetries = 0;
            if (sdfStyles.isEmpty()) return true;
            for (Style style : sdfStyles) {
                mc.font.width(Component.literal("A").withStyle(style));
            }
            return false;
        }
        int totalStyles = sdfStyles.size();
        if (sdfStyleIdx >= totalStyles) {
            AuroraFontRenderer.warmTextMetrics(mc.font, sdfStyles);
            return true;
        }
        // Advance chunks within SdfTextSupport's per-frame 2 ms warmup budget; styles sharing an already-warmed
        // physical TTF face (heading/caption/bodyNormal) populate their FontSet glyph cache in one frame.
        int chunksThisFrame = 0;
        boolean prev = SdfTextSupport.beginGui();
        try {
            while (sdfStyleIdx < totalStyles && chunksThisFrame < ASCII_CHUNKS.length) {
                Style style = sdfStyles.get(sdfStyleIdx);
                String chunk = ASCII_CHUNKS[sdfChunkIdx];
                mc.font.prepareText(Component.literal(chunk).withStyle(style).getVisualOrderText(),
                        0, 0, 0xFFFFFFFF, false, false, 0);
                chunksThisFrame++;
                if (SdfTextSupport.deferredTextCache()) {
                    if (++sdfRetries < 4) break;
                    sdfRetries = 0;
                } else {
                    sdfRetries = 0;
                }
                sdfChunkIdx++;
                if (sdfChunkIdx >= ASCII_CHUNKS.length) {
                    sdfChunkIdx = 0;
                    sdfStyleIdx++;
                }
            }
        } finally {
            SdfTextSupport.endGui(prev);
        }
        if (sdfStyleIdx >= totalStyles) {
            AuroraFontRenderer.warmTextMetrics(mc.font, sdfStyles);
            return true;
        }
        return false;
    }
}
