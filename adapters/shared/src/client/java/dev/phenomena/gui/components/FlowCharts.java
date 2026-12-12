package dev.phenomena.gui.components;

import static dev.phenomena.gui.components.Blocks.*;

import dev.phenomena.analytics.Format;
import dev.phenomena.analytics.ReachDistribution;
import dev.phenomena.gui.pixel.Pixel;
import dev.phenomena.gui.theme.Theme;
import java.util.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Reach and jump-reset charts. Data is prepared at build time; rendering maps numbers to pixels.
 * Green marks the target or candidate window, blue values outside it, grey anything further.
 */
public final class FlowCharts {
  private FlowCharts() {}

  static final int LOCAL = Theme.SERIES_1, GOOD = Theme.SERIES_3, NEUTRAL = 0xFF8A949A;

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
        int right = Math.max(bx + 1, next - 1);
        int total = data.count(i), within = data.within(i);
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
          tooltip(this, i, descriptions[i], bx, py, next - bx, ph + 1);
        }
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

  // ---- jump offset strip --------------------------------------------------------------------

  /**
   * Signed tick offsets (jump minus attributed incoming hit) from -10 to +10. Each incoming hit
   * with a nearby actual jump is one dot stacked in its tick column; the candidate window is shaded
   * and the same-tick column outlined. Offsets beyond the range sit on the edge columns.
   */
  public static final class OffsetStrip implements Blocks.Block {
    public static final int RANGE = 10;
    private final int[] counts = new int[2 * RANGE + 1];
    private final int window, max;
    @Override public List<String> narration() {
      var lines = new ArrayList<String>();
      lines.add("Jump candidates around incoming damage. Candidate window plus or minus "
          + window + " ticks. This does not prove knockback cancellation.");
      for (int i = 0; i < counts.length; i++) if (counts[i] > 0)
        lines.add((i == 0 ? "At most " : i == counts.length - 1 ? "At least " : "")
            + (i - RANGE) + " ticks: " + counts[i] + " candidates.");
      return lines;
    }

    public OffsetStrip(List<Long> offsets, int window) {
      this.window = window;
      int m = 0;
      for (long o : offsets) {
        int k = (int) Math.max(-RANGE, Math.min(RANGE, o)) + RANGE;
        m = Math.max(m, ++counts[k]);
      }
      max = m;
    }

    @Override
    public void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
      var f = font();
      int px = x + 4, py = y + 4, pw = w - 8, ph = h - 32;
      double slot = pw / (double) counts.length;
      int w0 = px + (int) Math.round((RANGE - window) * slot);
      int w1 = px + (int) Math.round((RANGE + window + 1) * slot);
      Pixel.fillLogical(g, w0, py, w1, py + ph, Theme.alpha(GOOD, 0x28));
      int c0 = px + (int) Math.round(RANGE * slot);
      Pixel.outline(g, c0, py, Math.max(2, (int) Math.round(slot)), ph, 0, 1, GOOD); // square chrome (DESIGN_LANGUAGE 5.1)
      Pixel.fillLogical(g, px, py + ph, px + pw, py + ph + 1, Theme.BORDER());
      int dot = Math.max(2, Math.min(5, (int) (slot / 2)));
      for (int i = 0; i < counts.length; i++) {
        int cx = px + (int) Math.round((i + .5) * slot);
        int per = Math.max(1, (ph - 2) / (dot + 1));
        for (int k = 0; k < counts[i] && k < per; k++) {
          int cy = py + ph - 2 - k * (dot + 1);
          int offset = i - RANGE;
          int color = offset == 0 ? GOOD : Math.abs(offset) <= window ? LOCAL : NEUTRAL;
          Pixel.fillLogical(g, cx - dot / 2, cy - dot, cx - dot / 2 + dot, cy, color);
        }
        if (hover(mx, my, px + (int) Math.round(i * slot), py, (int) Math.ceil(slot), ph + 1)) {
          int offset = i - RANGE;
          String hover =
              (offset == -RANGE ? "<= " : offset == RANGE ? ">= " : "")
                  + (offset > 0 ? "+" : "")
                  + offset
                  + " ticks: "
                  + counts[i]
                  + (offset == 0
                      ? " (same tick: ideal-timing candidate)"
                      : Math.abs(offset) <= window ? " (attempt candidate)" : " (outside window)");
          tooltip(this, i, hover, px + (int) Math.round(i * slot), py, (int) Math.ceil(slot), ph + 1);
        }
      }
      for (int o : new int[] {-RANGE, -window, 0, window, RANGE}) {
        String l = (o > 0 ? "+" : "") + o;
        int lx = px + (int) Math.round((o + RANGE + .5) * slot);
        g.text(f, caption(l), lx - captionWidth(f, l) / 2, captionY(f, py + ph + 3, -1), Theme.DIM(), false);
      }
      String unit = "jump tick minus incoming-hit tick (early is negative)";
      g.text(f, caption(fitCaption(f, unit, pw)), px, captionY(f, py + ph + 14, -1), Theme.DIM(), false);
      if (max == 0) emptyState(g, px, py, pw, ph, "No actual jumps near attributed incoming hits");
    }
  }
}
