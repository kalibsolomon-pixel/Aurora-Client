package com.aurora.client.ui.util;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.health.MixinHealth;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.text.SdfTextSupport;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import org.joml.Matrix3x2fc;

/**
 * Runtime coordinator for Aurora's separate Menu size coordinate space (ADR 0011).
 *
 * <p>{@code ScreenMenuScaleMixin} enters this scope around a windowed Aurora screen's
 * {@code init}/{@code resize} and render passes, so every UI helper that snaps, rasterizes or keys
 * caches reads the resolved {@link #activeScale()} of the space it is drawing in. HUD, HUD editor,
 * title screen, world map, resource pack manager, toasts and vanilla screens never enter this scope
 * and continue reading Minecraft's {@code Window.getGuiScale()}.
 *
 * <p>Fail-soft (ADR 0004): if any screen or pointer scaling hook
 * failed to apply, {@link #appliesTo(Screen)} returns {@code false} and windows render at
 * {@code k = 1}, matching pre-ADR-0011 behaviour.
 */
public final class MenuScaleContext {
    private MenuScaleContext() {}

    public static final String SCREEN_MIXIN = "ScreenMenuScaleMixin";
    public static final String MOUSE_MIXIN = "MouseMenuScaleMixin";

    private static final int MAX_DEPTH = 16;
    private static final MenuScale.Space[] STACK = new MenuScale.Space[MAX_DEPTH];
    private static int depth = 0;

    /** True when all menu-scale hooks for this version applied cleanly. */
    public static boolean mixinsHealthy() {
        return !MixinHealth.failed(SCREEN_MIXIN) && !MixinHealth.failed(MOUSE_MIXIN)
                && !MixinHealth.failed("MenuMouseMixin");
    }

    /** True when {@code screen} is a windowed Aurora host that should use Menu size. */
    public static boolean appliesTo(Screen screen) {
        return screen instanceof ThemedScreen themed && themed.usesMenuScale() && mixinsHealthy();
    }

    /** True when the window's text is drawn as nearest-sampled bitmaps (rounds Menu size down to integers). */
    public static boolean isBitmapText() {
        AuroraConfig cfg = AuroraConfig.get();
        if (cfg.textRendererMode == null || cfg.textRendererMode == AuroraConfig.TextRendererMode.OFF) return true;
        if (cfg.activeFont == null || cfg.activeFont == AuroraConfig.FontType.SANSSERIF) return true;
        return !SdfTextSupport.enabled();
    }

    /** Resolves the current Menu size space for the live window (or an identity fallback). */
    public static MenuScale.Space resolveCurrent() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getWindow() == null) return MenuScale.identity(1920, 1080, 2);
        Window window = mc.getWindow();
        int fbW = Math.max(1, window.getWidth());
        int fbH = Math.max(1, window.getHeight());
        int guiScale = Math.max(1, window.getGuiScale());
        if (!mixinsHealthy()) return MenuScale.identity(fbW, fbH, guiScale);
        return MenuScale.resolve(fbW, fbH, guiScale, AuroraConfig.get().menuScale, isBitmapText());
    }

    /** Resolves the space for {@code screen}: Menu size if it opts in, otherwise identity GUI space. */
    public static MenuScale.Space spaceFor(Screen screen) {
        if (!appliesTo(screen)) {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.getWindow() == null) return MenuScale.identity(1920, 1080, 2);
            Window w = mc.getWindow();
            return MenuScale.identity(w.getWidth(), w.getHeight(), w.getGuiScale());
        }
        var space = resolveCurrent();
        // Give the standalone form room for larger type on Auto. Keep explicit Menu Size
        // settings, bitmap snapping and the shared fit-before-reflow limits intact.
        if (screen instanceof com.aurora.client.screen.WaypointEditScreen
                && AuroraConfig.get().menuScale == MenuScale.AUTO && space.menuScale() < 2f) {
            Window w = Minecraft.getInstance().getWindow();
            return MenuScale.resolve(w.getWidth(), w.getHeight(), w.getGuiScale(), 2f, isBitmapText());
        }
        if (!(screen instanceof ThemedScreen themed) || !themed.splitInspector()) return space;
        Window window = Minecraft.getInstance().getWindow();
        return SplitLayout.fit(space, window.getWidth(), window.getHeight(), isBitmapText());
    }

    /** Enters a menu-scaled pass on the render thread. Pair with {@link #exit()}. */
    public static void enter(MenuScale.Space space) {
        if (depth < MAX_DEPTH) {
            STACK[depth] = space;
        }
        depth++;
    }

    /** Exits one menu-scaled pass. Guarded against unbalanced exits. */
    public static void exit() {
        if (depth > 0) {
            depth--;
            if (depth < MAX_DEPTH) STACK[depth] = null;
        }
    }

    /** Frame boundary reset (called from {@code GlassSurface.beginFrame()}). */
    public static void beginFrame() {
        for (int i = 0; i < Math.min(depth, MAX_DEPTH); i++) STACK[i] = null;
        depth = 0;
    }

    public static boolean usesRoundedScissor(Matrix3x2fc pose) {
        return currentSpace() != null && pose.m01() == 0 && pose.m10() == 0 && pose.m00() > 0 && pose.m11() > 0;
    }

    /**
     * Minecraft floors the transformed origin and size separately. At a fractional menu scale
     * that can trim almost two GUI units off a trailing control. Round the two edges outwards
     * instead, including the opening animation, and submit the result in GUI space once.
     * @return the applied GUI-space bounds, or null when Minecraft owns the transformation
     */
    public static ScreenRectangle enableScissor(GuiGraphicsExtractor graphics, int x0, int y0, int x1, int y1) {
        var pose = graphics.pose();
        if (!usesRoundedScissor(pose)) {
            graphics.enableScissor(x0, y0, x1, y1);
            return null;
        }
        var clip = scissorBounds(pose, x0, y0, x1, y1);
        pose.pushMatrix();
        try {
            pose.identity();
            graphics.enableScissor(clip.left(), clip.top(), clip.right(), clip.bottom());
            return clip;
        } finally {
            pose.popMatrix();
        }
    }

    public static ScreenRectangle scissorBounds(Matrix3x2fc pose, int x0, int y0, int x1, int y1) {
        int left = (int) Math.floor(pose.m00() * x0 + pose.m20());
        int top = (int) Math.floor(pose.m11() * y0 + pose.m21());
        int right = (int) Math.ceil(pose.m00() * x1 + pose.m20());
        int bottom = (int) Math.ceil(pose.m11() * y1 + pose.m21());
        return new ScreenRectangle(left, top, x1 > x0 ? Math.max(0, right - left) : 0,
                y1 > y0 ? Math.max(0, bottom - top) : 0);
    }

    /** Active {@link MenuScale.Space} if inside a menu-scaled window pass, or {@code null}. */
    public static MenuScale.Space currentSpace() {
        if (depth <= 0) return null;
        int idx = Math.min(depth - 1, MAX_DEPTH - 1);
        return STACK[idx];
    }

    /**
     * Device pixels per logical unit of the coordinate space currently being drawn:
     * the resolved {@code menuScale} inside a windowed Aurora screen, or Minecraft's
     * {@code Window.getGuiScale()} everywhere else (HUD, title, world map, vanilla).
     */
    public static float activeScale() {
        MenuScale.Space space = currentSpace();
        if (space != null) return space.menuScale();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getWindow() == null) return 2f;
        return Math.max(1f, mc.getWindow().getGuiScale());
    }

    /** Integer cache key for {@link #activeScale()} in quarter-step units (e.g. 2.75 -> 11). */
    public static int activeScaleKey() {
        return MenuScale.scaleKey(activeScale());
    }

    /** Device pixels per logical unit rounded to a positive integer (for integer-only APIs). */
    public static int activeScaleInt() {
        return Math.max(1, Math.round(activeScale()));
    }

    /**
     * Re-runs layout on the currently open windowed Aurora screen after Menu size or Text size
     * changes, so the window resizes cleanly on release without touching Minecraft's framebuffer.
     */
    public static void applyToOpenScreen() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getWindow() == null) return;
        Screen open = NativeUi.screen(mc);
        if (appliesTo(open)) {
            open.resize(mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight());
        }
    }

    /** Diagnostics summary string for {@code DiagnosticsReport}. */
    public static String diagnosticsSummary() {
        if (!mixinsHealthy()) {
            return "Menu size fallback k=1 (mixin unavailable)";
        }
        MenuScale.Space space = resolveCurrent();
        String configured = MenuScale.formatConfigured(AuroraConfig.get().menuScale);
        return "Menu size " + configured + " (" + MenuScale.formatScale(space.menuScale())
                + ", k=" + String.format(java.util.Locale.ROOT, "%.3f", space.factor()) + ")";
    }
}
