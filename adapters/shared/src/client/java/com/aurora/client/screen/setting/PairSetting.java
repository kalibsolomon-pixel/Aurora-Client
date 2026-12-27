package com.aurora.client.screen.setting;

import com.aurora.client.ui.interaction.SemanticActionControl;
import com.aurora.client.ui.util.SettingRowLayout;
import com.aurora.client.ui.util.UiDensity;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayList;
import java.util.List;

/**
 * Two simple settings side by side in one row (compact Crosshair page, 2026-12-06): each half is
 * an ordinary {@link BooleanSetting}, {@link SliderSetting} or {@link ColorSetting} laid out at
 * half the row's width, so a page of short controls takes half the rows.
 *
 * <p>The halves keep everything a row of their own has: label and description tooltip, reset
 * action (beside the label, which wraps whole words around it), semantic controls in visual
 * order, slider focus for arrow keys and the wheel, drags, disabled state and the colour editor.
 * The left half's label starts where every row's label does and the right half's control ends
 * where every row's control does; {@link #COLUMN_GAP} separates the two half-rows. Sliders in a
 * half use the short track. When the pair fits side by side, a visible half keeps its own
 * half-column even while its partner is hidden, so switches stay vertically aligned with
 * neighboring pairs and do not jump horizontally when toggled; with both hidden the row is hidden.
 * When the row is too narrow for a half's label to wrap in whole words beside its reset action
 * (a small window), the halves stack as two ordinary rows.
 */
public class PairSetting extends FeatureSetting {
    /** Between the halves' row boxes; their pads make the visible gap 8 + this + 12 px. */
    public static final int COLUMN_GAP = UiDensity.ROW_GAP;

    private final FeatureSetting first, second;
    private final List<FeatureSetting> parts;
    private List<SemanticActionControl> firstControls, secondControls, controls = List.of();
    /** The half a press landed on; it receives the drag and the release. */
    private FeatureSetting pressed;

    public PairSetting(FeatureSetting first, FeatureSetting second) {
        super(first.label + " and " + second.label);
        for (FeatureSetting half : List.of(first, second))
            if (!(half instanceof BooleanSetting || half instanceof SliderSetting || half instanceof ColorSetting))
                throw new IllegalArgumentException("A pair holds switches, sliders and colours: " + half.label);
        this.first = first;
        this.second = second;
        this.parts = List.of(first, second);
        first.pairIn(this);
        second.pairIn(this);
        super.visibleWhen(() -> first.isVisible() || second.isVisible());
    }

    @Override public List<FeatureSetting> rowParts() { return parts; }

    /** The halves decide visibility; a pair-level condition would hide a half's own. */
    @Override public FeatureSetting visibleWhen(java.util.function.BooleanSupplier condition) {
        throw new UnsupportedOperationException("Set visibleWhen on the pair's halves");
    }

    // ---- Geometry ----

    /**
     * A row too narrow for a half's label to wrap in whole words beside its reset action stacks
     * the halves as two ordinary rows ({@link #measureCompactChildren}); readability comes first.
     */
    private boolean stacked;

    private boolean both() { return first.isVisible() && second.isVisible(); }
    private boolean sideBySide() { return !stacked; }
    static int half(int width) { return Math.max(1, (width - COLUMN_GAP) / 2); }
    int widthOf(int width) { return sideBySide() ? half(width) : width; }
    int xOf(FeatureSetting part, int x, int width) {
        return part == second && sideBySide() ? x + width - half(width) : x;
    }
    /** Side by side, halves of different heights centre on the row; stacked, the second follows the first. */
    private int yOf(FeatureSetting part, int y) {
        if (!both()) return y;
        if (stacked) return part == first ? y : y + first.height() + UiDensity.ROW_GAP;
        return y + (baseHeight() - part.height()) / 2;
    }
    /** The half under the pointer: side by side, the boundary is the middle of the column gap. */
    FeatureSetting partAt(double mouseX, double mouseY, int x, int y, int width) {
        if (sideBySide()) {
            FeatureSetting candidate = mouseX < x + half(width) + COLUMN_GAP / 2.0 ? first : second;
            return candidate.isVisible() ? candidate : null;
        }
        if (!both()) return first.isVisible() ? first : second.isVisible() ? second : null;
        return mouseY < y + first.height() + UiDensity.ROW_GAP / 2.0 ? first : second;
    }

    /** The width and font the stacking decision was made for; it is re-made only when they change. */
    private int decidedWidth = -1;
    private long decidedKey = Long.MIN_VALUE;

    @Override
    protected void measureCompactChildren(int width, net.minecraft.client.gui.Font font, boolean inspector, long key) {
        if (width != decidedWidth || key != decidedKey) {
            decidedWidth = width;
            decidedKey = key;
            stacked = width < 264 && inspector;
            if (!stacked) {
                int halfW = half(width);
                for (FeatureSetting part : parts) {
                    part.pageTrack(SettingRowLayout.SHORT_TRACK_W);
                    part.measureCompact(halfW, font, inspector, key);
                    if (part.labelCrowded()) {
                        stacked = true;
                        break;
                    }
                }
            }
        }
        int track = pageTrackLength() > 0 ? pageTrackLength() : SettingRowLayout.TRACK_W;
        int childTrack = sideBySide() ? SettingRowLayout.SHORT_TRACK_W : track;
        int childWidth = widthOf(width);
        for (FeatureSetting part : parts) {
            if (!part.isVisible()) continue;
            part.pageTrack(childTrack);
            part.measureCompact(childWidth, font, inspector, key);
        }
    }

    @Override
    protected void clearCompactChildren() {
        stacked = false;
        decidedWidth = -1;
        for (FeatureSetting part : parts) part.clearCompactMeasurement();
    }

    @Override
    public int baseHeight() {
        if (both() && stacked) return first.height() + UiDensity.ROW_GAP + second.height();
        int h = 0;
        for (FeatureSetting part : parts) if (part.isVisible()) h = Math.max(h, part.height());
        return h;
    }

    @Override public int height() { return baseHeight(); }

    @Override
    public int shapeFingerprint() {
        return (first.isVisible() ? first.shapeFingerprint() : 7) * 31 + (second.isVisible() ? second.shapeFingerprint() : 7);
    }

    // ---- Paint: each pass reaches each visible half at its own box ----

    @Override
    public void render(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        for (FeatureSetting part : parts)
            if (part.isVisible()) part.render(ctx, xOf(part, x, width), yOf(part, y), widthOf(width), mouseX, mouseY);
    }

    @Override
    public void renderShapes(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        for (FeatureSetting part : parts)
            if (part.isVisible()) part.renderShapes(ctx, xOf(part, x, width), yOf(part, y), widthOf(width), mouseX, mouseY);
    }

    @Override
    public void renderOverlay(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        for (FeatureSetting part : parts)
            if (part.isVisible()) part.renderOverlay(ctx, xOf(part, x, width), yOf(part, y), widthOf(width), mouseX, mouseY);
    }

    @Override
    public void renderGlassPass(GuiGraphicsExtractor ctx, int x, int y, int width) {
        for (FeatureSetting part : parts)
            if (part.isVisible()) part.renderGlassPass(ctx, xOf(part, x, width), yOf(part, y), widthOf(width));
    }

    // ---- Semantic controls: the halves' own, in visual order ----

    @Override
    public List<SemanticActionControl> interactionControls() {
        var a = first.controlsWithReset();
        var b = second.controlsWithReset();
        if (a != firstControls || b != secondControls) {
            firstControls = a;
            secondControls = b;
            var all = new ArrayList<SemanticActionControl>(a.size() + b.size());
            all.addAll(a);
            all.addAll(b);
            controls = List.copyOf(all);
        }
        return controls;
    }

    /** A hidden half's controls leave traversal and narration with it. */
    @Override
    public boolean controlVisible(SemanticActionControl control) {
        for (FeatureSetting part : parts)
            if (part.controlsWithReset().contains(control)) return part.isVisible() && part.controlVisible(control);
        return false;
    }

    @Override
    public boolean resetKeyPressed(Object focused, net.minecraft.client.input.KeyEvent event) {
        for (FeatureSetting part : parts)
            if (part.isVisible() && part.resetKeyPressed(focused, event)) return true;
        return false;
    }

    @Override
    public void onInteractionAvailabilityChanged(boolean available) {
        for (FeatureSetting part : parts) {
            boolean shown = available && part.isVisible();
            part.onInteractionAvailabilityChanged(shown);
            if (!shown && getFocused() == part) clearFocus();
            if (!shown && pressed == part) pressed = null;
        }
    }

    // ---- Pointer ----

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button, int rowX, int rowY, int rowWidth) {
        pressed = null;
        // An open colour editor floats beyond its half and sees the press first, as a row of its own does.
        FeatureSetting focused = getFocused();
        if (focused != null && focused.row() == this && focused.isVisible() && forward(focused, mouseX, mouseY, button, rowX, rowY, rowWidth))
            return true;
        FeatureSetting part = partAt(mouseX, mouseY, rowX, rowY, rowWidth);
        return part != null && part != focused && forward(part, mouseX, mouseY, button, rowX, rowY, rowWidth);
    }

    private boolean forward(FeatureSetting part, double mouseX, double mouseY, int button, int rowX, int rowY, int rowWidth) {
        if (!part.mouseClicked(mouseX, mouseY, button, xOf(part, rowX, rowWidth), yOf(part, rowY), widthOf(rowWidth))) return false;
        pressed = part;
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY, int rowX, int rowY, int rowWidth) {
        return pressed != null && pressed.mouseDragged(mouseX, mouseY, button, deltaX, deltaY, rowX, rowY, rowWidth);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        FeatureSetting part = pressed;
        pressed = null;
        return part != null && part.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean dismissPopup() {
        boolean dismissed = false;
        for (FeatureSetting part : parts) dismissed |= part.dismissPopup();
        return dismissed;
    }

    // ---- Lifecycle ----

    @Override public void onDetailScreenOpen() { for (FeatureSetting part : parts) part.onDetailScreenOpen(); }

    @Override
    public void onDetailScreenClose() {
        pressed = null;
        for (FeatureSetting part : parts) part.onDetailScreenClose();
    }
}
