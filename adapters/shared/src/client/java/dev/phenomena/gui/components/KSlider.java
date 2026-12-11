package dev.phenomena.gui.components;

import dev.phenomena.gui.pixel.Pixel;
import dev.phenomena.gui.theme.Theme;
import java.util.function.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.KeyEvent;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.network.chat.Component;

/** Vanilla slider (arrow keys, drag, narration) with stepping, formatting and viewport clipping. */
public final class KSlider extends AbstractSliderButton {
  public final String id;
  /** What the narrator says before the value; the visible setting label once placed in a row. */
  private String spoken;
  private final double min, max, step;
  private final DoubleFunction<String> format;
  private final DoubleConsumer setter;

  public KSlider(
      String id,
      double current,
      double min,
      double max,
      double step,
      DoubleFunction<String> format,
      DoubleConsumer setter) {
    super(0, 0, 100, 16, Component.empty(), max > min ? (clamp(current, min, max) - min) / (max - min) : 0);
    this.id = id;
    this.spoken = id;
    this.min = min;
    this.max = max;
    this.step = step;
    this.format = format;
    this.setter = setter;
    updateMessage();
  }

  private static double clamp(double v, double lo, double hi) {
    return Math.max(lo, Math.min(hi, v));
  }

  public double current() {
    double v = min + value * (max - min);
    if (step > 0) {
      double inv = Math.rint(1.0 / step);
      v = (step < 1.0 && inv >= 1.0 && Math.abs(inv * step - 1.0) < 1e-9)
          ? Math.round(v * inv) / inv
          : Math.round(v / step) * step;
    }
    return clamp(v, min, max);
  }

  /** Narrate under the visible label of the row that shows this slider. */
  public KSlider narrate(String label) {
    spoken = label;
    updateMessage();
    return this;
  }

  @Override
  protected void updateMessage() {
    setMessage(Component.literal(spoken + ": " + format.apply(current())));
  }

  @Override
  protected void applyValue() {
    setter.accept(current());
  }

  @Override
  public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
    if (!Viewport.contains(e.x(), e.y()) || e.x() < trackX() - KNOB_RESERVE) return false;
    return super.mouseClicked(e, doubleClick);
  }

  // Aurora's inline slider row (SettingRowLayout): the value right-aligned in its column, then a
  // bounded track whose knob ends a knob radius inside the control edge every switch ends on.
  private static final int KNOB_RESERVE = com.aurora.client.ui.util.SettingRowLayout.KNOB_RESERVE,
      VALUE_W = com.aurora.client.ui.util.SettingRowLayout.VALUE_W, GAP = 8;
  /** The width a setting row gives a slider: value column, gap and a full-length track. */
  public static final int ROW_W =
      VALUE_W + GAP + 2 * KNOB_RESERVE + com.aurora.client.ui.util.SettingRowLayout.TRACK_W;

  private int trackWidth() {
    int steps = step > 0 ? (int) Math.round((max - min) / step) : 0;
    int cap = com.aurora.client.ui.util.SettingRowLayout.trackWidth(steps);
    return Math.max(20, Math.min(cap, width - VALUE_W - GAP - 2 * KNOB_RESERVE));
  }

  private int trackX() { return getRight() - KNOB_RESERVE - trackWidth(); }

  private void fromMouse(MouseButtonEvent event) {
    setValue((event.x() - trackX()) / trackWidth());
  }

  @Override public void onClick(MouseButtonEvent event, boolean doubleClick) { fromMouse(event); }
  @Override protected void onDrag(MouseButtonEvent event, double dx, double dy) { fromMouse(event); }

  @Override public boolean keyPressed(KeyEvent event) {
    if (!active || !isFocused()) return false;
    int direction = switch (event.key()) {
      case InputConstants.KEY_LEFT, InputConstants.KEY_DOWN -> -1;
      case InputConstants.KEY_RIGHT, InputConstants.KEY_UP -> 1;
      default -> 0;
    };
    if (direction == 0) return super.keyPressed(event);
    setValue((current() + direction * step - min) / (max - min));
    return true;
  }

  @Override
  public boolean isMouseOver(double x, double y) {
    return Viewport.contains(x, y) && super.isMouseOver(x, y);
  }

  @Override
  public void extractWidgetRenderState(GuiGraphicsExtractor g, int mx, int my, float d) {
    if (painter == null) painter = new com.aurora.client.ui.component.Slider(() -> value, v -> {}, 0, 1, 0).canonicalStates();
    painter.disabled(!active).focusedVisual(KButton.keyboardFocus(this));
    int trackX = trackX();
    painter.render(g, trackX, getY(), trackWidth(), height, mx, my);
    var font = Minecraft.getInstance().font;
    int valueRight = trackX - KNOB_RESERVE - GAP;
    String text = KButton.fit(font, format.apply(current()), Math.max(0, valueRight - getX()));
    g.text(font, text, valueRight - font.width(text), getY() + (height - 8) / 2, Theme.TEXT(), false);
  }

  private com.aurora.client.ui.component.Slider painter;

  private long hoverSince;
}
