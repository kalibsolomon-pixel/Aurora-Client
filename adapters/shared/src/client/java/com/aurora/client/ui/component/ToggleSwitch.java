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
 * iOS UISwitch — pill track + circular thumb, spring slide.
 *
 * <p>The track crossfades between the mode-aware neutral
 * ({@code SURFACE_VARIANT}) and the {@code ACCENT} token on the same curve
 * as the thumb position. The thumb is pure white (a structural neutral —
 * correct in both modes). All curves render through the high-res AA engine.
 *
 * <p><b>State-complete primitive (Design Language v3 Phase B pilot).</b>
 * The states OVERLAP — they are independent channels, not one enum, because
 * e.g. ON+hover or focused+disabled are real simultaneous states:
 * <ul>
 *   <li><b>hover</b> — symmetric 140 ms enter / 140 ms exit
 *       ({@link HoverAnim#symmetric}, the §8.3 canonical hover: no snap
 *       from rest, mid-flight reversal is continuous, wall-clock driven).
 *       One restrained channel: the track lerps 10% toward the mode's
 *       {@code ON_BACKGROUND} (lifts in dark mode, deepens in light) —
 *       "under the pointer" without competing with the ON/OFF fill.</li>
 *   <li><b>pressed</b> — a one-shot mechanical pulse on the ACCEPTED
 *       activation (fired from {@link #toggle()}): the thumb compresses to
 *       92% over 90 ms and recovers over 180 ms — track/thumb geometry
 *       responding, not a whole-control scale, and never a second toggle
 *       event. A disabled toggle is never toggled, so it never pulses.</li>
 *   <li><b>focused</b> — an opt-in visual (hosts with a keyboard path set
 *       {@link #focusedVisual}): the thumb grows by {@code FOCUS_GROW}
 *       around its center. No ring: the owner ruled (2026-11-12) that the
 *       switch wears its gradient alone, with no outline on the ON state;
 *       the OFF track keeps a hairline edge that fades out as it turns on.</li>
 *   <li><b>disabled</b> — clearly inert while still communicating the
 *       stored value: OFF rests on {@code SURFACE_INSET}, ON keeps a 35%
 *       accent residue over it, the thumb goes {@code ON_BACKGROUND_MUTED}.
 *       No hover/press feedback on any disabled channel.</li>
 * </ul>
 *
 * <p>Cache discipline: the toggle renders FULLY LIVE and does not
 * participate in the shape cache ({@link #shapeFingerprint()} is a constant
 * {@code 0}). A cached-settled-toggle design was piloted first and
 * rejected: its fingerprint could only flip on a settled-state change, so
 * the moment a hover EXIT began the cache re-rastered with the toggle
 * absent (the animator was mid-flight and the shape pass early-returned)
 * and the settle-back to the original fingerprint never refilled that hole
 * — the track vanished under the live thumb. Going fully live also deletes
 * the old design's full-frame row-cache re-raster on every on/off flip (a
 * state change invalidated the WHOLE screen's row layer for one 28×15
 * widget). Cost: ~35 AA fills per toggle per frame — a settings screen
 * carries 1–6 toggles (~200 fills), far under the ~2k imperceptibility
 * line (AGENTS.md §10), and the removed per-flip full-cache re-rasters
 * dwarf it on every screen with a list of booleans.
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

    /** Pack switch recipe: solid accent, cached domed thumb, square track, spring glide. */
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
        // OFF is a filled neutral track one step above the window's border family (UI polish
        // 2026-11-14): a sunken track with a hairline vanished into dark windows.
        int inactive=ThemeManager.color(ThemeToken.MATERIAL_BORDER_STRONG);
        int active=MaterialSurface.color(ThemeToken.ACCENT);
        // The ON fill is the flat accent (owner decision 2026-11-14, was the AccentGradient),
        // faded in from the OFF tone.
        int wash=MaterialSurface.color(ThemeToken.ON_BACKGROUND);
        int from=AuroraAnim.lerpArgb(inactive,active,t);
        int to=from;
        // Client adaptation: subtle hover wash distinguishes pointer state without a pulse.
        from=AuroraAnim.lerpArgb(from,wash,.08f*hover);
        to=AuroraAnim.lerpArgb(to,wash,.08f*hover);
        if(disabled) { from=AuroraAnim.lerpArgb(inactive,active,.35f*t); to=from; }
        boolean rounded = capsule || MaterialSurface.inspector();
        float r=rounded ? h/2 : AuroraTheme.RADIUS;
        if(previewMode) RenderUtil.drawRoundedRectGradientAA(g,x,y,w,h,r,from,to,true);
        else MaterialSurface.switchTrack(g,x,y,w,h,r,t,hover,disabled);
        // No outlines in either state (owner ruling 2026-11-12 for ON; the filled OFF track
        // reads on its own since 2026-11-14).
        // Keyboard focus is carried by scale (design rule 9), not a ring: the
        // thumb grows by FOCUS_GROW around its own center.
        float grow=focusedVisual && !disabled ? FOCUS_GROW : 0f;
        // Whole-pixel geometry (2026-11-17): a 2 px margin and an h-4 knob keep the resting knob
        // exactly centred; the former 2.5 px margin was snapped half a pixel off by the cached face.
        // Slight spring overshoot stays within 0.4 px of the track end so the knob never escapes the well.
        float knobT = Math.max(-0.04f, Math.min(1.04f, rawT));
        float d=h-2*KNOB_MARGIN+grow, tx=x+KNOB_MARGIN+(w-h)*knobT-grow/2f, ty=y+KNOB_MARGIN-grow/2f;
        int thumb=disabled ? MaterialSurface.color(ThemeToken.ON_BACKGROUND_MUTED) : MaterialSurface.KNOB_FACE;
        if (rounded && !disabled) {
            int off = AuroraAnim.lerpArgb(thumb, MaterialSurface.color(ThemeToken.MATERIAL_PANEL), .28f);
            thumb = AuroraAnim.lerpArgb(off, MaterialSurface.inspectorThumb(), t);
        }
        if(previewMode) RenderUtil.drawRoundedRectAA(g,tx,ty,d,d,AuroraTheme.RADIUS,thumb);
        else MaterialSurface.knob(g,tx,ty,d,rounded ? d/2 : AuroraTheme.RADIUS,thumb,disabled); // shared dome
    }

    /** §8.3 symmetric hover — 140 ms enter, 140 ms exit, continuous reversal. */
    private final HoverAnim hoverAnim = HoverAnim.symmetric(HOVER_MS);
    /** One-shot accepted-activation pulse start (-1 = idle), like Button's press stamp. */
    private long pressStartMs = -1L;
    /** Opt-in focus paint (hosts with a keyboard path); never set => zero new pixels. */
    private boolean focusedVisual = false;
    /** How much the thumb grows (GUI px) while the switch holds keyboard focus. */
    private static final float FOCUS_GROW = 2f;
    /** Gap between the track edge and the resting knob, in whole GUI px. */
    private static final int KNOB_MARGIN = 2;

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
        if(MaterialSurface.unified()) { renderUnified(g,x,y,w,h,mouseX,mouseY);return; }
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
