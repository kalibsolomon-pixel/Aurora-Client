package com.aurora.client.screen.setting;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.IntSetting;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Slider;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * One labeled slider row — the single parameterized implementation behind
 * every slider setting (integer or double range, optional percent readout).
 * Track/fill/knob drawing and drag/key interaction live in the shared
 * {@link Slider} control; this class owns the row chrome: the label with
 * its description tooltip, the right-aligned value readout (cached by
 * value), focus claiming, and config persistence at commit points
 * (release / consumed key press).
 *
 * <p>Pixel/layout facts inherited from the widgets this consolidates: the
 * row is 36 px tall, the label sits at {@code (x+12, y+6)}, the value
 * readout is right-aligned 14 px from the row's right edge, and the track
 * spans the row inset 12 px per side ({@link #trackInset()} total; the
 * theme-opacity slider keeps its own historical 26 px inset).
 *
 * <p><b>Editable value</b> ({@link #editableValue()}, opt-in): the value
 * readout becomes a small text field on click, for precise entry on ranges
 * too wide to drag accurately (the global frame cap's 0–2000). Enter or
 * clicking away commits; Escape reverts. A numeric value outside the range
 * clamps (drag parity — the slider could never leave the range either);
 * empty or non-numeric input reverts. The committed value flows through
 * the slider's own snap+clamp+setter path, and persists via the same
 * async {@link AuroraConfig#save()} as every other commit point.
 *
 * <p>{@link ThemeOpacitySetting} extends this row with drag-aware
 * throttled live-apply: it reuses the drawing pieces and the value cache
 * but owns its interaction and splits rendering across the cacheable shape
 * layer and the live overlay.
 */
public class SliderSetting extends FeatureSetting {

    protected static final int CONTROL_H = 36;
    private static final double STEP = 0.01;

    /** Shared themed slider — owns the track/fill/knob drawing + drag/key interaction. */
    protected final Slider slider;
    private final DoubleConsumer resetSetter;

    /** Track geometry from the last layout — hit-testing for subclasses with custom interaction. */
    protected int lastTrackX, lastTrackW;
    protected int lastWidth = 240;

    private final boolean intMode;
    private boolean percent = false;

    // ----- editable value (opt-in; see class doc) -----
    private boolean editable = false;
    private boolean editingValue = false;
    private EditBox valueField;
    /** Readout text transform (e.g. the frame cap's "Off" at 0); null = raw value text. */
    private Function<Double, String> valueFormat = null;
    /** Optional hook invoked at commit points (release, key adjust, value-field commit, reset). */
    private Runnable commitAction = null;
    private int lastReadoutRight, lastReadoutW;

    private double cachedValue;
    private String cachedStr;
    private int cachedStrW;
    private String fittedValue;
    private int cachedStyle;

    /**
     * Integer-range slider row. A factory (not an overloaded constructor —
     * {@code IntSupplier}/{@code DoubleSupplier} lambdas are both
     * applicable to int getters and make the overloads ambiguous) so call
     * sites state their range type.
     */
    public static SliderSetting ofInt(IntSetting setting, AuroraConfig config, AuroraConfig defaults) {
        return ofInt(setting.label(), () -> setting.get(config),
                v -> setting.set(config, v), setting.min(), setting.max(), setting.step())
                .resetDefault(() -> setting.get(defaults));
    }

    public static SliderSetting ofInt(String label, IntSupplier getter, IntConsumer setter, int min, int max) {
        return ofInt(label, getter, setter, min, max, 1);
    }

    /** Integer-range slider row with an explicit step interval. */
    public static SliderSetting ofInt(String label, IntSupplier getter, IntConsumer setter, int min, int max, int step) {
        DoubleConsumer write = v -> setter.accept((int) Math.round(v));
        Slider slider = new Slider(getter::getAsInt, write, min, max, Math.max(1, step));
        return new SliderSetting(label, slider, true, write);
    }

    /** Double-range slider row (default 0.01 step; see {@link #percent()}). */
    public static SliderSetting of(String label, DoubleSupplier getter, DoubleConsumer setter, double min, double max) {
        return of(label, getter, setter, min, max, STEP);
    }

    /** Double-range slider row with an explicit step interval. */
    public static SliderSetting of(String label, DoubleSupplier getter, DoubleConsumer setter, double min, double max, double step) {
        return new SliderSetting(label, getter, setter, min, max, step, false);
    }

    private SliderSetting(String label, Slider slider, boolean intMode, DoubleConsumer setter) {
        super(unitless(label));
        this.unit = unitOf(label);
        this.intMode = intMode;
        this.slider = slider;
        this.resetSetter = setter;
        // Phase B rollout: every SETTING row runs the canonical state
        // channels (symmetric 140 ms hover, drag grip, focus hairline).
        // The mock sliders in ThemePreviewSetting construct Slider directly
        // and stay legacy by construction.
        slider.canonicalStates();
    }

    SliderSetting(String label, DoubleSupplier getter, DoubleConsumer setter, double min, double max, boolean intMode) {
        this(label, getter, setter, min, max, intMode ? 1.0 : STEP, intMode);
    }

    SliderSetting(String label, DoubleSupplier getter, DoubleConsumer setter, double min, double max, double step, boolean intMode) {
        super(unitless(label));
        this.unit = unitOf(label);
        this.intMode = intMode;
        this.slider = createSlider(getter, setter, min, max, step);
        this.resetSetter = setter;
        // See the private constructor's note — factory-wide canonical.
        this.slider.canonicalStates();
    }

    /**
     * Builds the renderer's slider for double-range rows. Subclass hook:
     * {@link ThemeOpacitySetting} swaps in a pending-aware display getter.
     * Runs during construction, so overrides must not eagerly read subclass
     * state — capturing it inside the returned slider's lambdas is fine
     * (they evaluate at render time).
     */
    protected Slider createSlider(DoubleSupplier getter, DoubleConsumer setter, double min, double max, double step) {
        return new Slider(getter, setter, min, max, step);
    }
    public SliderSetting resetDefault(DoubleSupplier supplier) {
        double value = supplier.getAsDouble();
        installReset(() -> Double.compare(resetValue(), value) != 0, () -> applyResetValue(value), () -> valueText(value));
        return this;
    }

    protected double resetValue() { return slider.value(); }
    protected void applyResetValue(double value) {
        editingValue = false;
        slider.mouseReleased(0, 0, com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
        resetSetter.accept(value); // release defaults may be finer than the interactive step
        if (commitAction != null) commitAction.run();
    }

    /** Runs {@code action} at commit points (mouse release, keyboard step, value edit, reset), never mid-drag. */
    public SliderSetting onCommit(Runnable action) { this.commitAction = action; return this; }

    private String inspectorHint, shortHint;
    private Component fittedHint;

    public SliderSetting inspectorHint(String hint, String compact) {
        shortHint = compact;
        inspectorHint = hint;
        return this;
    }

    @Override protected int valueLineHeight(Font font) {
        return inspectorHint != null && MaterialSurface.inspector() ? AuroraFontRenderer.linePitch(font) : 0;
    }

    @Override protected void drawValueLine(GuiGraphicsExtractor ctx, int x, int y, boolean disabled) {
        if (fittedHint == null || compactRow == null || !MaterialSurface.inspector()) return;
        Font font = Minecraft.getInstance().font;
        ctx.text(font, fittedHint, x, AuroraFontRenderer.captionY(font, y, -1),
                MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
    }

    void fitHint(Font font, int width) {
        if (inspectorHint == null) return;
        String hint = AuroraFontRenderer.captionWidth(font, inspectorHint) <= width ? inspectorHint : shortHint;
        fittedHint = AuroraFontRenderer.caption(AuroraFontRenderer.ellipsizeCaption(font, hint, width));
    }

    @Override public SliderSetting description(String desc) { super.description(desc); return this; }
    @Override public SliderSetting description(Supplier<String> desc) { super.description(desc); return this; }

    /**
     * Render the value as a percentage (value * 100, rounded, with "%")
     * instead of the raw two-decimal form. Double ranges only; ignored for ints.
     */
    public SliderSetting percent() { this.percent = true; this.cachedStr = null; return this; }

    /**
     * Opt this row into the editable value readout: clicking the readout
     * swaps it for a small text field (Enter/click-away commits, Escape
     * reverts — see the class doc for the exact commit semantics). For
     * wide ranges where dragging can't hit an exact value quickly.
     */
    public SliderSetting editableValue() { this.editable = true; return this; }

    /**
     * Custom readout text (e.g. "Off" for a 0 sentinel). The editor still
     * prefills and commits raw numbers — the formatter is display-only.
     */
    public SliderSetting valueFormatter(Function<Double, String> format) {
        this.valueFormat = format;
        this.cachedStr = null;
        return this;
    }

    /**
     * Explicit canonical-state opt-in — since the Phase B rollout this is
     * the factory default for every slider row; the method remains as
     * documentation-grade idempotence for call sites that want to state it.
     */
    public SliderSetting canonicalStates() {
        slider.canonicalStates();
        return this;
    }

    /** The slider's positions past the first; picks its track length ({@code SettingRowLayout.trackWidth}). */
    public int steps() { return slider.steps(); }
    public double step() { return slider.step(); }

    @Override public int baseHeight() { return compactRow == null ? CONTROL_H : compactRow.height(); }
    @Override public int height() { return baseHeight() + descriptionHeight(lastWidth); }

    /**
     * The cached layer (track) depends on the slider's disabled color —
     * delegate to the slider's fingerprint so a flip invalidates the row
     * cache (the latent staleness the Phase B audit found).
     */
    @Override
    public int shapeFingerprint() {
        return slider.shapeFingerprint();
    }

    // ------------------------------------------------------------------
    //  Row pieces — shared by render() and the shapes/overlay split a
    //  subclass declares for the owning screen's static-layer cache.
    // ------------------------------------------------------------------

    /** Total horizontal inset of the track from the row (both sides combined). */
    protected int trackInset() { return 24; }

    private int trackWidgetY(int y) { return compactRow == null ? y : y + compactRow.control().y() - CONTROL_H + 12; }

    private void layoutTrack(int x, int y, int width) {
        lastWidth = width;
        int trackX = compactRow == null ? x + 12 : x + compactRow.control().x();
        int trackW = compactRow == null ? width - trackInset() : compactRow.control().width();
        lastTrackX = trackX;
        lastTrackW = trackW;
        slider.layout(trackX, trackWidgetY(y), trackW, CONTROL_H);
    }

    /**
     * Whether a press lands on the track as it is drawn in this row: lays the track out for the
     * row first, so hosts that own their interaction ({@link ThemeSliderSetting}) hit-test the
     * same geometry the overlay paints, compact or not.
     */
    protected final boolean trackHit(double mouseX, double mouseY, int rowX, int rowY, int rowWidth) {
        layoutTrack(rowX, rowY, rowWidth);
        return slider.hits(mouseX, mouseY);
    }

    /** Label + cached value readout (or the edit field while editing). Reads the value through the slider's getter. */
    protected void drawLabelRow(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        lastWidth = width;
        Font tr = Minecraft.getInstance().font;
        boolean disabled = isDisabled();
        String text = readout(slider.value());
        int style = AuroraFontRenderer.styleKey();
        if (cachedStrW < 0 || style != cachedStyle) {
            cachedStrW = tr.width(text);
            fittedValue = AuroraFontRenderer.ellipsize(tr, text,
                    com.aurora.client.ui.util.SettingRowLayout.VALUE_W - 4, 0);
            cachedStyle = style;
        }

        if (compactRow != null) renderCompactLabel(ctx, x, y, mouseX, mouseY, MaterialSurface.color(ThemeToken.ON_BACKGROUND));
        else renderWrappedLabel(ctx, label, x + 12, AuroraFontRenderer.textY(tr, y, 20), Math.max(0,width-38-cachedStrW), MaterialSurface.color(ThemeToken.ON_BACKGROUND), mouseX, mouseY, disabled);

        // A click elsewhere on the screen clears row focus before the clicked
        // row re-claims it — focus loss without a click on THIS row is the
        // click-away commit signal (Done button, another row, the search
        // field…). Checked here rather than in mouseClicked because most
        // clicks never reach this row's handler at all.
        if (editingValue && FeatureSetting.getFocused() != this) {
            commitValueEdit();
        }

        if (editingValue && valueField != null) {
            layoutValueField(x, y, width);
            valueField.setEditable(!disabled);
            NativeGui.render(valueField, ctx, mouseX, mouseY, 0f);
            return;
        }

        lastReadoutRight = compactRow == null ? x + width - 14 : x + compactRow.value().x() + compactRow.value().width();
        lastReadoutW = cachedStrW;

        // Highlight the value in accent when this slider holds focus, so the
        // user can see at a glance which slider scroll/keys go to.
        boolean focused = (!disabled && FeatureSetting.getFocused() == this);
        int valueColor = disabled ? com.aurora.client.util.AuroraAnim.lerpArgb(MaterialSurface.color(ThemeToken.ON_BACKGROUND_MUTED),
                MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), .5f) : (focused ? MaterialSurface.color(ThemeToken.ACCENT) : MaterialSurface.color(ThemeToken.ON_BACKGROUND)); // a value is data: primary text (council 2026-11-18)
        if (compactRow != null && MaterialSurface.inspector()) {
            var box = compactRow.value();
            int left = x + box.x();
            int top = y + box.y() + (box.height() - VALUE_FIELD_H) / 2;
            MaterialSurface.inspectorField(ctx, left, top, box.width(), VALUE_FIELD_H, focused);
            if (focused) valueColor = MaterialSurface.inspectorInk();
            AuroraFontRenderer.drawCentered(ctx, tr, fittedValue, left + box.width() / 2,
                    AuroraFontRenderer.textY(tr, top, VALUE_FIELD_H), valueColor);
            return;
        }
        ctx.text(tr, text, lastReadoutRight - cachedStrW, AuroraFontRenderer.textY(tr, y, compactRow == null ? 20 : compactRow.value().height()), valueColor, false);
    }

    /** Cacheable static track layer. */
    protected void drawTrackShapes(GuiGraphicsExtractor ctx, int x, int y, int width) {
        layoutTrack(x, y, width);
        slider.disabled(isDisabled());
        slider.renderShapes(ctx, lastTrackX, trackWidgetY(y), lastTrackW, CONTROL_H);
    }

    /** Live track layer: fill, knob, hover ring — tracks value and hover. */
    protected void drawTrackOverlay(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        layoutTrack(x, y, width);
        slider.disabled(isDisabled());
        // Canonical focus paint: the row owns keyboard focus (its readout
        // already highlights); mirror it onto the track hairline.
        slider.focusedVisual(!isDisabled() && FeatureSetting.getFocused() == this);
        slider.renderOverlay(ctx, lastTrackX, trackWidgetY(y), lastTrackW, CONTROL_H, mouseX, mouseY);
    }

    String readout(double value) {
        // Custom formatters can distinguish values that round to the same hundredth.
        if (cachedStr == null || Double.compare(value, cachedValue) != 0) {
            cachedStr = valueText(value);
            cachedValue = value;
            cachedStrW = -1;
        }
        return cachedStr;
    }

    /**
     * A unit written into a label ("Size %", "Threshold (%)", "Size (px)") moves to the value
     * readout (UI polish 2026-11-14), so every slider states its unit in one place: "100%",
     * "4 px", like the theme sliders.
     */
    private final String unit;
    private static final String[][] LABEL_UNITS = {{" (%)", "%"}, {" %", "%"}, {" (px)", " px"}};
    static String unitless(String label) {
        for (String[] u : LABEL_UNITS) if (label.endsWith(u[0])) return label.substring(0, label.length() - u[0].length());
        return label;
    }
    static String unitOf(String label) {
        for (String[] u : LABEL_UNITS) if (label.endsWith(u[0])) return u[1];
        return "";
    }

    private String valueText(double v) {
        if (valueFormat != null) return valueFormat.apply(v);
        if (intMode) return Math.round(v) + unit;
        if (percent) return Math.round(v * 100.0) + "%";
        double s = slider.step();
        if (s > 0 && isWhole(s) && isWhole(v)) {
            return Math.round(v) + unit;
        }
        if (s > 0 && isWhole(s * 10.0) && isWhole(v * 10.0)) {
            return String.format(java.util.Locale.ROOT, "%.1f", v) + unit;
        }
        return String.format(java.util.Locale.ROOT, "%.2f", v) + unit;
    }

    private static boolean isWhole(double v) {
        return Math.abs(v - Math.rint(v)) < 1e-5;
    }

    // ------------------------------------------------------------------
    //  Editable value (opt-in; see class doc)
    // ------------------------------------------------------------------

    private static final int VALUE_FIELD_W = 50;
    private static final int VALUE_FIELD_H = com.aurora.client.ui.util.UiDensity.FIELD_H;

    /** Lazily creates the value EditBox (theme rendering comes from EditBoxMixin like every other field). */
    private void ensureValueField() {
        if (valueField != null) return;
        Font font = Minecraft.getInstance().font;
        valueField = new EditBox(font, 0, 0, VALUE_FIELD_W, VALUE_FIELD_H, Component.literal(label));
        if (valueField instanceof com.aurora.client.ui.component.GlassEditBox edit) edit.aurora$centerValue();
        valueField.setMaxLength(6);
        valueField.setBordered(false);
        valueField.setTextColor(MaterialSurface.color(ThemeToken.ON_BACKGROUND));
        // Digits only (plus '.'/'-' for double rows), live-stripped — the
        // same responder idiom as PixelCanvasSetting's W/H fields.
        valueField.setResponder(s -> {
            String allowed = intMode ? "0123456789" : "0123456789.-";
            StringBuilder sb = new StringBuilder(s.length());
            boolean dotSeen = false;
            for (char c : s.toCharArray()) {
                if (Character.isDigit(c) || (c == '-' && sb.length() == 0) || (c == '.' && !intMode && !dotSeen)) {
                    if (c == '.') dotSeen = true;
                    sb.append(c);
                }
            }
            String clean = sb.toString();
            if (!clean.equals(s)) valueField.setValue(clean);
        });
    }

    private void layoutValueField(int x, int y, int width) {
        // Vertically centered on where the readout text sits (y+6, ~9px line)
        // so opening the editor doesn't visibly jump the value's position.
        valueField.setX(compactRow == null ? x + width - 14 - VALUE_FIELD_W : x + compactRow.value().x());
        valueField.setY(compactRow == null ? y + 2 : y + compactRow.value().y() + (compactRow.value().height() - VALUE_FIELD_H) / 2);
        valueField.setWidth(compactRow != null && MaterialSurface.inspector() ? compactRow.value().width() : VALUE_FIELD_W);
    }

    /** Opens the in-place value editor (the readout's click handler). */
    private void openValueEdit() {
        ensureValueField();
        double v = slider.value();
        valueField.setValue(intMode ? Integer.toString((int) v) : String.valueOf(v));
        valueField.setFocused(true);
        valueField.moveCursorToEnd(false);
        editingValue = true;
        requestFocus();
    }

    /** Commits the field's contents: numeric → clamp through the slider; empty/invalid → revert. Never re-claims row focus — the Enter path does that itself, and on click-away the clicked element owns focus now. */
    private void commitValueEdit() {
        if (!editingValue) return;
        editingValue = false;
        if (valueField != null) valueField.setFocused(false);
        String text = valueField == null ? "" : valueField.getValue().trim();
        if (!text.isEmpty() && !"-".equals(text) && !".".equals(text)) {
            try {
                double parsed = intMode ? Integer.parseInt(text) : Double.parseDouble(text);
                slider.setValue(parsed); // snap + clamp + setter — the exact drag path
                if (commitAction != null) commitAction.run();
                AuroraConfig.save();
            } catch (NumberFormatException ignored) {
                // reverted — stripped characters can't produce this for ints,
                // but a lone "."/"-" guard costs nothing for doubles
            }
        }
    }

    /** Reverts the edit without applying (Escape / screen close). */
    private void cancelValueEdit() {
        editingValue = false;
        if (valueField != null) valueField.setFocused(false);
    }

    /**
     * Pre-dim surface (§6 convention 6): drives the value field's own glass
     * pass (EditBoxMixin carries the frame-stamp scheme), positioned from
     * the row geometry the screen passes — the same rect render computes.
     */
    @Override
    public void renderGlassPass(GuiGraphicsExtractor ctx, int x, int y, int width) {
        if (!com.aurora.client.ui.component.GlassSurface.passOpen()) return; // legacy frame order
        if (!editingValue || valueField == null || isDisabled()) return;
        layoutValueField(x, y, width);
        if (valueField instanceof com.aurora.client.ui.component.GlassEditBox glass) glass.aurora$renderGlassPass(ctx);
    }

    @Override
    public void onDetailScreenClose() {
        cancelValueEdit();
    }

    @Override
    public void render(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        drawLabelRow(ctx, x, y, width, mouseX, mouseY);
        drawTrackShapes(ctx, x, y, width);
        drawTrackOverlay(ctx, x, y, width, mouseX, mouseY);
    }

    // ------------------------------------------------------------------
    //  Interaction — delegated to the shared slider; focus is claimed on
    //  grab and the config persists at commit points only.
    // ------------------------------------------------------------------

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button, int rowX, int rowY, int rowWidth) {
        if (resetMouseClicked(mouseX, mouseY, button)) return true;
        if (isDisabled()) return false;
        layoutTrack(rowX, rowY, rowWidth);
        if (compactRow != null && editable && !editingValue && button == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT && compactRow.value().contains(mouseX - rowX, mouseY - rowY)) { openValueEdit(); return true; }
        if (editingValue && valueField != null) {
            // Inside the field: keep editing. Elsewhere in the row: commit and
            // let the click do its normal job (e.g. start a slider drag).
            boolean inField = mouseX >= valueField.getX() && mouseX < valueField.getX() + valueField.getWidth()
                    && mouseY >= valueField.getY() && mouseY < valueField.getY() + VALUE_FIELD_H;
            if (inField) {
                valueField.setFocused(true);
                requestFocus();
                return true;
            }
            commitValueEdit(); // falls through — the click proceeds
        } else if (editable && button == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) {
            // Readout rect (padded to a comfortable click target) opens the editor.
            int hitW = Math.max(lastReadoutW, 30) + 6;
            if (lastReadoutRight > 0
                    && mouseX >= lastReadoutRight - hitW && mouseX < lastReadoutRight + 2
                    && mouseY >= rowY + 2 && mouseY < rowY + 16) {
                openValueEdit();
                return true;
            }
        }
        boolean handled = slider.mouseClicked(mouseX, mouseY, button);
        if (handled) requestFocus();
        return handled;
    }

    @Override
    public boolean onKeyPress(net.minecraft.client.input.KeyEvent _kev) {
        if (isDisabled()) return false;
        if (editingValue && valueField != null) {
            if (_kev.key() == com.mojang.blaze3d.platform.InputConstants.KEY_RETURN
                    || _kev.key() == com.mojang.blaze3d.platform.InputConstants.KEY_NUMPADENTER) {
                commitValueEdit();
                // Keep the row focused so arrow keys adjust the slider right after.
                requestFocus();
                return true;
            }
            if (_kev.key() == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) {
                cancelValueEdit();
                return true;
            }
            return valueField.keyPressed(_kev);
        }
        // Non-editing presses keep the existing routing (the int variant,
        // which subclasses like ThemeOpacitySetting may override).
        return super.onKeyPress(_kev);
    }

    @Override
    public boolean onCharTyped(net.minecraft.client.input.CharacterEvent _ev) {
        if (isDisabled()) return false;
        if (editingValue && valueField != null) {
            return valueField.charTyped(_ev);
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY, int rowX, int rowY, int rowWidth) {
        return slider.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (slider.mouseReleased(mouseX, mouseY, button)) {
            if (commitAction != null) commitAction.run();
            AuroraConfig.save();
            return true;
        }
        return false;
    }

    @Override
    public boolean onScroll(double vertical) {
        return false;
    }

    @Override
    public boolean onKeyPress(int keyCode, int modifiers) {
        if (isDisabled()) return false;
        if (slider.onKeyPress(keyCode, modifiers)) {
            if (commitAction != null) commitAction.run();
            AuroraConfig.save();
            return true;
        }
        return false;
    }
}
