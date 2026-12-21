package com.aurora.client.ui.component;

import com.mojang.blaze3d.platform.InputConstants;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.interaction.MinecraftSemanticFeedback;
import com.aurora.client.ui.interaction.SemanticAction;
import com.aurora.client.ui.interaction.SemanticActionControl;
import com.aurora.client.ui.interaction.SemanticControlGroup;
import com.aurora.client.ui.interaction.SemanticSound;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.DampedSpring;
import com.aurora.client.ui.util.Motion;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.ui.util.SplitLayout;
import com.aurora.client.ui.util.TimedTransition;
import com.aurora.client.ui.util.CubicBezier;
import com.aurora.client.util.AuroraAnim;
import com.aurora.client.util.HoverAnim;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.Arrays;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/**
 * Segmented control — an iOS-style split track where the selected segment is
 * filled with the accent.
 *
 * <p>The track renders in the cacheable shape layer; the selected/hover
 * segment fills and labels render live. The selected fill is {@code ACCENT};
 * text uses {@code ON_ACCENT} (selected) and {@code ON_BACKGROUND_SECONDARY}
 * / {@code ON_BACKGROUND} (hover). The track has square corners. Labels are centered and non-shadowed.
 *
 * <p>Phase C-5 (2026-09-20): the canonical peer-selection contract — the
 * AccentSetting family. Hover is pointer-only {@code HoverAnim.symmetric(140)}
 * per segment and is NEVER gated on selection (the baseline suppressed hover
 * on the selected segment — the exact conflation Phase B banned); the
 * transient channel is a translucent ON_BACKGROUND wash that composes over
 * stained/neutral glass AND flat fills alike (the module-card idiom), so
 * {@code selected+hover} is representable everywhere. Focus is the
 * Button-family 1 px accent hairline, independent of both. One
 * {@link SemanticActionControl} per segment materializes on the first host
 * ask ({@link #interactionControls(String)}), attached to a component-owned
 * horizontal {@link SemanticControlGroup} — the C-3 roving ring travels with
 * the controls to every host. Arrows move focus silently; Enter/Space/click
 * select through the action, which plays exactly one ACTIVATION on a genuine
 * change and treats the already-selected peer as a silent consumed no-op.
 */
public class SegmentedControl extends Widget {

    private static final float SEG_GAP = 2f;
    /** §8.3 canonical hover duration — every segment (C-5). */
    private static final long HOVER_MS = 140L;

    private final String[] options;
    private final net.minecraft.util.FormattedCharSequence[] fittedLabels;
    private final int[] fittedWidths, fittedBudgets;
    private long fittedStyle = Long.MIN_VALUE;
    private static final int CHECK_EM = 10, CHECK_GAP = 4;
    private static final String CHECK = com.aurora.client.screen.IconCatalog.glyph("check");
    private final IntSupplier selectedIndex;
    private final IntConsumer onSelect;
    /**
     * Toggle mode (2026-11-12, the Text section's Italic/Underline row): each
     * segment is its own on/off switch, so any number can be selected and a
     * click always flips the clicked one. Null for the usual pick-one track.
     */
    private final java.util.function.IntPredicate toggledOn;

    private boolean disabled = false;
    private float trackH = 20f;
    /** Labels drawn as written, exempt from the Text section's Case option (see {@link AuroraFontRenderer#verbatim}). */
    private boolean verbatimLabels = false;

    /** Canonical hover animators — pointer-only, one per segment, long-lived (C-5). */
    private final HoverAnim[] segmentHovers;
    private final TimedTransition[] pilotHovers;
    /** Sliding selected-pill springs in pick-one mode (relative to track X so scrolling never lags). */
    private final DampedSpring pillRelX = new DampedSpring(Motion.SPRING_SEGMENT, 0f);
    private final DampedSpring pillW = new DampedSpring(Motion.SPRING_SEGMENT, 0f);
    private boolean pillPrimed;
    private float lastTrackW = -1f;

    /** C-5: one semantic control per segment — materialized only when a host asks. */
    private SemanticActionControl[] segmentControls;
    /** Cached list view of {@link #segmentControls} (the host sweeps it per frame). */
    private java.util.List<SemanticActionControl> segmentControlList;
    /**
     * C-5 roving ring: horizontal, attach order = visual order. Declared here
     * so it travels with {@link #interactionControls(String)} to whichever
     * host materializes them — hosts need only the existing C-3 rove seam.
     */
    private final SemanticControlGroup segmentGroup = SemanticControlGroup.horizontal();

    /**
     * Glass pilot (Theme screen only): each segment becomes its own RAISED
     * glass panel — neutral tint (WINDOW_FILL) for unselected, accent-stained
     * tint ({@link ThemeManager#stainedTint()}) for selected. Selection reads
     * through tint alone; both states share the raised orientation (the
     * hierarchy rule: controls float above the recessed window). The flat
     * track base is suppressed from the cached shape layer while this is on;
     * whenever the glass renderer declines (screenshot suppression, failure)
     * the overlay redraws the full flat track + fills as the fallback.
     */
    private boolean glassEnabled = false;

    public SegmentedControl(String[] options, IntSupplier selectedIndex, IntConsumer onSelect) {
        this(options, selectedIndex, onSelect, null);
    }

    /** A row of independent toggles: {@code on} reads segment {@code i}, {@code toggle} flips it. */
    public static SegmentedControl toggles(String[] options, java.util.function.IntPredicate on, IntConsumer toggle) {
        return new SegmentedControl(options, () -> -1, toggle, on);
    }

    private SegmentedControl(String[] options, IntSupplier selectedIndex, IntConsumer onSelect,
                             java.util.function.IntPredicate toggledOn) {
        this.options = options;
        this.fittedLabels = new net.minecraft.util.FormattedCharSequence[options.length];
        this.fittedWidths = new int[options.length];
        this.fittedBudgets = new int[options.length];
        Arrays.fill(fittedBudgets,-1);
        this.selectedIndex = selectedIndex;
        this.onSelect = onSelect;
        this.toggledOn = toggledOn;
        this.segmentHovers = new HoverAnim[options.length];
        this.pilotHovers=new TimedTransition[options.length];
        for (int i = 0; i < options.length; i++) {
            this.segmentHovers[i] = HoverAnim.symmetric(HOVER_MS);
            this.pilotHovers[i] = new TimedTransition(Motion.MICRO_MS, CubicBezier.EASE, 0);
        }
    }

    public SegmentedControl verbatimLabels(boolean v) {
        this.verbatimLabels = v;
        return this;
    }

    public SegmentedControl trackHeight(float h) {
        this.trackH = h;
        return this;
    }

    /**
     * Glass-pass bookkeeping (the {@code Button} scheme, §6 convention 6):
     * the frame in which {@link #renderGlassPass} painted the segments
     * pre-dim, and whether every one of them drew. In that frame
     * {@link #renderOverlay} paints labels only (or the complete flat track
     * if any segment declined); otherwise it paints the surfaces in place —
     * the legacy order, pixel-identical.
     */
    private long glassPassFrame = -1L;
    private boolean passDrewSegments = false;

    public SegmentedControl disabled(boolean d) {
        this.disabled = d;
        return this;
    }

    /** Glass pilot — see {@link #glassEnabled}. */
    public SegmentedControl glassEnabled(boolean g) {
        this.glassEnabled = g;
        return this;
    }

    @Override
    public void renderShapes(GuiGraphicsExtractor g, float x, float y, float w, float h) {
        if (MaterialSurface.unified() || glassEnabled) return; // segments are live glass; track base suppressed
        float radius = accentSegments() ? trackH / 2f : Math.min(trackH / 2f, AuroraTheme.RADIUS_SMALL);
        RenderUtil.drawRoundedRectAA(g, x, y, w, trackH, radius,
                MaterialSurface.color(ThemeToken.SURFACE_VARIANT));
    }

    /**
     * Pre-dim surface (the split's surface half): every segment's raised
     * glass, tint carrying the selection state. The selection index is read
     * here so the tint can never disagree with the label pass.
     */
    @Override
    public void renderGlassPass(GuiGraphicsExtractor g, float x, float y, float w, float h) {
        glassPassFrame = GlassSurface.frame();
        passDrewSegments = false;
        if (MaterialSurface.unified() || !glassEnabled) return;
        float radius = accentSegments() ? trackH / 2f : Math.min(trackH / 2f, AuroraTheme.RADIUS_SMALL);
        passDrewSegments = true;
        for (int i = 0; i < options.length; i++) {
            int sx = segStart(i, x, w);
            int sw = segWidth(i, x, w);
            if (!GlassSurface.control(g, sx, y, sw, trackH, radius, isSelected(i))) {
                passDrewSegments = false;
                break;
            }
        }
    }

    @Override
    public void renderOverlay(GuiGraphicsExtractor g, float x, float y, float w, float h, int mouseX, int mouseY) {
        Font tr = Minecraft.getInstance().font;
        if (tr == null) return;

        float radius = accentSegments() ? trackH / 2f : Math.min(trackH / 2f, AuroraTheme.RADIUS_SMALL);

        // Glass pilot path: every segment is a live raised-glass panel with
        // the tint carrying the selection state. Hover feedback stays in the
        // LABEL color only — a flat hover fill would occlude the glass. On
        // decline, fall back to the complete flat look (track base + fills).
        // If the screen ran this control's glass pass this frame the
        // surfaces are already on screen UNDER the dim and only the combined
        // result matters here; otherwise (legacy frame order) they are
        // painted in place now through the shared GlassSurface helper
        // (identical calls).
        boolean glassOk = false;
        if (!MaterialSurface.unified() && glassEnabled) {
            if (glassPassFrame == GlassSurface.frame()) {
                glassOk = passDrewSegments;
            } else {
                glassOk = true;
                for (int i = 0; i < options.length; i++) {
                    int sx = segStart(i, x, w);
                    int sw = segWidth(i, x, w);
                    boolean isSelected = isSelected(i);
                    if (!GlassSurface.control(g, sx, y, sw, trackH, radius, isSelected)) {
                        glassOk = false;
                        break;
                    }
                }
            }
            if (!glassOk) {
                // Flat fallback: track base first (it was suppressed from the
                // cached layer), then the flat segment fills.
                RenderUtil.drawRoundedRectAA(g, x, y, w, trackH, radius,
                        MaterialSurface.color(ThemeToken.SURFACE_VARIANT));
            }
        }

        if (glyphs != null) measureShapeSegments(tr, Math.round(w));

        // Pick-one segments share one inset well with a spring-gliding selected pill.
        // Independent toggles remain separate raised chips.
        long now = System.nanoTime();
        boolean reduced = AuroraConfig.get().reducedMotion;
        int unifiedSelIdx = -1;
        float unifiedSelHover = 0f;
        if(MaterialSurface.unified() && toggledOn==null) {
            MaterialSurface.inset(g,x,y,w,trackH,radius,disabled);
            int selIdx = selectedIndex.getAsInt();
            if (selIdx >= 0 && selIdx < options.length) {
                unifiedSelIdx = selIdx;
                float targetRelX = segStart(selIdx, x, w) - x + 1f;
                float targetW = segWidth(selIdx, x, w) - 2f;
                if (!pillPrimed || reduced || Math.abs(w - lastTrackW) > 0.5f) {
                    pillPrimed = true;
                    lastTrackW = w;
                    pillRelX.snap(targetRelX);
                    pillW.snap(targetW);
                    pillRelX.update(targetRelX, now, true);
                    pillW.update(targetW, now, true);
                } else {
                    pillRelX.update(targetRelX, now, false);
                    pillW.update(targetW, now, false);
                }
                int selSx = segStart(selIdx, x, w);
                int selSw = segWidth(selIdx, x, w);
                unifiedSelHover = pilotHovers[selIdx].update(
                        !disabled && inBounds(mouseX, mouseY, selSx, y, selSw, trackH) ? 1 : 0, now, reduced);
                float animW = Math.max(2f, pillW.value());
                float px = x + Math.max(1f, Math.min(w - animW - 1f, pillRelX.value()));
                // Aurora Launcher's tab strip (2026-12-11): the selected cell is a neutral raised
                // face in the well, with primary text; no accent wash or edge, so the window keeps
                // one accent selection (the sidebar) and pick-one groups read as quiet controls.
                // Keep the cached template keyed to the settled targetW so width transitions never
                // bake/upload a fresh MaterialTemplates texture per frame.
                float pillRadius = Math.max(0, radius - 1);
                float pw = Math.max(2f, targetW);
                boolean accent = accentSegments() && !disabled;
                boolean scaling = (!accent || proportional) && Math.abs(animW - pw) > 0.5f;
                if (scaling) {
                    g.pose().pushMatrix();
                    g.pose().translate(px, y + 1);
                    g.pose().scale(animW / pw, 1f);
                }
                float pillX = scaling ? 0 : px, pillY = scaling ? 0 : y + 1;
                if (accent) {
                    MaterialSurface.cached(g, pillX, pillY, pw, trackH - 2, pillRadius,
                            MaterialSurface.color(ThemeToken.ACCENT), 0, 0, false);
                } else {
                    MaterialSurface.control(g, pillX, pillY, pw, trackH - 2,
                            pillRadius, false, disabled, false, unifiedSelHover, 0);
                }
                if (scaling) g.pose().popMatrix();
            }
        }

        for (int i = 0; i < options.length; i++) {
            int sx = segStart(i, x, w);
            int sw = segWidth(i, x, w);
            boolean isSelected = isSelected(i);

            // Canonical hover (C-5): POINTER-only, symmetric 140 ms, never
            // gated on selection — the selected segment stays hoverable (the
            // baseline suppressed it, the Phase-C conflation). The transient
            // channel is a translucent ON_BACKGROUND wash that composes over
            // stained/neutral glass and flat fills alike — never a second
            // selection read.
            float hoverT = segmentHovers[i].update(
                    !disabled && inBounds(mouseX, mouseY, sx, y, sw, trackH));
            if (MaterialSurface.unified()) {
                hoverT = (i == unifiedSelIdx)
                        ? unifiedSelHover
                        : pilotHovers[i].update(!disabled && inBounds(mouseX, mouseY, sx, y, sw, trackH) ? 1 : 0, now, reduced);
            }

            // Semantic sync (the EnumSetting discipline): bounds + pointer
            // mirror the painted segment each frame; the hairline reads the
            // control's vanilla focus. Only when a host materialized the
            // controls — null otherwise keeps the silent legacy path.
            SemanticActionControl control = segmentControls == null ? null : segmentControls[i];
            if (control != null) {
                control.setBounds(sx, (int) y, sw, (int) trackH);
                control.updatePointer(mouseX, mouseY);
            }

            if(MaterialSurface.unified()) {
                if(toggledOn!=null) MaterialSurface.control(g,sx,y,sw,trackH,radius,isSelected,disabled,false,hoverT,0);
                else if(!isSelected && !disabled && !MaterialSurface.inspector()) MaterialSurface.peerHover(g,sx+1,y+1,sw-2,trackH-2,Math.max(0,radius-1),hoverT);
            } else if (!glassOk && isSelected) {
                RenderUtil.drawRoundedRectAA(g, sx, y, sw, trackH, radius,
                        MaterialSurface.color(ThemeToken.ACCENT));
            }

            if (!MaterialSurface.unified() && !disabled && hoverT > 0f) {
                RenderUtil.drawRoundedRectAA(g, sx, y, sw, trackH, radius,
                        alpha(ThemeToken.ON_BACKGROUND, (0x1A / 255f) * hoverT));
            }

            // Keyboard focus: the Button-family 1 px accent hairline — an
            // independent channel from hover. The SELECTED segment already
            // owns the selection treatment; a second stroke on the same rect
            // doubled the highlight, so focus paints only on unselected
            // segments (owner ruling 2026-10-30).
            if (control != null && control.isFocused() && !isSelected) {
                RenderUtil.drawRoundedOutlineAA(g, sx, y, sw, trackH, radius, 1.0f,
                        ThemeManager.withAlpha(MaterialSurface.color(ThemeToken.ACCENT), 0x99));
            }

            int color = disabled ? MaterialSurface.color(ThemeToken.ON_BACKGROUND_MUTED)
                    : isSelected && toggledOn != null && MaterialSurface.inspector() ? MaterialSurface.inspectorInk()
                    : isSelected ? MaterialSurface.color(MaterialSurface.unified() && !accentSegments() ? ThemeToken.ON_BACKGROUND : ThemeToken.ON_ACCENT)
                    : AuroraAnim.lerpArgb(
                            MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY),
                            MaterialSurface.color(ThemeToken.ON_BACKGROUND),
                            MaterialSurface.inspector() ? hoverT * .35f : hoverT);

            if(MaterialSurface.unified()) {
                renderFittedLabel(g,tr,i,sx,y,sw,isSelected,color);
            } else if (verbatimLabels) {
                AuroraFontRenderer.drawCentered(g, tr, AuroraFontRenderer.verbatim(options[i]), (sx + sw / 2f),
                        AuroraFontRenderer.textY(tr, y, trackH), color);
            } else {
                AuroraFontRenderer.drawCentered(g, tr, AuroraFontRenderer.ellipsize(tr,options[i],Math.max(0,sw-2*com.aurora.client.ui.util.TextAlignment.FACE_PAD),0), (sx + sw / 2f),
                        AuroraFontRenderer.textY(tr, y, trackH), color);
            }
        }
    }

    private String[] glyphs;
    private int[] glyphSizes;
    private int[] shapeEdges;
    private int shapeWidth;
    private long shapeStyle = Long.MIN_VALUE;
    private boolean drawShapeIcons, proportional;

    // Share spare width equally around the measured icon/label pairs. Keep the same
    // boundaries for the selection animation, pointer routing and keyboard focus.
    private void measureShapeSegments(Font font, int width) {
        boolean inspector = MaterialSurface.inspector();
        long style = labelStyle();
        if (style == shapeStyle && width == shapeWidth && inspector == proportional) return;
        shapeStyle = style;
        shapeWidth = width;
        proportional = inspector;
        int n = options.length;
        int total = 0, widest = 0;
        for (int i = 0; i < n; i++) {
            String text = verbatimLabels ? options[i] : AuroraFontRenderer.applyCase(options[i]);
            int labelWidth = font.width(AuroraFontRenderer.verbatim(text));
            widest = Math.max(widest, labelWidth);
            total += labelWidth;
            shapeEdges[i + 1] = total;
        }
        int reserve = toggledOn == null ? 0 : CHECK_EM + CHECK_GAP;
        drawShapeIcons = inspector
                ? SplitLayout.shapeEdges(shapeEdges, width, (int) SEG_GAP) >= 16 + 12 + 2 * reserve
                : widest + 16 <= (int) segWidth(width) - 2 * com.aurora.client.ui.util.TextAlignment.FACE_PAD - 2 * reserve;
    }

    private long labelStyle() {
        return ThemeManager.generation() * 65537L + AuroraFontRenderer.styleKey() * 2L + (verbatimLabels ? 1 : 0);
    }

    private boolean accentSegments() {
        return glyphs != null || MaterialSurface.inspector();
    }

    public void icons(String... names) {
        if (names.length != options.length) throw new IllegalArgumentException("One icon per option");
        shapeEdges = new int[names.length + 1];
        shapeStyle = Long.MIN_VALUE;
        // The plus has wider side bearings than the other symbols.
        glyphSizes = java.util.Arrays.stream(names).mapToInt(name -> switch (name) {
            case "add" -> 15;
            case "radio_button_unchecked" -> 11;
            default -> 12;
        }).toArray();
        glyphs = java.util.Arrays.stream(names).map(name -> name.isEmpty() ? "" : com.aurora.client.screen.IconCatalog.glyph(name)).toArray(String[]::new);
    }

    /** Fit once per font/style and real segment width; centre the label independently of its check slot. */
    private void renderFittedLabel(GuiGraphicsExtractor g,Font font,int i,int sx,float y,int sw,boolean selected,int color) {
        long style = labelStyle();
        if(fittedStyle!=style) {
            Arrays.fill(fittedBudgets,-1);
            fittedStyle=style;
        }
        int reserve=toggledOn!=null ? CHECK_EM+CHECK_GAP : 0;
        int budget=Math.max(0,sw-2*com.aurora.client.ui.util.TextAlignment.FACE_PAD-2*reserve);
        if(fittedBudgets[i]!=budget) {
            String source=verbatimLabels ? options[i] : AuroraFontRenderer.applyCase(options[i]);
            String label=com.aurora.client.ui.util.TextFit.ellipsize(source,budget,0,
                    text -> font.width(AuroraFontRenderer.verbatim(text)));
            fittedLabels[i]=AuroraFontRenderer.verbatim(label);
            fittedWidths[i]=font.width(fittedLabels[i]);
            fittedBudgets[i]=budget;
        }
        boolean checked=toggledOn!=null && selected;
        int labelW=fittedWidths[i];
        if(checked) com.aurora.client.ui.util.MaterialIconRenderer.drawIcon(g,font,CHECK,
                sx+com.aurora.client.ui.util.TextAlignment.FACE_PAD+CHECK_EM/2f,
                com.aurora.client.ui.util.TextAlignment.iconCenter(y,trackH),CHECK_EM,color);
        // Show icons as a set or use centered text throughout a narrow selector.
        boolean icon = glyphs != null && drawShapeIcons;
        if (icon) {
            float cx = sx + (sw - labelW - 4) / 2f;
            if (glyphs[i].isEmpty()) MaterialSurface.cached(g, cx - 3, y + trackH / 2 - 3, 6, 6, 3, color, 0, 0, false);
            else com.aurora.client.ui.util.MaterialIconRenderer.drawIcon(g, font, glyphs[i], cx, y + trackH / 2, glyphSizes[i], color);
        }
        AuroraFontRenderer.drawCentered(g,font,fittedLabels[i],sx+sw/2f + (icon ? 8 : 0),
                AuroraFontRenderer.textY(font, y, trackH),color);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (disabled || button != com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT || !inBounds(mx, my, x, y, w, trackH)) return false;
        for (int i = 0; i < options.length; i++) {
            int sx = segStart(i, x, w);
            int sw = segWidth(i, x, w);
            if (mx >= sx && mx < sx + sw) {
                // Pointer converges on the same semantic value-change path as
                // the keyboard when a host materialized the controls
                // (exactly-one activation click; the no-op lives in the
                // action with the sound). Hosts that never asked keep the
                // direct silent path — the EnumSetting precedent.
                if (segmentControls != null && segmentControls[i].isAvailable()) {
                    segmentControls[i].activateFromPointer(mx, my, button);
                } else if (toggledOn != null || i != selectedIndex.getAsInt()) {
                    onSelect.accept(i);
                }
                return true;
            }
        }
        return false;
    }

    /**
     * The complete peer set, materialized on first ask (the AccentSetting
     * discipline): one {@link SemanticActionControl} per segment in visual
     * order, all attached to the component's horizontal roving ring. Hosts
     * that ask (FeatureDetailScreen, AuroraScreen's Settings tab) get the
     * full peer-selection contract; hosts that never ask keep the silent
     * direct pointer path. {@code settingLabel} names the owning row for
     * narration/description and is captured once at materialization.
     */
    public java.util.List<SemanticActionControl> interactionControls(String settingLabel) {
        if (segmentControlList == null) {
            for (int i = 0; i < options.length; i++) segmentControl(i, settingLabel);
            segmentControlList = Arrays.asList(segmentControls);
        }
        return segmentControlList;
    }

    private SemanticActionControl segmentControl(int i, String settingLabel) {
        if (segmentControls == null) segmentControls = new SemanticActionControl[options.length];
        SemanticActionControl control = segmentControls[i];
        if (control != null) return control;
        final int index = i;
        control = new SemanticActionControl(new SemanticAction(
                Component.literal(options[i]),
                () -> Component.literal(toggledOn != null
                        ? "Turns " + options[index] + " on or off."
                        : "Sets " + settingLabel + " to " + options[index] + "."),
                () -> Component.literal(toggledOn != null
                        ? (isSelected(index) ? "On" : "Off")
                        : (isSelected(index) ? "Selected" : "Not selected")),
                () -> !disabled,
                () -> {
                    if (toggledOn == null && index == clampedSelected()) return; // silent consumed no-op
                    MinecraftSemanticFeedback.INSTANCE.play(SemanticSound.ACTIVATION);
                    onSelect.accept(index);
                },
                SemanticSound.NONE, true, true),
                MinecraftSemanticFeedback.INSTANCE,
                null, // no press animation — the selection transfer is the feedback
                SemanticActionControl.PointerRouting.MANUAL);
        segmentControls[i] = control;
        segmentGroup.attach(control); // C-5 ring; idempotent across re-materialization
        return control;
    }

    private int clampedSelected() {
        return Math.max(0, Math.min(options.length - 1, selectedIndex.getAsInt()));
    }

    private boolean isSelected(int i) {
        return toggledOn != null ? toggledOn.test(i) : i == clampedSelected();
    }

    private static int alpha(ThemeToken t, float a) {
        return (Math.round(a * 255f) << 24) | (MaterialSurface.color(t) & 0x00FFFFFF);
    }

    private int segStart(int i, float x, float w) {
        if (proportional && Math.round(w) == shapeWidth) return Math.round(x) + shapeEdges[i];
        return Math.round(x + i * (segWidth(w) + SEG_GAP));
    }

    private float segWidth(float width) {
        return (width - SEG_GAP * (options.length - 1)) / options.length;
    }

    /** Width of segment {@code i} — the last absorbs integer-division slack. */
    private int segWidth(int i, float x, float w) {
        if (proportional && Math.round(w) == shapeWidth)
            return shapeEdges[i + 1] - shapeEdges[i] - (i == options.length - 1 ? 0 : (int) SEG_GAP);
        return i == options.length - 1
                ? Math.round(x + w) - segStart(i, x, w)
                : Math.round(segWidth(w));
    }
}
