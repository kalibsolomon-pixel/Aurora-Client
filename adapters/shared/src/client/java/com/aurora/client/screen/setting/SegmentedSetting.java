package com.aurora.client.screen.setting;

import com.mojang.blaze3d.platform.InputConstants;
import com.aurora.client.ui.component.SegmentedControl;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Segmented control for a small enum with an accent-filled selected segment.
 *
 * <p>Clicking a segment commits exactly once per genuine change: clicking
 * the already-selected segment is a no-op (no reload, no save).
 */
public class SegmentedSetting<E extends Enum<E>> extends FeatureSetting {

    private static final int CONTROL_H = 44;
    private static final int TRACK_H = 20;
    /** Track left inset matches SettingRowLayout label.x() (12); right inset matches control edge (8). */
    private static final int TRACK_PAD_LEFT = 12;
    private static final int TRACK_PAD_RIGHT = 8;
    // Keep one label and reset column across the full-width inspector cards.
    private static final int INLINE_TRACK_LEFT = 94;

    private final Supplier<E> getter;
    private final Consumer<E> setter;
    private final E[] values;
    private final Function<E, String> labelFn;

    private int lastWidth = 240;
    private boolean shapes;
    private boolean inline;
    private boolean besideLabel;

    @Override protected void measureCompactChildren(int width) {
        boolean textSize = values instanceof com.aurora.client.config.AuroraConfig.TextSize[];
        inline = section() == null && (shapes && width >= INLINE_TRACK_LEFT + 338 || (textSize || besideLabel) && width >= INLINE_TRACK_LEFT + 181)
                && com.aurora.client.ui.component.MaterialSurface.inspector();
    }

    @Override protected void clearCompactChildren() { inline = false; }

    private int trackLeft() { return inline ? INLINE_TRACK_LEFT : TRACK_PAD_LEFT; }
    private int trackTop() { return inline ? 2 : stackedShapes() ? 17 : 22; }
    private boolean stackedShapes() {
        return shapes && !inline && com.aurora.client.ui.component.MaterialSurface.inspector();
    }
    private int lastTrackX, lastTrackY, lastTrackW;

    /** Shared themed segmented control — owns the track + segment drawing/hit-testing. */
    private final SegmentedControl control;

    public SegmentedSetting(String label, Class<E> enumClass,
                            Supplier<E> getter, Consumer<E> setter) {
        this(label, enumClass, getter, setter, null);
    }

    public SegmentedSetting(String label, Class<E> enumClass,
                            Supplier<E> getter, Consumer<E> setter,
                            Function<E, String> labelFn) {
        super(label);
        this.getter = getter;
        this.setter = setter;
        this.values = enumClass.getEnumConstants();
        this.labelFn = labelFn != null ? labelFn : SegmentedSetting::prettify;
        String[] labels = new String[values.length];
        for (int i = 0; i < values.length; i++) labels[i] = this.labelFn.apply(values[i]);
        this.control = new SegmentedControl(labels,
                () -> indexOf(getter.get()),
                // The setter is the ONE persistence path: every production
                // construction's setter persists (the Theme setters run
                // persistThemeChange — config save + profile sync). The
                // baseline wrapper added a second config save on top, the
                // exact redundancy the Accent pilot removed (C-5).
                i -> setter.accept(values[i]));
    }

    public SegmentedSetting<E> shapeIcons() {
        shapes = true;
        control.icons("add", "", "radio_button_unchecked", "crop_square", "draw");
        return this;
    }

    /** Puts the choices beside a short label when an inspector card is wide enough. */
    public SegmentedSetting<E> besideLabel() {
        besideLabel = true;
        return this;
    }

    private int indexOf(E v) {
        for (int i = 0; i < values.length; i++) if (values[i] == v) return i;
        return 0;
    }

    /** "SLIGHTLY_ROUND" → "Slightly Round". */
    private static String prettify(Enum<?> e) {
        String n = e.name().toLowerCase().replace('_', ' ');
        return Character.toUpperCase(n.charAt(0)) + n.substring(1);
    }

    public SegmentedSetting<E> resetDefault(Supplier<E> supplier) {
        E value = supplier.get();
        installReset(() -> getter.get() != value, () -> setter.accept(value), () -> labelFn.apply(value));
        return this;
    }

    @Override public SegmentedSetting<E> description(String desc) { super.description(desc); return this; }
    @Override public SegmentedSetting<E> description(Supplier<String> desc) { super.description(desc); return this; }

    /**
     * Glass: every segment renders as raised glass by default — neutral
     * tint unselected, accent-stained tint selected. Forwarded to the
     * shared control. Pass {@code false} to force the flat track.
     */
    public SegmentedSetting<E> glassSegments(boolean g) {
        this.glass = g;
        control.glassEnabled(g);
        return this;
    }

    /** Draws the segment labels as written, never re-cased (the Text section's Case row). */
    public SegmentedSetting<E> verbatimLabels() {
        control.verbatimLabels(true);
        return this;
    }

    /** Whether segments render as glass; glass is the mod-wide default look. */
    private boolean glass = true;

    /**
     * The complete peer set, materialized on first ask and forwarded from
     * the shared control (C-5) — one {@code SemanticActionControl} per
     * segment plus the component-owned horizontal roving ring, so hosts get
     * the full peer-selection contract (Tab/Enter/sound-on-change, silent
     * reselect, C-3 arrows) without knowing segment semantics.
     */
    @Override
    public java.util.List<com.aurora.client.ui.interaction.SemanticActionControl> interactionControls() {
        return control.interactionControls(label);
    }

    @Override public int baseHeight() { return inline ? TRACK_H + 4 : stackedShapes() ? 39 : CONTROL_H; }
    @Override public int height() { return baseHeight() + descriptionHeight(lastWidth); }

    /**
     * Pre-dim surface (§6 convention 6): drives the shared control's glass
     * pass at the track rect derived from the row geometry — the same rect
     * renderShapes/renderOverlay compute, so a scroll frame's pass lands
     * exactly where the labels will.
     */
    @Override
    public void renderGlassPass(GuiGraphicsExtractor ctx, int x, int y, int width) {
        if (!com.aurora.client.ui.component.GlassSurface.passOpen()) return; // legacy frame order
        control.glassEnabled(glass);
        int trackW = Math.max(1, width - trackLeft() - TRACK_PAD_RIGHT);
        control.layout(x + trackLeft(), y + trackTop(), trackW, TRACK_H);
        control.renderGlassPass(ctx, x + trackLeft(), y + trackTop(), trackW, TRACK_H);
    }

    @Override
    public void render(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        renderShapes(ctx, x, y, width, mouseX, mouseY);
        renderOverlay(ctx, x, y, width, mouseX, mouseY);
    }

    @Override
    public void renderShapes(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        lastWidth = width;
        lastTrackX = x + trackLeft();
        lastTrackW = Math.max(1, width - trackLeft() - TRACK_PAD_RIGHT);
        lastTrackY = y + trackTop();
        control.glassEnabled(glass);
        control.layout(lastTrackX, lastTrackY, lastTrackW, TRACK_H);
        control.renderShapes(ctx, lastTrackX, lastTrackY, lastTrackW, TRACK_H);
    }

    @Override
    public void renderOverlay(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        lastWidth = width;
        Font tr = Minecraft.getInstance().font;
        boolean disabled = isDisabled();
        int labelY = inline ? com.aurora.client.ui.util.AuroraFontRenderer.textY(tr, y, baseHeight()) : y + (stackedShapes() ? 2 : 5);
        int labelWidth = inline ? trackLeft() - TRACK_PAD_LEFT - 4 : width - TRACK_PAD_LEFT - TRACK_PAD_RIGHT;
        renderWrappedLabel(ctx, label, x + TRACK_PAD_LEFT, labelY, Math.max(0, labelWidth),
                AuroraTheme.IOS_LABEL, mouseX, mouseY, disabled);

        lastTrackX = x + trackLeft();
        lastTrackW = Math.max(1, width - trackLeft() - TRACK_PAD_RIGHT);
        lastTrackY = y + trackTop();
        control.disabled(disabled);
        control.layout(lastTrackX, lastTrackY, lastTrackW, TRACK_H);
        control.renderOverlay(ctx, lastTrackX, lastTrackY, lastTrackW, TRACK_H, mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button, int rowX, int rowY, int rowWidth) {
        if (resetMouseClicked(mouseX, mouseY, button)) return true;
        if (isDisabled() || button != com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) return false;
        if (lastTrackW <= 0) return false; // not laid out yet
        return control.mouseClicked(mouseX, mouseY, button);
    }
}
