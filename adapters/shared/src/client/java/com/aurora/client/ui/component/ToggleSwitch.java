package com.aurora.client.ui.component;

import com.mojang.blaze3d.platform.InputConstants;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.util.Animation;
import com.aurora.client.ui.util.DampedSpring;
import com.aurora.client.ui.util.Motion;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.ui.util.CubicBezier;
import com.aurora.client.ui.util.TimedTransition;
import com.aurora.client.util.AuroraAnim;
import com.aurora.client.util.HoverAnim;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * A live switch. Aurora menus and explicitly themed native controls share the
 * same device-pixel capsule and spring. Only the neutral masks are cached, so
 * moving the thumb never invalidates its parent or leaves stale pixels.
 * The fallback painter has separate hover, press, focus and disabled channels.
 */
public class ToggleSwitch extends Widget {

    /** Canonical §8.3 hover duration (enter and exit). */
    private static final long HOVER_MS = 140L;
    /** Press-pulse timings: ~90 ms compression, ~180 ms recovery (§9 press baseline). */
    private static final long PRESS_DOWN_MS = 90L;
    private static final long PRESS_TOTAL_MS = PRESS_DOWN_MS + 180L;
    /** Peak thumb compression at the pulse's deepest point. */
    static final float PRESS_COMPRESSION = 0.08f;
    /** Peak hover wash: fraction of the lerp toward ON_BACKGROUND. */
    private static final float HOVER_WASH = 0.10f;
    /** Accent residue kept on a disabled ON track (value legibility while inert). */
    private static final float DISABLED_ON_RESIDUE = 0.35f;

    private final BooleanSupplier getter;
    private final Consumer<Boolean> setter;
    private boolean disabled = false;
    /**
     * Non-interactive visual representation (the theme-preview mock): the
     * hover channel is gated off so a pointer crossing a decorative toggle
     * never reads as interactivity. Default false — every production
     * Boolean-setting toggle is interactive.
     */
    private boolean previewMode = false;

    private Animation slideAnim;
    private final DampedSpring pilotSlide = new DampedSpring(Motion.SPRING_TOGGLE, 0f);
    private final TimedTransition pilotHover = new TimedTransition(Motion.MICRO_MS, CubicBezier.EASE);
    private boolean pilotPrimed;

    /** Explicit opt-in for native controls outside an Aurora menu. */
    private boolean capsule;

    public ToggleSwitch capsule() {
        capsule = true;
        return this;
    }

    private void renderUnified(GuiGraphicsExtractor g,float x,float y,float w,float h,int mx,int my) {
        long now=System.nanoTime(); boolean on=getter.getAsBoolean();
        boolean reduced = AuroraConfig.get().reducedMotion;
        if(!pilotPrimed) { pilotSlide.snap(on ? 1f : 0f); pilotSlide.update(on ? 1f : 0f, now, true); pilotHover.snap(0, now); pilotPrimed=true; }
        float rawT = pilotSlide.update(on ? 1f : 0f, now, reduced);
        float t = Math.max(0f, Math.min(1f, rawT));
        float hover = pilotHover.update(!disabled && !previewMode && inBounds(mx,my,x,y,w,h) ? 1 : 0, now, reduced);
        MaterialSurface.switchTrack(g, x, y, w, h, t, hover, disabled, focusedVisual);
    }

    /** §8.3 symmetric hover — 140 ms enter, 140 ms exit, continuous reversal. */
    private final HoverAnim hoverAnim = HoverAnim.symmetric(HOVER_MS);
    /** One-shot accepted-activation pulse start (-1 = idle), like Button's press stamp. */
    private long pressStartMs = -1L;
    /** Opt-in focus paint (hosts with a keyboard path); never set => zero new pixels. */
    private boolean focusedVisual = false;
    /** How much the thumb grows (GUI px) while the switch holds keyboard focus. */
    private static final float FOCUS_GROW = 2f;

    public ToggleSwitch(BooleanSupplier getter, Consumer<Boolean> setter) {
        this.getter = getter;
        this.setter = setter;
    }

    public ToggleSwitch disabled(boolean d) {
        this.disabled = d;
        return this;
    }

    /**
     * Opts this toggle into painting the keyboard-focus hairline (the
     * provisional Phase B treatment). Purely visual — the host owns the
     * focus lifecycle; unset hosts (the theme-preview mock) render exactly
     * as before.
     */
    public ToggleSwitch focusedVisual(boolean focused) {
        this.focusedVisual = focused;
        return this;
    }

    /**
     * Marks this instance as a non-interactive visual representation (the
     * theme-preview mock): no hover response. The ON/OFF look, disabled
     * treatment, and slide animation still render — a preview shows the
     * control, it just never claims the pointer.
     */
    public ToggleSwitch previewMode() {
        this.previewMode = true;
        return this;
    }

    /** Whether this instance is a non-interactive preview (see {@link #previewMode()}). */
    public boolean isPreviewMode() {
        return previewMode;
    }

    @Override
    public int shapeFingerprint() {
        // Fully live — no cacheable shape layer (see the class javadoc's
        // cache-discipline note for why this is deliberate).
        return 0;
    }

    @Override
    public void renderShapes(GuiGraphicsExtractor g, float x, float y, float w, float h) {
        // Fully live — everything renders in renderOverlay every frame.
    }

    @Override
    public void renderOverlay(GuiGraphicsExtractor g, float x, float y, float w, float h, int mouseX, int mouseY) {
        if(capsule || MaterialSurface.unified()) { renderUnified(g,x,y,w,h,mouseX,mouseY);return; }
        boolean on = getter.getAsBoolean();
        float t = advance(on); // advances once per frame; wall-clock real-dt
        boolean hovered = !previewMode && !disabled && inBounds(mouseX, mouseY, x, y, w, h);
        float hoverT = hoverAnim.update(hovered);

        // Track (fill carries the ON/OFF state, the hover wash, and the
        // disabled treatment) + hairline outline.
        drawTrack(g, x, y, w, h, t, hoverT);

        // Thumb: position rides the slide, diameter rides the press pulse,
        // color carries the disabled treatment.
        float pulse = pressCompression(System.currentTimeMillis() - pressStartMs);
        // Keyboard focus is carried by scale, not a ring (owner ruling 2026-11-12).
        float grow = focusedVisual && !disabled ? FOCUS_GROW : 0f;
        float thumbD = (h - 5f) * (1f - pulse) + grow;   // 2.5 px inset per side (10 px on a 15 px track)
        float minX = x + 2.5f;
        float maxX = x + w - (h - 5f) - 2.5f;
        float knobX = minX + (maxX - minX) * t - grow / 2f;
        float knobY = y + (h - thumbD) / 2f;
        int thumbCol = disabled
                ? ThemeManager.color(ThemeToken.ON_BACKGROUND_MUTED)
                : 0xFFFFFFFF;
        RenderUtil.drawRoundedRectAA(g, knobX, knobY, thumbD, thumbD,
                AuroraTheme.RADIUS, thumbCol);


    }

    /**
     * The track fill for state {@code t} (0 = OFF, 1 = ON) with the hover
     * wash {@code hoverT} applied. Disabled replaces the interactive colors:
     * OFF rests on the inset surface, ON keeps an accent residue over it.
     */
    private void drawTrack(GuiGraphicsExtractor g, float x, float y, float w, float h, float t, float hoverT) {
        int base, baseTo;
        if (disabled) {
            base = AuroraAnim.lerpArgb(
                    ThemeManager.color(ThemeToken.SURFACE_INSET),
                    ThemeManager.color(ThemeToken.ACCENT), DISABLED_ON_RESIDUE * t);
            baseTo = base;
        } else {
            // ON is the flat accent (2026-11-14).
            int activeCol = ThemeManager.color(ThemeToken.ACCENT);
            int inactiveCol = ThemeManager.color(ThemeToken.SURFACE_VARIANT);
            base = AuroraAnim.lerpArgb(inactiveCol, activeCol, t);
            baseTo = base;
        }
        // One restrained hover channel: toward the mode's primary foreground
        // (lifts the track in dark mode, deepens it in light) — reads as
        // "under the pointer" without competing with the ON/OFF state.
        int washTarget = ThemeManager.color(ThemeToken.ON_BACKGROUND);
        int pill = AuroraAnim.lerpArgb(base, washTarget, HOVER_WASH * hoverT);
        int pillTo = AuroraAnim.lerpArgb(baseTo, washTarget, HOVER_WASH * hoverT);

        float radius = AuroraTheme.RADIUS;

        RenderUtil.drawRoundedRectGradientAA(g, x, y, w, h, radius, pill, pillTo, true);
        // Hairline edge on the OFF track only: it fades out as the switch turns
        // on, so the ON gradient stands alone (owner ruling 2026-11-12).
        int edge = ThemeManager.color(ThemeToken.BORDER);
        if (t < 1f) RenderUtil.drawRoundedOutlineAA(g, x, y, w, h, radius, 1.0f,
                ThemeManager.withAlpha(edge, Math.round((edge >>> 24) * (1f - t))));
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (disabled || button != com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT || !inBounds(mx, my, x, y, w, h)) return false;
        toggle();
        return true;
    }

    /** Flip the switch (setter + press pulse + slide animation). Hosts with a broader hit-test call this directly. */
    public void toggle() {
        setter.accept(!getter.getAsBoolean());
        pressStartMs = System.currentTimeMillis(); // accepted-activation pulse — feedback, not a second event
    }

    /**
     * Thumb compression fraction for a press pulse {@code elapsedMs} ago:
     * 0 → {@link #PRESS_COMPRESSION} over 90 ms (ease-out), back to 0 over
     * 180 ms (ease-in-out, no overshoot). One-shot — resolves on its own,
     * so hosts without a release event still get a complete gesture.
     * Package-private static for unit tests.
     */
    static float pressCompression(long elapsedMs) {
        if (elapsedMs < 0 || elapsedMs >= PRESS_TOTAL_MS) return 0f;
        if (elapsedMs < PRESS_DOWN_MS) {
            return PRESS_COMPRESSION * AuroraAnim.easeOutCubic(elapsedMs / (float) PRESS_DOWN_MS);
        }
        float back = (elapsedMs - PRESS_DOWN_MS) / (float) (PRESS_TOTAL_MS - PRESS_DOWN_MS);
        return PRESS_COMPRESSION * (1f - AuroraAnim.easeInOutCubic(back));
    }

    /** Wall-clock stamp of the previous advance() call; drives real-dt animation. */
    private long lastAdvanceNs = 0L;

    private float advance(boolean on) {
        if (slideAnim == null) {
            slideAnim = new Animation(on ? 1f : 0f, 12.0f);
            slideAnim.setCurrentValue(on ? 1f : 0f);
        }
        // Real per-frame delta, not a hardcoded 60fps assumption — the old
        // 0.016f constant made the slide run ~2x fast at 120fps and ~2x slow
        // at 30. Animation.update clamps the step internally, so a hitch or
        // an idle gap cannot produce a jump.
        long nowNs = System.nanoTime();
        float dt = lastAdvanceNs == 0L ? 0.016f : (nowNs - lastAdvanceNs) / 1_000_000_000f;
        lastAdvanceNs = nowNs;
        slideAnim.setTargetValue(on ? 1f : 0f);
        slideAnim.update(dt);
        return slideAnim.getCurrentValue();
    }
}
