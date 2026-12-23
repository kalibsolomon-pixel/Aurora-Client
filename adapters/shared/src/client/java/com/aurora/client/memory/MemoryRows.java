package com.aurora.client.memory;

import com.aurora.client.adapter.NativeGui;
import com.aurora.client.screen.IconCatalog;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.Slider;
import com.aurora.client.ui.component.ToggleSwitch;
import com.aurora.client.ui.component.TooltipPresenter;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.util.AuroraTheme;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * A column of settings in the editor: headings, switches, choices, sliders and
 * buttons, scrolled a whole row at a time so nothing is ever cut in half.
 * Values are read live, so a change needs no rebuild; which rows there are is
 * decided when the screen builds them.
 */
final class MemoryRows {
    static final int ROW = 16, GAP = 2, SCROLLBAR = 5;
    private static final int HEADING = 15;

    private record Row(int height, String heading, List<AbstractWidget> widgets) {}

    private final Font font;
    private final MemoryMenu menu;
    private final Consumer<AbstractWidget> adder;
    private final List<Row> rows = new ArrayList<>();
    final int x, w;
    private int y, h;
    private int first, shown;

    /** Rows as wide as {@code w}, the scrollbar included; {@code adder} puts their widgets on the screen. */
    MemoryRows(Font font, MemoryMenu menu, int x, int w, Consumer<AbstractWidget> adder) {
        this.font = font;
        this.menu = menu;
        this.adder = adder;
        this.x = x;
        this.w = w;
    }

    private int inner() { return w - SCROLLBAR; }

    private void row(int height, String heading, AbstractWidget... widgets) {
        for (AbstractWidget widget : widgets) adder.accept(widget);
        rows.add(new Row(height, heading, List.of(widgets)));
    }

    void heading(String text) { row(HEADING, text); }

    void toggle(String label, String tip, BooleanSupplier on, Runnable flip) { toggle(label, tip, on, flip, () -> true); }

    void toggle(String label, String tip, BooleanSupplier on, Runnable flip, BooleanSupplier enabled) {
        row(ROW, null, new Toggle(font, x, inner(), label, tip, on, flip, enabled));
    }

    /** A value with a list of choices behind it. */
    void choice(String label, String tip, Supplier<String> value, Supplier<List<MemoryMenu.Item>> choices) {
        row(ROW, null, new Choice(font, x, inner(), label, tip, value, menu, choices, null, () -> true));
    }

    /** A value that opens somewhere else to be changed. */
    void link(String label, String tip, Supplier<String> value, Runnable open, BooleanSupplier enabled) {
        row(ROW, null, new Choice(font, x, inner(), label, tip, value, menu, null, open, enabled));
    }

    /** {@code settled} runs once a drag or key press is over, for values worth one step of Undo. */
    void slider(String label, String tip, Slider slider, Supplier<String> value, Runnable settled) {
        row(ROW, null, new SliderRow(font, x, inner(), label, tip, slider, value, settled));
    }

    /** Buttons sharing the row; they wrap onto more rows rather than cut a label. */
    void buttons(ButtonWidget... buttons) {
        int from = 0;
        while (from < buttons.length) {
            int to = from, used = -4;
            while (to < buttons.length) {
                int need = font.width(buttons[to].getMessage()) + 16;
                if (to > from && used + 4 + need > inner()) break;
                used += 4 + need;
                to++;
            }
            int left = x, count = to - from, spare = Math.max(0, inner() - used);
            for (int i = from; i < to; i++) {
                int need = font.width(buttons[i].getMessage()) + 16;
                int bw = i == to - 1 ? x + inner() - left : need + spare / count;
                buttons[i].setX(left);
                buttons[i].setWidth(bw);
                buttons[i].setHeight(ROW);
                left += bw + 4;
            }
            row(ROW, null, java.util.Arrays.copyOfRange(buttons, from, to));
            from = to;
        }
    }

    /** Number boxes at the right of the row, joined by {@code joint}. */
    void fields(String label, String joint, EditBox... boxes) {
        int bw = Math.min(56, (inner() * 2 / 3 - 8 * (boxes.length - 1)) / boxes.length), right = x + inner();
        AbstractWidget[] all = new AbstractWidget[boxes.length + 1];
        for (int i = boxes.length - 1; i >= 0; i--) {
            right -= bw;
            boxes[i].setX(right);
            boxes[i].setWidth(bw);
            boxes[i].setHeight(ROW);
            // The box scrolled to its cursor while it was narrower.
            boxes[i].moveCursorToStart(false);
            all[i + 1] = boxes[i];
            right -= 10;
        }
        all[0] = new Label(font, x, inner(), label, joint, boxes);
        row(ROW, null, all);
    }

    /** Height that shows every row. */
    int fullHeight() {
        int total = -GAP;
        for (Row row : rows) total += row.height() + GAP;
        return total;
    }

    /** Places the rows from {@code top} within {@code height}, starting with row {@code from}; call once all are added. */
    void place(int top, int height, int from) {
        y = top;
        h = height;
        settle(from);
    }

    private void settle(int from) {
        int last = rows.size(), used = 0;
        while (last > 0 && used + rows.get(last - 1).height() <= h) used += rows.get(--last).height() + GAP;
        first = Math.clamp(from, 0, last);
        int top = y;
        shown = 0;
        boolean room = true;
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            boolean visible = i >= first && room && top + row.height() <= y + h;
            if (i >= first && !visible) room = false;
            for (AbstractWidget widget : row.widgets()) {
                NativeGui.visible(widget, visible);
                widget.setY(top);
            }
            if (visible) {
                top += row.height() + GAP;
                shown++;
            }
        }
    }

    int first() { return first; }

    boolean contains(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }

    boolean scroll(double vertical) {
        int before = first;
        settle(first - (int) Math.signum(vertical) * 2);
        return before != first;
    }

    /** A screenful up or down, for the keyboard. */
    void page(int direction) { settle(first + direction * Math.max(1, shown - 1)); }

    void render(GuiGraphicsExtractor g) {
        int top = y;
        for (int i = first; i < first + shown; i++) {
            Row row = rows.get(i);
            if (row.heading() != null) {
                String text = AuroraFontRenderer.ellipsizeCaption(font, row.heading(), inner());
                g.text(font, AuroraFontRenderer.caption(text), x, top + row.height() - AuroraFontRenderer.captionLineHeight(font) - 1,
                        MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
            }
            top += row.height() + GAP;
        }
        if (shown < rows.size()) {
            float thumb = Math.max(10, h * shown / (float) rows.size());
            float at = (h - thumb) * first / Math.max(1, rows.size() - shown);
            RenderUtil.drawRoundedRectAA(g, x + w - 2, y + Math.min(at, h - thumb), 2, thumb, AuroraTheme.RADIUS,
                    MaterialSurface.color(ThemeToken.ON_BACKGROUND_MUTED));
        }
    }

    static Slider slider(java.util.function.DoubleSupplier get, java.util.function.DoubleConsumer set, double min, double max, double step) {
        return new Slider(get, set, min, max, step);
    }

    // ---- Row widgets ----

    private abstract static class Base extends NativeGui.WidgetBase {
        final Font font;
        private String tip, label, fitted;
        private int room = -1, style;

        Base(Font font, int x, int w, String label, String tip) {
            super(x, 0, w, ROW, Component.literal(label));
            this.font = font;
            this.label = label;
            this.tip = tip;
        }

        boolean over(double mx, double my) {
            return visible && mx >= getX() && mx < getX() + getWidth() && my >= getY() && my < getY() + getHeight();
        }

        void begin(GuiGraphicsExtractor g, int mx, int my) {
            if (tip == null) return;
            if (over(mx, my)) TooltipPresenter.offer(this, tip, getX(), getY(), getWidth(), getHeight());
            if (isFocused()) TooltipPresenter.offerFocused(this, tip, getX(), getY(), getWidth(), getHeight());
        }

        void label(GuiGraphicsExtractor g, int width, boolean enabled) {
            int now = AuroraFontRenderer.styleKey();
            if (width != room || now != style) {
                room = width;
                style = now;
                fitted = AuroraFontRenderer.ellipsize(font, label, width, 1);
            }
            g.text(font, fitted, getX(), AuroraFontRenderer.textY(font, getY(), ROW),
                    MaterialSurface.color(enabled ? isFocused() ? ThemeToken.ACCENT : ThemeToken.ON_SURFACE : ThemeToken.ON_BACKGROUND_MUTED), false);
        }

        static void click() { AbstractWidget.playButtonClickSound(Minecraft.getInstance().getSoundManager()); }

        void narrate(NarrationElementOutput out, String value) {
            out.add(NarratedElementType.TITLE, Component.literal(label + ". " + value));
            if (tip != null) out.add(NarratedElementType.HINT, Component.literal(tip));
        }
    }

    private static final class Label extends Base {
        private final String joint;
        private final EditBox[] boxes;

        Label(Font font, int x, int w, String label, String joint, EditBox[] boxes) {
            super(font, x, w - boxes.length * 66, label, null);
            this.joint = joint;
            this.boxes = boxes;
            active = false;
        }

        @Override protected void updateWidgetNarration(NarrationElementOutput out) {}

        @Override protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
            label(g, getWidth(), true);
            for (int i = 1; i < boxes.length; i++)
                g.text(font, joint, boxes[i].getX() - 5 - font.width(joint) / 2, AuroraFontRenderer.textY(font, getY(), ROW),
                        MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        }
    }

    private static final class Toggle extends Base {
        private static final int W = 24, H = 12;
        private final BooleanSupplier on, enabled;
        private final Runnable flip;
        private final ToggleSwitch face;

        Toggle(Font font, int x, int w, String label, String tip, BooleanSupplier on, Runnable flip, BooleanSupplier enabled) {
            super(font, x, w, label, tip);
            this.on = on;
            this.flip = flip;
            this.enabled = enabled;
            face = new ToggleSwitch(on, value -> flip.run()).capsule();
        }

        private boolean activate() {
            if (!enabled.getAsBoolean()) return true;
            click();
            face.toggle();
            return true;
        }

        @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
            return event.button() == InputConstants.MOUSE_BUTTON_LEFT && over(event.x(), event.y()) && activate();
        }

        @Override public boolean keyPressed(KeyEvent event) { return isFocused() && event.isSelection() && activate(); }

        @Override protected void updateWidgetNarration(NarrationElementOutput out) { narrate(out, on.getAsBoolean() ? "On" : "Off"); }

        @Override protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
            begin(g, mx, my);
            boolean usable = enabled.getAsBoolean();
            label(g, getWidth() - W - 6, usable);
            // The whole row is the target, so the switch lights up from anywhere along it.
            int hx = over(mx, my) ? getX() + getWidth() - W / 2 : -1, hy = getY() + ROW / 2;
            face.disabled(!usable).focusedVisual(isFocused())
                    .render(g, getX() + getWidth() - W, getY() + (ROW - H) / 2f, W, H, hx, hy);
        }
    }

    private static final class Choice extends Base {
        private final Supplier<String> value;
        private final MemoryMenu menu;
        private final Supplier<List<MemoryMenu.Item>> choices;
        private final Runnable open;
        private final BooleanSupplier enabled;
        private String shown, fittedValue = "";
        private int shownStyle;

        Choice(Font font, int x, int w, String label, String tip, Supplier<String> value, MemoryMenu menu,
               Supplier<List<MemoryMenu.Item>> choices, Runnable open, BooleanSupplier enabled) {
            super(font, x, w, label, tip);
            this.value = value;
            this.menu = menu;
            this.choices = choices;
            this.open = open;
            this.enabled = enabled;
        }

        private int boxW() { return getWidth() * 11 / 20; }

        private boolean activate() {
            if (!enabled.getAsBoolean()) return true;
            click();
            if (open != null) open.run();
            else {
                var window = Minecraft.getInstance();
                var screen = com.aurora.client.adapter.NativeUi.screen(window);
                menu.open(font, choices.get(), getX() + getWidth() - boxW(), getY(), boxW(), ROW, screen.width, screen.height);
            }
            return true;
        }

        @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
            return event.button() == InputConstants.MOUSE_BUTTON_LEFT && over(event.x(), event.y()) && activate();
        }

        @Override public boolean keyPressed(KeyEvent event) { return isFocused() && event.isSelection() && activate(); }

        @Override protected void updateWidgetNarration(NarrationElementOutput out) { narrate(out, value.get()); }

        @Override protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
            begin(g, mx, my);
            boolean usable = enabled.getAsBoolean();
            int bw = boxW(), bx = getX() + getWidth() - bw;
            label(g, getWidth() - bw - 6, usable);
            MaterialSurface.field(g, bx, getY() + 1, bw, ROW - 2, MaterialSurface.FIELD_RADIUS,
                    usable && (over(mx, my) || isFocused()) ? 1 : 0, !usable);
            String now = value.get();
            int style = AuroraFontRenderer.styleKey();
            if (!now.equals(shown) || style != shownStyle) {
                shown = now;
                shownStyle = style;
                fittedValue = AuroraFontRenderer.ellipsize(font, now, bw - 19, 1);
            }
            int ink = MaterialSurface.color(usable ? ThemeToken.ON_SURFACE : ThemeToken.ON_BACKGROUND_MUTED);
            g.text(font, fittedValue, bx + 5, AuroraFontRenderer.textY(font, getY(), ROW), ink, false);
            MaterialIconRenderer.drawIcon(g, font, IconCatalog.glyph(open != null ? "chevron_right" : "expand_more"),
                    bx + bw - 8, getY() + ROW / 2f, 9, MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY));
        }
    }

    private static final class SliderRow extends Base {
        private static final int VALUE_W = 34;
        private final Slider slider;
        private final Supplier<String> value;
        private final Runnable settled;

        SliderRow(Font font, int x, int w, String label, String tip, Slider slider, Supplier<String> value, Runnable settled) {
            super(font, x, w, label, tip);
            this.slider = slider.canonicalStates();
            this.value = value;
            this.settled = settled;
        }

        private void place() {
            int left = getX() + getWidth() * 9 / 20 + 3, right = getX() + getWidth() - VALUE_W - 3;
            slider.layout(left, getY() + ROW / 2 - 10, Math.max(20, right - left), 20);
        }

        @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
            place();
            return visible && slider.mouseClicked(event.x(), event.y(), event.button());
        }

        @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
            return slider.mouseDragged(event.x(), event.y(), event.button(), dx, dy);
        }

        @Override public boolean mouseReleased(MouseButtonEvent event) {
            boolean released = slider.mouseReleased(event.x(), event.y(), event.button());
            if (released && settled != null) settled.run();
            return released;
        }

        @Override public boolean keyPressed(KeyEvent event) {
            boolean moved = isFocused() && slider.onKeyPress(event.key(), event.hasShiftDown() ? InputConstants.MOD_SHIFT : 0);
            if (moved && settled != null) settled.run();
            return moved;
        }

        @Override protected void updateWidgetNarration(NarrationElementOutput out) { narrate(out, value.get()); }

        @Override protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
            begin(g, mx, my);
            place();
            label(g, getWidth() * 9 / 20 - 6, true);
            slider.focusedVisual(isFocused()).render(g, slider.getX(), slider.getY(), slider.getWidth(), slider.getHeight(), mx, my);
            String text = value.get();
            g.text(font, text, getX() + getWidth() - font.width(text), AuroraFontRenderer.textY(font, getY(), ROW),
                    MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        }
    }

    /** A bare icon that acts, for places too small for a button's face. */
    static final class Icon extends Base {
        private final Supplier<String> glyph;
        private final BooleanSupplier enabled;
        private final Runnable action;
        private final float em;
        private boolean warning;

        Icon(Font font, int x, int y, int w, int h, float em, String label, String tip, Supplier<String> glyph,
             BooleanSupplier enabled, Runnable action) {
            super(font, x, w, label, label + ". " + tip);
            setY(y);
            setHeight(h);
            this.em = em;
            this.glyph = glyph;
            this.enabled = enabled;
            this.action = action;
        }

        void describe(String label, String hint, boolean warning) {
            super.label = label;
            super.tip = label + ". " + hint;
            this.warning = warning;
            setMessage(Component.literal(label));
        }

        private boolean activate() {
            if (!enabled.getAsBoolean()) return true;
            click();
            action.run();
            return true;
        }

        @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
            return event.button() == InputConstants.MOUSE_BUTTON_LEFT && over(event.x(), event.y()) && activate();
        }

        @Override public boolean keyPressed(KeyEvent event) { return isFocused() && event.isSelection() && activate(); }

        @Override protected void updateWidgetNarration(NarrationElementOutput out) { narrate(out, enabled.getAsBoolean() ? "Button" : "Unavailable"); }

        @Override protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
            begin(g, mx, my);
            boolean usable = enabled.getAsBoolean(), lit = usable && (over(mx, my) || isFocused());
            MaterialIconRenderer.drawIcon(g, font, IconCatalog.glyph(glyph.get()), getX() + getWidth() / 2f, getY() + getHeight() / 2f, em,
                    MaterialSurface.color(warning ? ThemeToken.SEMANTIC_WARNING : !usable ? ThemeToken.ON_BACKGROUND_MUTED : isFocused() ? ThemeToken.ACCENT
                            : lit ? ThemeToken.ON_SURFACE : ThemeToken.ON_BACKGROUND_SECONDARY));
        }
    }
}
