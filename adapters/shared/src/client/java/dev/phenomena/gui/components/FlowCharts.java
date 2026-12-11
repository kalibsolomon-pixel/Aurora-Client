package dev.phenomena.gui.components;

import static dev.phenomena.gui.components.Blocks.*;

import dev.phenomena.analytics.Format;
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

  /**
   * Eligible confirmed-hit reach in 0.05-block bins between 2.0 and 4.0 blocks, plus open-ended
   * edge bins. The configured target window is shaded and the target is a vertical line; bars in
   * the window are green and every bar shows its count on hover.
   */
  public static final class ReachHistogram implements Blocks.Block {
    public static final double LO = 2, HI = 4, BIN = .05;
    private final int[] bins;
    private final double target, tolerance;
    private final int max, total;
    @Override public List<String> narration() {
      var lines = new ArrayList<String>();
      lines.add("Reach distribution: " + total + " eligible confirmed hits. Target "
          + Format.number(target, 2) + " blocks, tolerance " + Format.number(tolerance, 2)
          + ". Reach is client geometry, not a server verdict.");
      for (int i = 0; i < bins.length; i++) if (bins[i] > 0) lines.add(range(i, bins.length) + ": " + bins[i] + " hits.");
      return lines;
    }

    public ReachHistogram(double[] values, double target, double tolerance) {
      int n = (int) Math.round((HI - LO) / BIN) + 2;
      bins = new int[n];
      for (double v : values) bins[bin(v)]++;
      int m = 0;
      for (int b : bins) m = Math.max(m, b);
      max = m;
      total = values.length;
      this.target = target;
      this.tolerance = tolerance;
    }

    static int bin(double v) {
      if (v < LO) return 0;
      if (v >= HI) return (int) Math.round((HI - LO) / BIN) + 1;
      return 1 + (int) Math.floor((v - LO) / BIN + 1e-9);
    }

    static String range(int i, int n) {
      if (i == 0) return "< " + Format.number(LO, 2) + " blocks";
      if (i == n - 1) return ">= " + Format.number(HI, 2) + " blocks";
      double a = LO + (i - 1) * BIN;
      return Format.number(a, 2) + "-" + Format.number(a + BIN, 2) + " blocks";
    }

    @Override
    public void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
      var f = font();
      String top = Integer.toString(Math.max(1, max));
      int gutter = captionWidth(f, top) + 6;
      int px = x + gutter, py = y + 4, pw = w - gutter - 2, ph = h - 32;
      int n = bins.length;
      double slot = pw / (double) n;
      // Shaded window
      double a = target - tolerance, b = target + tolerance;
      int wx0 = px + (int) Math.round(xOf(a) * slot), wx1 = px + (int) Math.round(xOf(b) * slot);
      Pixel.fillLogical(g, wx0, py, Math.max(wx0 + 1, wx1), py + ph, Theme.alpha(GOOD, 0x30));
      Pixel.fillLogical(g, px, py + ph, px + pw, py + ph + 1, Theme.BORDER());
      g.text(f, caption(top), px - 4 - captionWidth(f, top), captionY(f, py - 3, 0), Theme.DIM(), false);
      g.text(f, caption("0"), px - 4 - captionWidth(f, "0"), captionY(f, py + ph - 4, 0), Theme.DIM(), false);
      for (int i = 0; i < n; i++) {
        int bx = px + (int) Math.round(i * slot), bw = Math.max(1, (int) Math.round(slot) - 1);
        int bh = max == 0 ? 0 : (int) Math.round((ph - 2) * bins[i] / (double) max);
        double mid = i == 0 ? LO - BIN : i == n - 1 ? HI + BIN : LO + (i - .5) * BIN;
        boolean in = Math.abs(mid - target) <= tolerance + 1e-9;
        if (bins[i] > 0) Pixel.fillLogical(g, bx, py + ph - bh, bx + bw, py + ph, in ? GOOD : LOCAL);
        if (hover(mx, my, bx, py, bw + 1, ph + 1))
          tooltip(this, i, range(i, n) + ": " + bins[i] + (in ? " (in target window)" : ""), bx, py, bw + 1, ph + 1);
      }
      int tx = px + (int) Math.round(xOf(target) * slot);
      Pixel.fillLogical(g, tx, py, tx + 1, py + ph, Theme.TEXT());
      // Axis labels every 0.5 blocks, in blocks.
      for (double v = LO; v <= HI + 1e-9; v += .5) {
        String l = Format.number(v, 1);
        int lx = px + (int) Math.round(xOf(v) * slot);
        g.text(f, caption(l), lx - captionWidth(f, l) / 2, captionY(f, py + ph + 3, -1), Theme.DIM(), false);
      }
      String unit = "reach (blocks, eye to hitbox)";
      int unitW = captionWidth(f, unit);
      g.text(f, caption(unit), px + pw - unitW, captionY(f, py + ph + 13, 0), Theme.DIM(), false);
      legend(
          g,
          px,
          py + ph + 13,
          px + pw - unitW - 8,
          new String[] {"In window", "Outside", "Target " + Format.number(target, 2) + " m"},
          new int[] {GOOD, LOCAL, Theme.TEXT()});
      if (total == 0) emptyState(g, px, py, pw, ph, "No eligible confirmed hits (ray contact)");
    }

    /** Slot coordinate (in bins) of a reach value. */
    private static double xOf(double v) {
      if (v < LO) return .5;
      if (v > HI) return (HI - LO) / BIN + 1.5;
      return 1 + (v - LO) / BIN;
    }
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
