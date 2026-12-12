package dev.phenomena.gui.components;

import static dev.phenomena.gui.components.Blocks.*;

import dev.phenomena.analytics.Format;
import dev.phenomena.analytics.JumpTiming;
import dev.phenomena.analytics.ReachDistribution;
import dev.phenomena.gui.pixel.Pixel;
import dev.phenomena.gui.theme.Theme;
import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Reach and jump-reset charts. Data is prepared at build time; rendering maps numbers to pixels.
 * Green marks values inside the saved window and blue those outside it.
 */
public final class FlowCharts {
  private FlowCharts() {}

  static final int LOCAL = Theme.SERIES_1, GOOD = Theme.SERIES_3;

  /**
   * One legend row ending at {@code right}: a label that does not fit ends in a bounded ellipsis
   * and entries with no room left are omitted (charts narrate their full state names).
   */
  static void legend(
      GuiGraphicsExtractor g, int x, int y, int right, String[] names, int[] colors) {
    var f = font();
    int lx = x;
    for (int i = 0; i < names.length; i++) {
      if (lx + 9 + captionWidth(f, "...") > right) break;
      String name = fitCaption(f, names[i], right - lx - 9);
      Pixel.fillLogical(g, lx, y + 1, lx + 6, y + 7, colors[i]);
      g.text(f, caption(name), lx + 9, captionY(f, y, 0), Theme.MUTED(), false);
      lx += captionWidth(f, name) + 20;
    }
  }

  static void emptyState(GuiGraphicsExtractor g, int px, int py, int pw, int ph, String text) {
    var f = font();
    String e = KButton.fit(f, text, pw - 8);
    g.text(f, e, px + (pw - f.width(e)) / 2, py + ph / 2 - 4, Theme.MUTED(), false);
  }

  // ---- reach histogram --------------------------------------------------------------------

  /** Each bar splits its actual hit counts. A guide line only makes sense for a shared target. */
  public static final class ReachHistogram implements Blocks.Block {
    private static final double LO = ReachDistribution.LOW, HI = ReachDistribution.HIGH, BIN = ReachDistribution.STEP;
    private static final int N = ReachDistribution.BINS;
    private final ReachDistribution data;
    private final int max;
    private final String[] descriptions = new String[N];
    private final String[] labels = new String[5];
    private final String[] legendNames;
    private final int[] legendColors;
    private final String top;
    private final boolean guide, grid;

    public ReachHistogram(ReachDistribution data, boolean grid) {
      this.data = data;
      this.grid = grid;
      max = Math.max(1, data.peak());
      top = Integer.toString(max);
      guide = data.target() >= LO && data.target() <= HI;
      legendNames = guide ? new String[] {"In window", "Outside", "Target " + Format.number(data.target(), 2) + " m"}
          : new String[] {"In window", "Outside"};
      legendColors = new int[] {GOOD, LOCAL, Theme.TEXT()};
      for (int i = 0; i < labels.length; i++) labels[i] = Format.number(LO + .5 * i, 1);
      for (int i = 0; i < N; i++) {
        double start = LO + (i - 1) * BIN;
        String range = i == 0 ? "Under 2 m" : i == N - 1 ? "4 m or more"
            : Format.number(start, 2) + "–" + Format.number(start + BIN, 2) + " m";
        int count = data.count(i);
        descriptions[i] = range + " · " + count + (count == 1 ? " hit" : " hits")
            + (count == 0 ? "" : " · " + data.within(i) + " in window");
      }
    }

    @Override public List<String> narration() {
      var lines = new ArrayList<String>();
      lines.add("Reach distribution. " + data.within() + " of " + data.count() + " eligible hits in range. "
          + (data.mixed() ? "Targets vary by recording." : "Target " + Format.number(data.target(), 2)
              + " blocks, tolerance " + Format.number(data.tolerance(), 2) + "."));
      for (int i = 0; i < N; i++) if (data.count(i) > 0) lines.add(descriptions[i]);
      return lines;
    }

    @Override
    public void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
      var f = font();
      int gutter = captionWidth(f, top) + 6;
      int px = x + gutter + 3, py = y + 4, pw = w - gutter - 10, ph = h - 32;
      double slot = pw / (double) N;
      com.aurora.client.ui.component.MaterialSurface.inset(g, px - 2, py - 3, pw + 4, ph + 5, Theme.radiusSmall(), false);
      if (grid) {
        for (int i = 1; i <= 3; i++) {
          int gx = px + (int) Math.round(xOf(LO + .5 * i) * slot);
          Pixel.fillLogical(g, gx, py, gx + 1, py + ph, Theme.GRID());
        }
      }
      if (guide) {
        double target = data.target(), tolerance = data.tolerance();
        int left = px + (int) Math.round(xOf(Math.max(LO, target - tolerance)) * slot);
        int right = px + (int) Math.round(xOf(Math.min(HI, target + tolerance)) * slot);
        Pixel.fillLogical(g, left, py, Math.max(left + 1, right), py + ph, Theme.alpha(GOOD, 0x30));
      }
      Pixel.fillLogical(g, px, py + ph, px + pw, py + ph + 1, Theme.BORDER());
      g.text(f, caption(top), px - 4 - captionWidth(f, top), captionY(f, py - 3, 0), Theme.DIM(), false);
      g.text(f, caption("0"), px - 4 - captionWidth(f, "0"), captionY(f, py + ph - 4, 0), Theme.DIM(), false);
      for (int i = 0; i < N; i++) {
        int bx = px + (int) Math.round(i * slot);
        int next = px + (int) Math.round((i + 1) * slot);
        splitBar(g, this, i, descriptions[i], bx, next, py, ph, mx, my, data.count(i), data.within(i), max);
      }
      if (guide) {
        int tx = px + (int) Math.round(xOf(data.target()) * slot);
        Pixel.fillLogical(g, tx, py, tx + 1, py + ph, Theme.TEXT());
      }
      for (int i = 0; i < labels.length; i++) {
        int lx = px + (int) Math.round(xOf(LO + .5 * i) * slot);
        g.text(f, caption(labels[i]), lx - captionWidth(f, labels[i]) / 2, captionY(f, py + ph + 3, -1), Theme.DIM(), false);
      }
      String unit = data.mixed() ? "Targets vary by recording" : "Eye to hitbox (m)";
      int unitW = captionWidth(f, unit);
      boolean fits = pw >= unitW + 12 + captionWidth(f, "In window") + captionWidth(f, "Outside") + 52;
      if (fits) g.text(f, caption(unit), px + pw - unitW, captionY(f, py + ph + 13, 0), Theme.DIM(), false);
      legend(g, px, py + ph + 13, px + pw - (fits ? unitW + 8 : 0), legendNames, legendColors);
    }

    private static double xOf(double v) { return 1 + (v - LO) / BIN; }
  }

  /** A nonempty slice always gets at least one pixel, including in a mixed column. */
  private static void splitBar(GuiGraphicsExtractor g, Block owner, int i, String description,
      int bx, int next, int py, int ph, int mx, int my, int total, int within, int max) {
    int right = Math.max(bx + 1, next - 1);
    if (total > 0) {
      int min = within > 0 && within < total ? 2 : 1;
      int bh = Math.max(min, (int) Math.round((ph - 2.0) * total / max));
      int good = within == 0 ? 0 : within == total ? bh
          : Math.clamp(Math.round(bh * (double) within / total), 1, bh - 1);
      if (good < bh) Pixel.fillLogical(g, bx, py + ph - bh, right, py + ph - good, LOCAL);
      if (good > 0) Pixel.fillLogical(g, bx, py + ph - good, right, py + ph, GOOD);
    }
    if (hover(mx, my, bx, py, next - bx, ph + 1)) {
      Pixel.outline(g, bx, py, right - bx, ph, 0, 1, Theme.alpha(Theme.TEXT(), 0x90));
      tooltip(owner, i, description, bx, py, next - bx, ph + 1);
    }
  }

  /** All 41 possible tick offsets, with counts scaled to the busiest tick. */
  public static final class OffsetStrip implements Blocks.Block {
    private static final int RANGE = JumpTiming.LIMIT;
    private static final int N = RANGE * 2 + 1;
    private static final String[] AXIS = {"−20", "−10", "0", "+10", "+20"};
    private static final String[] LEGEND = {"In window", "Outside"};
    private static final int[] COLORS = {GOOD, LOCAL};
    private final JumpTiming data;
    private final String[] descriptions = new String[N];
    private final String top, unit;

    public OffsetStrip(JumpTiming data) {
      this.data = data;
      top = Integer.toString(data.peak());
      unit = data.mixed() ? "Window varies by recording"
          : data.window() == 0 ? "Same tick only" : "Window ±" + data.window() + " ticks";
      for (int tick = -RANGE; tick <= RANGE; tick++) {
        int hits = data.count(tick);
        String when = tick == 0 ? "Same tick" : Math.abs(tick) + (Math.abs(tick) == 1 ? " tick" : " ticks")
            + (tick < 0 ? " early" : " late");
        descriptions[tick + RANGE] = when + " · " + hits + (hits == 1 ? " hit" : " hits")
            + (hits == 0 ? "" : " · " + data.candidates(tick) + " in window");
      }
    }

    @Override public List<String> narration() {
      var lines = new ArrayList<String>();
      lines.add("Jump timing relative to incoming hits. " + unit + ". Timing alone cannot confirm a reset.");
      for (int i = 0; i < N; i++) if (data.count(i - RANGE) > 0) lines.add(descriptions[i]);
      return lines;
    }

    @Override
    public void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
      var f = font();
      int gutter = captionWidth(f, top) + 6;
      int px = x + gutter + 3, py = y + 4, pw = w - gutter - 14, ph = h - 32;
      double slot = pw / (double) N;
      com.aurora.client.ui.component.MaterialSurface.inset(g, px - 2, py - 3, pw + 4, ph + 5, Theme.radiusSmall(), false);
      if (data.window() >= 0 && data.window() <= RANGE) {
        int start = px + (int) Math.round((RANGE - data.window()) * slot);
        int end = px + (int) Math.round((RANGE + data.window() + 1) * slot);
        Pixel.fillLogical(g, start, py, end, py + ph, Theme.alpha(GOOD, 0x30));
      }
      Pixel.fillLogical(g, px, py + ph, px + pw, py + ph + 1, Theme.BORDER());
      g.text(f, caption(top), px - 4 - captionWidth(f, top), captionY(f, py - 3, 0), Theme.DIM(), false);
      g.text(f, caption("0"), px - 4 - captionWidth(f, "0"), captionY(f, py + ph - 4, 0), Theme.DIM(), false);
      for (int i = 0; i < N; i++) {
        int bx = px + (int) Math.round(i * slot);
        int next = px + (int) Math.round((i + 1) * slot);
        splitBar(g, this, i, descriptions[i], bx, next, py, ph, mx, my,
            data.count(i - RANGE), data.candidates(i - RANGE), data.peak());
      }
      for (int i = 0; i < AXIS.length; i++) {
        int lx = px + (int) Math.round((10 * i + .5) * slot);
        g.text(f, caption(AXIS[i]), lx - captionWidth(f, AXIS[i]) / 2, captionY(f, py + ph + 3, -1), Theme.DIM(), false);
      }
      int unitW = captionWidth(f, unit);
      boolean fits = pw >= unitW + captionWidth(f, LEGEND[0]) + captionWidth(f, LEGEND[1]) + 60;
      if (fits) g.text(f, caption(unit), px + pw - unitW, captionY(f, py + ph + 13, 0), Theme.DIM(), false);
      legend(g, px, py + ph + 13, px + pw - (fits ? unitW + 8 : 0), LEGEND, COLORS);
    }
  }
}
