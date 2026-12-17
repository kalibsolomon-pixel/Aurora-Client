package dev.phenomena.gui.components;

import com.aurora.client.memory.MemoryTimelineView;
import com.aurora.client.screen.IconCatalog;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.util.MaterialIconRenderer;
import dev.phenomena.gui.ui.Layout;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.UiLayerCache;
import dev.phenomena.gui.ui.PlotPoints;
import dev.phenomena.gui.ui.TrendLine;
import dev.phenomena.analytics.Format;
import dev.phenomena.gui.pixel.Pixel;
import dev.phenomena.gui.theme.Theme;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/**
 * Content blocks and charts. Data is prepared once when a page is built; render
 * methods only map prepared numbers to pixels and allocate nothing per frame beyond tooltips.
 */
public final class Blocks {
  private Blocks() {}

  /** A positioned renderer inside the scroll content. */
  public interface Block {
    void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my);
    default void close() {}
    default List<String> narration() { return List.of(); }
    /** True when {@link #narration()} reflects live state and must be re-read on every use. */
    default boolean liveNarration() { return false; }
  }

  public static void panel(GuiGraphicsExtractor g, int x, int y, int w, int h) {
    MaterialSurface.cached(g, x, y, w, h, 7, Theme.mix(Theme.SURFACE(), Theme.TEXT(), .055),
        Theme.BORDER_SOFT(), 0, false);
  }

  static Font font() {
    return Minecraft.getInstance().font;
  }

  // Supporting text (axis labels, qualifiers, explanations) is a caption, one size step below
  // body text (Aurora design language section 4.1).
  static Component caption(String s) {
    return AuroraFontRenderer.caption(s);
  }

  static int captionWidth(Font f, String s) {
    return AuroraFontRenderer.captionWidth(f, s);
  }

  static String fitCaption(Font f, String s, int w) {
    return AuroraFontRenderer.ellipsizeCaption(f, s, w);
  }

  /** Caption origin standing in for body text at {@code bodyY}: -1 top, 0 centre, 1 baseline. */
  static int captionY(Font f, int bodyY, int edge) {
    return AuroraFontRenderer.captionY(f, bodyY, edge);
  }

  /** Line pitch of wrapped caption paragraphs: the caption raster plus two, as body text's 10 is 8 plus two. */
  public static int captionPitch() {
    return AuroraFontRenderer.captionLineHeight(font()) + 1;
  }

  static boolean hover(int mx, int my, int x, int y, int w, int h) {
    return mx >= x && mx < x + w && my >= y && my < y + h && Viewport.contains(mx, my);
  }

  static void tooltip(Object key, String text, int x, int y, int w, int h) {
    com.aurora.client.ui.component.TooltipPresenter.offer(key, text, x, y, w, h);
  }

  static void tooltip(Object key, int part, String text, int x, int y, int w, int h) {
    com.aurora.client.ui.component.TooltipPresenter.offer(key, part, text, x, y, w, h);
  }

  /** One-logical-pixel antialiased line at device resolution (chart segments). */
  static void line(GuiGraphicsExtractor g, float x0, float y0, float x1, float y1, int color) {
    Pixel.line(g, x0, y0, x1, y1, 1, color);
  }

  // ---- text ----------------------------------------------------------------

  // A fractional scissor can include the first pixels beyond its logical bottom.
  // Never submit the first hidden line. A line already crossing the edge still scrolls normally.
  private static boolean belowViewport(int y) {
    var view = Viewport.get();
    return view != null && y >= view.bottom();
  }

  /** Wrapped caption paragraph; height is fixed at build time from the content width. */
  public static final class Text implements Block {
    private final String text;
    private final List<String> lines;
    private final int color, pitch;

    public Text(String text, int width, int color) {
      this.text = text;
      this.lines = TextLayout.captionLines(font(), text, Math.max(20, width));
      this.color = color;
      this.pitch = captionPitch();
    }

    public int height() {
      return lines.size() * pitch;
    }
    @Override public List<String> narration() { return List.of(text); }

    @Override
    public void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
      for (int i = 0; i < lines.size() && !belowViewport(y + i * pitch); i++)
        g.text(font(), caption(lines.get(i)), x, y + i * pitch, color, false);
    }
  }

  /** Explanatory note with a subtle left rule. */
  public static final class Note implements Block {
    private final String text;
    private final List<String> lines;
    private final int rule, pitch;

    public Note(String text, int width, int rule) {
      this.text = text;
      this.lines = TextLayout.captionLines(font(), text, Math.max(20, width));
      this.rule = rule;
      this.pitch = captionPitch();
    }

    public int height() {
      return lines.size() * pitch;
    }
    @Override public List<String> narration() { return List.of(text); }

    @Override
    public void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
      // A group's explanation is muted text at the row indent, with no box or left indicator bar
      // (DESIGN_LANGUAGE sections 12.4 and 7.3; polish sweep 2026-12-11). A non-neutral rule
      // colour still tints the text, so a warning note keeps its meaning.
      int ink = rule == Theme.BORDER() ? Theme.MUTED() : rule;
      for (int i = 0; i < lines.size() && !belowViewport(y + i * pitch); i++)
        g.text(font(), caption(lines.get(i)), x, y + i * pitch, ink, false);
    }
  }

  /** Section heading inside the content area. */
  public static final class Heading implements Block {
    private final String text, right;

    public Heading(String text, String right) {
      this.text = text;
      this.right = right;
    }
    @Override public List<String> narration() {
      return List.of(text + (right == null || right.isBlank() ? "" : ". " + right));
    }

    @Override
    public void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
      var f = font();
      var role = AuroraFontRenderer.Role.HEADING;
      var title = AuroraFontRenderer.role(AuroraFontRenderer.ellipsizeRole(f, text, w, role), role);
      g.text(f, title, x, y + 2, Theme.accent(), false);
      int tw = f.width(title) + 6;
      if (right != null && !right.isEmpty()) {
        String r = fitCaption(f, right, Math.max(0, w - tw - 10));
        int rw = captionWidth(f, r);
        g.text(f, caption(r), x + w - rw - 3, AuroraFontRenderer.captionBaseline(f, y + 2, AuroraFontRenderer.Role.HEADING),
            Theme.DIM(), false);
      }
    }
  }

  // ---- live status lines ---------------------------------------------------

  /**
   * Live one-line status rows. A row too long for the column ends in a bounded ellipsis; its full
   * text is on hover, in the keyboard readout and in narration, which are re-read every use.
   */
  public static final class Lines implements Block {
    private final int pitch = AuroraFontRenderer.linePitch(font()) + 5;
    private final java.util.function.Supplier<List<String>> lines;
    private List<String> previous;
    private int previousWidth;
    private record Field(String key, String value, int offset, boolean clipped) {}
    private final List<Field> fields = new ArrayList<>();

    public Lines(java.util.function.Supplier<List<String>> lines) {
      this.lines = lines;
    }

    public int pitch() { return pitch; }

    @Override public List<String> narration() { return lines.get(); }
    @Override public boolean liveNarration() { return true; }

    @Override
    public void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
      var f = font();
      var current = lines.get();
      if (previous != current || previousWidth != w) {
        previous = current;
        previousWidth = w;
        fields.clear();
        for (String line : current) {
          int split = line.indexOf(": ");
          String key = split < 0 ? "" : line.substring(0, split);
          String value = split < 0 ? line : line.substring(split + 2);
          String shown = KButton.fit(f, value, Math.max(0, w - f.width(key) - 10));
          fields.add(new Field(key, shown, w - f.width(shown), !shown.equals(value)));
        }
      }
      for (int i = 0; i < fields.size() && !belowViewport(y + i * pitch); i++) {
        var field = fields.get(i);
        int top = y + i * pitch;
        g.text(f, field.key(), x, top, Theme.TEXT(), false);
        g.text(f, field.value(), x + field.offset(), top, Theme.MUTED(), false);
        if (field.clipped() && hover(mx, my, x, top, w, pitch))
          tooltip(this, i, current.get(i), x, top, w, pitch);
      }
    }
  }

  // ---- stat cards ----------------------------------------------------------

  public record Stat(String label, String value, String caption, String help, String destination, Runnable open) {
    public Stat(String label, String value, String caption, String help) {
      this(label, value, caption, help, null, null);
    }
  }

  /** Responsive grid of stat cards: label, prominent value, short qualifier. */
  public static final class StatGrid implements Block {
    public static final int GAP = 6;
    private static final String ARROW = IconCatalog.glyph("chevron_right");
    private record Card(Layout.Rect bounds, Stat stat, String label, Component value, Component note) {}
    private final List<Card> cards;
    private final List<String> descriptions;
    private final int columns, cardH;

    public StatGrid(List<Stat> stats, int columns, boolean compact, int width) {
      this.columns = Math.max(1, columns);
      this.cardH = cardHeight(compact);
      this.descriptions = stats.stream().map(StatGrid::describe).toList();
      this.cards = new ArrayList<>(stats.size());
      var f = font();
      var heading = AuroraFontRenderer.Role.TITLE;
      for (var s : stats) {
        var box = Layout.statCard(cards.size(), this.columns, width, cardH, GAP);
        int textW = box.w() - 18;
        cards.add(new Card(box, s, KButton.fit(f, s.label(), textW - (s.open() == null ? 0 : 11)),
            AuroraFontRenderer.role(AuroraFontRenderer.ellipsizeRole(f, s.value(), textW, heading), heading),
            s.caption() == null ? null : caption(fitCaption(f, s.caption(), textW))));
      }
    }

    public int columns() { return columns; }
    Layout.Rect bounds(int index) { return cards.get(index).bounds(); }
    int indexAt(double x, double y) {
      for (int i = 0; i < cards.size(); i++) if (bounds(i).contains(x, y)) return i;
      return -1;
    }

    boolean open(int index) {
      var action = cards.get(index).stat().open();
      if (action == null) return false;
      action.run();
      return true;
    }

    @Override public List<String> narration() { return descriptions; }

    /** One sentence per card for hover, keyboard readout and narrator: label, value (caption). help */
    static String describe(Stat s) {
      return s.label() + ": " + s.value()
          + (s.caption() == null || s.caption().isEmpty() ? "" : " (" + s.caption() + ")")
          + "." + (s.open() == null ? "" : " Open " + s.destination() + " with Enter or click.")
          + (s.help() == null || s.help().isEmpty() ? "" : " " + s.help());
    }

    public static int cardHeight(boolean compact) {
      return compact ? 48 : 56;
    }

    public static int height(int count, int columns, boolean compact) {
      int rows = (count + columns - 1) / Math.max(1, columns);
      return rows * cardHeight(compact) + Math.max(0, rows - 1) * GAP;
    }

    @Override
    public void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
      var f = font();
      int step = (cardH - 22) / 2;
      for (int i = 0; i < cards.size(); i++) {
        var card = cards.get(i);
        var box = card.bounds();
        int cx = x + box.x(), cy = y + box.y(), cw = box.w();
        boolean hov = hover(mx, my, cx, cy, cw, cardH);
        boolean link = card.stat().open() != null;
        if (link) {
          MaterialSurface.control(g, cx, cy, cw, cardH, 7, false, false, false, 0, 0);
          MaterialIconRenderer.drawIcon(g, f, ARROW, cx + cw - 10, cy + 12, 10,
              hov ? Theme.TEXT() : Theme.accent());
        } else {
          panel(g, cx, cy, cw, cardH);
        }
        g.text(f, card.label(), cx + 9, cy + 7, link && hov ? Theme.accent() : Theme.MUTED(), false);
        g.text(f, card.value(), cx + 9, cy + 6 + step,
            Format.NONE.equals(card.stat().value()) ? Theme.DIM() : Theme.TEXT(), false);
        if (card.note() != null)
          g.text(f, card.note(), cx + 9, captionY(f, cy + 7 + 2 * step, -1), Theme.MUTED(), false);
        if (hov) tooltip(this, i, descriptions.get(i), cx, cy, cw, cardH);
      }
    }
  }

  // ---- composition bar -----------------------------------------------------

  /** Horizontal part-to-whole bar with a legend; segments separated by a surface gap. */
  public static final class StackBar implements Block {
    private final String[] names;
    private final int[] values, colors;
    private final int total;
    private final String[] labels;
    private final Component[] legend;
    private int legendWidth = -1;

    public StackBar(String[] names, int[] values, int[] colors) {
      this.names = names;
      this.values = values;
      this.colors = colors;
      this.total = Arrays.stream(values).sum();
      labels = new String[values.length];
      legend = new Component[values.length];
      for (int i = 0; i < values.length; i++) labels[i] = names[i] + " " + values[i];
    }

    @Override public List<String> narration() {
      var lines = new ArrayList<String>();
      for (int i = 0; i < names.length; i++) lines.add(names[i] + ": " + values[i]
          + (total == 0 ? "" : ", " + Format.percent(100.0 * values[i] / total)));
      return lines;
    }

    @Override
    public void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
      var f = font();
      int barH = h < 24 && total > 0 ? 6 : 10;
      int legendY = y + (h < 24 ? 8 : 14);
      Pixel.rounded(g, x, y, w, barH, Theme.radiusSmall(), Theme.SURFACE_2());
      if (total == 0) {
        g.text(f, "No attempts recorded", x + 4, y + 1, Theme.DIM(), false);
        return;
      }
      int cx = x, cumulative = 0;
      for (int i = 0; i < values.length; i++) {
        if (values[i] == 0) continue;
        cumulative += values[i];
        int end = x + (int) Math.round((double) w * cumulative / total);
        int sw = end - cx;
        if (sw <= 0) continue;
        int segment = end == x + w ? sw : Math.max(1, sw - 2);
        Pixel.rounded(g, cx, y, segment, barH, Math.min(segment, barH) / 2f, colors[i]);
        if (hover(mx, my, cx, y, sw, barH))
          tooltip(
              this, i,
              names[i] + ": " + values[i] + " (" + Format.percent(100.0 * values[i] / total) + ")",
              cx, y, sw, barH);
        cx += sw;
      }
      int lx = x;
      for (int i = 0; i < names.length; i++) {
        int column = (w - (lx - x)) / (names.length - i);
        if (legendWidth != w) legend[i] = caption(fitCaption(f, labels[i], Math.max(0, column - 12)));
        Pixel.rounded(g, lx, legendY + 1, 6, 6, Theme.radiusSmall(), colors[i]);
        g.text(f, legend[i], lx + 9, captionY(f, legendY, 0), Theme.MUTED(), false);
        lx += column;
      }
      legendWidth = w;
    }
  }

  // ---- XY / trend chart ----------------------------------------------------

  public enum Mark {
    LINE,
    POINTS,
    HOLLOW
  }

  /** One series. xs may be null (index positions); NaN y values are gaps, never zeros. */
  public record Series(String name, double[] xs, double[] ys, int color, Mark mark) {}

  /**
   * Single-axis chart with fixed or data-driven bounds, recessive grid, min/mid/max y labels and a
   * crosshair tooltip on the nearest sample.
   */
  public static final class Chart implements Block {
    private final List<Series> series;
    private final String unit, xUnit, empty;
    private final String[] xLabels;
    private final String top, mid, bottom, middleX;
    private final UiLayerCache plot = new UiLayerCache();
    private java.util.function.IntConsumer openRecording;
    private java.util.function.IntFunction<String> recordingLabel;
    private int keySample = -1;
    private boolean keyboard;
    private int lastMouseX, lastMouseY;
    private String selectedValue, selectedDetail;
    public static final int TREND_HEADER = 15;
    private PlotPoints samples;
    private int insetX, plotWidth, plotHeight;
    private Replays replays;
    private double selectedTime = Double.NaN, selectedReach = Double.NaN;

    public Chart selectedAttack(double time, double reach) {
      selectedTime = time;
      selectedReach = reach;
      return this;
    }
    private Series tipSeries;
    private int tipSample = -1;
    private String tip;
    private boolean playable;

    /** An optional link from each scatter sample to the corresponding replay shortcut. */
    public interface Replays {
      int find(int group, int sample);
      boolean playable(int index);
      void open(int index);
    }

    public Chart replays(Replays links) {
      replays = links;
      return this;
    }

    public Chart recordings(java.util.function.IntFunction<String> label, java.util.function.IntConsumer open) {
      recordingLabel = label;
      openRecording = open;
      return this;
    }

    void keyboard(boolean focused, int mx, int my) {
      if (!focused || mx != lastMouseX || my != lastMouseY) keyboard = false;
      lastMouseX = mx;
      lastMouseY = my;
    }

    boolean moveRecording(int direction) {
      if (openRecording == null || !hasData) return false;
      keyboard = true;
      keySample = TrendLine.step(series.getFirst().ys(), keySample, direction);
      return true;
    }

    String focusedRecording() {
      if (keySample < 0 || !keyboard) return null;
      var metric = series.getFirst();
      return metric.name() + " · " + recordingLabel.apply(keySample) + " · " + value(metric.ys()[keySample])
          + ". Press Enter to open this recording.";
    }

    boolean activateRecording() {
      if (openRecording == null || keySample < 0 || !keyboard) return false;
      openRecording.accept(keySample);
      return true;
    }

    void click(int x, int y) {
      if (samples == null || replays == null && openRecording == null) return;
      int px = x - insetX, py = y - 4 - (openRecording == null ? 0 : TREND_HEADER);
      if (px < 0 || py < 0 || px >= plotWidth || py >= plotHeight) return;
      if (openRecording != null) {
        int point = samples.nearestColumn(px);
        if (point >= 0) openRecording.accept(samples.sample(point));
        return;
      }
      int point = samples.nearest(px, py);
      if (point < 0) return;
      int group = samples.series(point);
      int index = replays.find(group, samples.sample(point));
      if (index >= 0) replays.open(index);
    }

    private final double yMin, yMax, xMin, xMax;
    private final boolean grid, points, zeroLine, timed;
    private final boolean hasData;
    @Override public List<String> narration() {
      var lines = new ArrayList<String>();
      for (var s : series) {
        var finite = Arrays.stream(s.ys()).filter(Double::isFinite).summaryStatistics();
        lines.add(finite.getCount() == 0 ? s.name() + ": " + empty
            : s.name() + ": " + finite.getCount() + " samples. Minimum "
                + Format.number(finite.getMin(), 2) + " " + unit + ", maximum "
                + Format.number(finite.getMax(), 2) + " " + unit + ". Missing values are gaps."
                + (openRecording == null ? "" : " Left and right select a recording. Enter opens it."));
      }
      return lines.isEmpty() ? List.of(empty) : lines;
    }

    public Chart(
        List<Series> series,
        double yMin,
        double yMax,
        String unit,
        String xUnit,
        String[] xLabels,
        boolean grid,
        boolean points,
        String empty) {
      this(series, yMin, yMax, unit, xUnit, xLabels, grid, points, empty, 0);
    }

    /** A timed plot extends to the end of the recording, including the quiet tail after its last hit. */
    public Chart(List<Series> series, double yMin, double yMax, String unit, String xUnit, String[] xLabels,
        boolean grid, boolean points, String empty, double duration) {
      this.series = series;
      this.unit = unit;
      this.xUnit = xUnit;
      this.grid = grid;
      this.points = points;
      this.empty = empty;
      double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
      double xl = Double.POSITIVE_INFINITY, xh = Double.NEGATIVE_INFINITY;
      boolean any = false;
      for (var s : series)
        for (int i = 0; i < s.ys().length; i++) {
          double v = s.ys()[i];
          if (!Double.isFinite(v) || s.xs() != null && !Double.isFinite(s.xs()[i])) continue;
          any = true;
          lo = Math.min(lo, v);
          hi = Math.max(hi, v);
          double xv = s.xs() == null ? i : s.xs()[i];
          xl = Math.min(xl, xv);
          xh = Math.max(xh, xv);
        }
      hasData = any;
      this.yMin = Double.isFinite(yMin) ? yMin : any ? Math.min(0, lo) : 0;
      double top = Double.isFinite(yMax) ? yMax : any ? niceCeil(hi) : 1;
      this.yMax = top <= this.yMin ? this.yMin + 1 : top;
      this.zeroLine = this.yMin < 0 && this.yMax > 0;
      int maxIndex = 0;
      for (var s : series) if (s.xs() == null) maxIndex = Math.max(maxIndex, s.ys().length - 1);
      this.xMin = any && Double.isFinite(xl) ? Math.min(xl, 0) : 0;
      double xr = any ? Math.max(xh, maxIndex) : 1;
      if (Double.isFinite(duration)) xr = Math.max(xr, duration);
      this.xMax = xr <= xMin ? xMin + 1 : xr;
      this.top = yLabel(this.yMax);
      mid = yLabel((this.yMin + this.yMax) / 2);
      bottom = yLabel(this.yMin);
      timed = "s".equals(xUnit) && xLabels == null && hasData;
      this.xLabels = timed ? new String[] {timestamp(xMin), timestamp(xMax)} : xLabels;
      middleX = timed ? timestamp((xMin + xMax) / 2) : xUnit;
    }

    private static String timestamp(double seconds) {
      return MemoryTimelineView.formatPrecise(Math.round(seconds * 1000));
    }

    static double niceCeil(double v) {
      if (v <= 0) return 1;
      double mag = Math.pow(10, Math.floor(Math.log10(v)));
      for (double m : new double[] {1, 1.5, 2, 2.5, 3, 4, 5, 6, 8, 10})
        if (m * mag >= v) return m * mag;
      return 10 * mag;
    }

    private String yLabel(double v) {
      return switch (unit) {
        case "%" -> Format.number(v, 0) + "%";
        case "m" -> Format.meters(v);
        case "s" -> Format.number(v, v < 10 ? 2 : 1) + " s";
        default -> Format.number(v, Math.abs(yMax - yMin) < 5 ? 1 : 0);
      };
    }

    private String value(double v) {
      return unit.isEmpty() ? Format.number(v, 2) : Format.value(v, unit);
    }

    @Override
    public void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
      var f = font();
      if (openRecording != null) {
        var metric = series.getFirst();
        Pixel.rounded(g, x + 4, y + 4, 6, 6, 2, metric.color());
        g.text(f, caption(metric.name()), x + 14, captionY(f, y + 2, -1), Theme.TEXT(), false);
        y += TREND_HEADER;
        h -= TREND_HEADER;
      }
      int gutter = Math.max(captionWidth(f, top), Math.max(captionWidth(f, mid), captionWidth(f, bottom))) + 6;
      int legendH = series.size() > 1 ? 12 : 0;
      int px = x + gutter,
          py = y + 4,
          pw = Math.max(10, w - gutter - 4),
          ph = Math.max(10, h - 18 - legendH);
      com.aurora.client.ui.component.MaterialSurface.inset(g, px, py, pw, ph, Theme.radiusSmall(), false); // a sunken plot well
      for (int i = 0; i <= 2; i++) {
        int gy = sy(yMin + i * (yMax - yMin) / 2, py, ph);
        if (grid || i == 0)
          Pixel.line(g, px + (i == 0 ? 0 : 2), gy - .5f, px + pw - (i == 0 ? 0 : 2), gy - .5f, 1,
              i == 0 ? Theme.BORDER() : Theme.GRID());
      }
      g.text(f, caption(top), px - 4 - captionWidth(f, top), captionY(f, sy(yMax, py, ph) - 4, 0), Theme.DIM(), false);
      g.text(f, caption(mid), px - 4 - captionWidth(f, mid), captionY(f, py + ph / 2 - 4, 0), Theme.DIM(), false);
      g.text(f, caption(bottom), px - 4 - captionWidth(f, bottom), captionY(f, sy(yMin, py, ph) - 4, 0), Theme.DIM(), false);
      if (zeroLine) {
        int zy = sy(0, py, ph);
        Pixel.line(g, px, zy - .5f, px + pw, zy - .5f, 1, Theme.BORDER());
      }
      int edge = 0;
      if (xLabels != null && xLabels.length > 0) {
        int maxWidth = xLabels.length == 1 ? pw : Math.max(0, (pw - 6) / 2);
        String a = fitCaption(f, xLabels[0], maxWidth);
        String b = fitCaption(f, xLabels[xLabels.length - 1], maxWidth);
        edge = Math.max(captionWidth(f, a), captionWidth(f, b)) + 4;
        g.text(f, caption(a), px, captionY(f, py + ph + 4, -1), Theme.DIM(), false);
        if (xLabels.length > 1)
          g.text(f, caption(b), px + pw - captionWidth(f, b), captionY(f, py + ph + 4, -1), Theme.DIM(), false);
      }
      if (middleX != null && !middleX.isEmpty()) {
        int uw = captionWidth(f, middleX);
        if (pw >= 2 * edge + uw)
          g.text(f, caption(middleX), px + (pw - uw) / 2, captionY(f, py + ph + 4, -1), Theme.DIM(), false);
      }
      if (!hasData) {
        String e = KButton.fit(f, empty, pw - 8);
        g.text(f, e, px + (pw - f.width(e)) / 2, py + ph / 2 - 4, Theme.MUTED(), false);
        return;
      }
      // Hover: nearest sample by x within the plot.
      boolean inPlot = hover(mx, my, px, py, pw, ph);
      Series hs = null;
      int hi = -1, group = -1;
      insetX = gutter;
      plotWidth = pw;
      plotHeight = ph;
      drawPlot(g, px, py, pw, ph);
      if (Double.isFinite(selectedTime) && selectedTime >= xMin && selectedTime <= xMax) {
        int cx = sx(selectedTime, px, pw);
        Pixel.line(g, cx + .5f, py, cx + .5f, py + ph, 1, Theme.alpha(Theme.accent(), 0xb0));
        // No fabricated distance for empty swings and blocks without a measurement.
        if (Double.isFinite(selectedReach) && selectedReach >= 0)
          Pixel.outline(g, cx - 4, sy(selectedReach, py, ph) - 4, 9, 9, 4, 1, Theme.TEXT());
      }
      int point = !inPlot ? -1 : openRecording != null ? samples.nearestColumn(mx - px)
          : samples.nearest(mx - px, my - py);
      if (keyboard && keySample >= 0) {
        group = 0;
        hs = series.getFirst();
        hi = keySample;
      } else if (point >= 0) {
        group = samples.series(point);
        hs = series.get(group);
        hi = samples.sample(point);
      }
      if (series.size() > 1) {
        int lx = px;
        for (var s : series) {
          if (s.mark() == Mark.HOLLOW) Pixel.outline(g, lx, py + ph + 15, 6, 6, 2, 1, s.color());
          else Pixel.rounded(g, lx, py + ph + 15, 6, 6, 2, s.color());
          g.text(f, caption(s.name()), lx + 9, captionY(f, py + ph + 14, 0), Theme.MUTED(), false);
          lx += captionWidth(f, s.name()) + 20;
        }
      }
      if (hs != null) {
        double xv = hs.xs() == null ? hi : hs.xs()[hi];
        int cx = sx(xv, px, pw);
        Pixel.line(g, cx + .5f, py, cx + .5f, py + ph, 1, Theme.alpha(Theme.TEXT(), 0x50));
        if (hs != tipSeries || hi != tipSample) {
          tipSeries = hs;
          tipSample = hi;
          String where = recordingLabel != null ? recordingLabel.apply(hi) : hs.xs() == null && xLabels != null && hi < xLabels.length
              ? xLabels[hi] : xUnit == null || xUnit.isEmpty() ? "#" + (hi + 1)
              : timed ? timestamp(xv) : Format.number(xv, 2) + " " + xUnit;
          int attack = replays == null ? -1 : replays.find(group, hi);
          playable = openRecording != null || attack >= 0 && replays.playable(attack);
          selectedValue = value(hs.ys()[hi]);
          if (openRecording != null) selectedDetail = where + " · " + selectedValue;
          tip = hs.name() + " · " + where + " · " + selectedValue
              + (openRecording != null ? " · Open recording" : replays == null ? ""
                  : playable ? " · Click to replay" : attack >= 0 ? " · Click to inspect" : "");
        }
        if (playable) {
          int cy = sy(hs.ys()[hi], py, ph);
          Pixel.outline(g, cx - 4, cy - 4, 9, 9, 4, 1, Theme.TEXT());
        }
        if (openRecording != null) {
          int room = w - captionWidth(f, hs.name()) - 24;
          String label = keyboard && captionWidth(f, selectedDetail) <= room ? selectedDetail : selectedValue;
          int labelWidth = captionWidth(f, label);
          if (labelWidth <= room)
            g.text(f, caption(label), x + w - labelWidth - 4,
                captionY(f, y - TREND_HEADER + 2, -1), Theme.TEXT(), false);
        }
        if (!keyboard && inPlot) tooltip(hs, hi, tip, mx, my, 1, 1);
      }
    }

    @Override public void close() {
      plot.retire();
    }

    private static void drawPoint(GuiGraphicsExtractor g, Series s, int cx, int cy) {
      if (s.mark() == Mark.POINTS) Pixel.circle(g, cx + .5f, cy + .5f, 1.6f, s.color());
      else Pixel.outline(g, cx - 2, cy - 2, 5, 5, 2, 1, s.color());
    }

    /** A page owns immutable samples. Scrolling moves one raster and keeps hover in plot coordinates. */
    private void drawPlot(GuiGraphicsExtractor g, int px, int py, int pw, int ph) {
      long version = ((long) pw << 48) ^ ((long) ph << 32)
          ^ (com.aurora.client.theme.ThemeManager.generation() * 1_000_003L)
          ^ Float.floatToRawIntBits(Pixel.scale());
      if (plot.isCurrent(version)) {
        plot.blitAt(g, px, py, pw, ph);
        return;
      }
      UiLayerCache.drawSurface(g, plot, version, px, py, pw, ph, () -> {
        int count = 0;
        for (var s : series) count += s.ys().length;
        samples = new PlotPoints(pw, count);
        for (int group = 0; group < series.size(); group++) {
          var s = series.get(group);
          int previous = -2, priorX = 0, priorY = 0;
          for (int i = 0; i < s.ys().length; i++) {
            double v = s.ys()[i], time = s.xs() == null ? i : s.xs()[i];
            if (!Double.isFinite(v) || !Double.isFinite(time)) continue;
            int cx = sx(time, 0, pw), cy = sy(v, 0, ph);
            if (s.mark() == Mark.LINE) {
              if (previous == i - 1)
                TrendLine.draw(plot, Pixel.scale(), priorX, priorY, cx, cy, s.color());
              boolean isolated = previous != i - 1 && (i + 1 == s.ys().length || !Double.isFinite(s.ys()[i + 1]));
              if (isolated || points && s.ys().length <= 120)
                Pixel.circle(g, cx + .5f, cy + .5f, 1.6f, s.color());
              previous = i;
              priorX = cx;
              priorY = cy;
            } else drawPoint(g, s, cx, cy);
            samples.add(cx, cy, group, i);
          }
        }
      });
    }

    private int sx(double v, int px, int pw) {
      return px + 4 + (int) Math.round((pw - 9) * (v - xMin) / (xMax - xMin));
    }

    private int sy(double v, int py, int ph) {
      double t = (Math.max(yMin, Math.min(yMax, v)) - yMin) / (yMax - yMin);
      return py + ph - 5 - (int) Math.round((ph - 9) * t);
    }
  }

  // ---- bar chart -----------------------------------------------------------

  /**
   * Vertical bars over ordered bins, optionally grouped with a second series. Colors may be set per
   * bar for semantic categories (readiness colors chosen by the player).
   */
  public static final class Bars implements Block {
    private final String[] labels;
    private final int[] values, colors;
    private final String name, empty;
    private final int max;
    @Override public List<String> narration() {
      var lines = new ArrayList<String>();
      for (int i = 0; i < labels.length; i++) lines.add(labels[i] + ". " + name + ": " + values[i]);
      return lines.isEmpty() ? List.of(empty) : lines;
    }

    public Bars(String[] labels, int[] values, String name, int[] colors, String empty) {
      this.labels = labels;
      this.values = values;
      this.name = name;
      this.colors = colors;
      this.empty = empty;
      int m = 0;
      for (int v : values) m = Math.max(m, v);
      this.max = m;
    }

    @Override
    public void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
      var f = font();
      String top = Integer.toString(Math.max(1, max));
      int gutter = captionWidth(f, top) + 6;
      int px = x + gutter, py = y + 4, pw = w - gutter - 2, ph = h - 18;
      Pixel.line(g, px, py + ph + .5f, px + pw, py + ph + .5f, 1, Theme.BORDER());
      g.text(f, caption(top), px - 4 - captionWidth(f, top), captionY(f, py - 3, 0), Theme.DIM(), false);
      g.text(f, caption("0"), px - 4 - captionWidth(f, "0"), captionY(f, py + ph - 4, 0), Theme.DIM(), false);
      if (grid()) Pixel.line(g, px, py - .5f, px + pw, py - .5f, 1, Theme.GRID());
      int n = labels.length;
      int slot = Math.max(1, pw / Math.max(1, n));
      int bw = Math.max(1, Math.min(18, slot - 2));
      if (max == 0) {
        String e = KButton.fit(f, empty, pw - 8);
        g.text(f, e, px + (pw - f.width(e)) / 2, py + ph / 2 - 4, Theme.MUTED(), false);
      }
      int labelEvery = Math.max(1, (int) Math.ceil(n / (pw / 28.0)));
      for (int i = 0; i < n; i++) {
        int bx = px + i * slot + (slot - bw) / 2;
        int v = values[i];
        int bh = max == 0 ? 0 : (int) Math.round((ph - 2) * v / (double) max);
        if (v > 0)
          Pixel.rounded(
              g, bx, py + ph - bh, Math.max(1, bw - 1), Math.max(1, bh),
              Math.min(2, (bw - 1) / 2f), colors[i]);
        if (hover(mx, my, bx, py, bw, ph + 1))
          tooltip(this, i, labels[i] + " / " + name + ": " + v, bx, py, bw, ph + 1);
        if (i % labelEvery == 0) {
          String l = fitCaption(f, labels[i], slot * labelEvery - 2);
          g.text(f, caption(l), px + i * slot + (slot - captionWidth(f, l)) / 2, captionY(f, py + ph + 4, -1),
              Theme.DIM(), false);
        }
      }
    }

    private static boolean grid() {
      var c = dev.phenomena.PhenomenaClient.config;
      return c == null || c.chartGrid;
    }
  }

  // ---- hitbox --------------------------------------------------------------

  /**
   * Front view of the contacted face in normalized coordinates. Shows each recorded intersection or
   * an aggregate density grid, with the high/low quartiles and edge bands used by the placement
   * categories. Placement is descriptive only.
   */
  public static final class Hitbox implements Block {
    public static final int COLS = 6, ROWS = 12;
    private static final int[] HIT_COLORS = {0xFF56B4E9, 0xFF009E73, 0xFFE69F00, 0xFFCC79A7};
    private final double[][] hits, others;
    private final boolean heat;
    private final int[] cells = new int[COLS * ROWS];
    private final int maxCell;
    private final UiLayerCache plot = new UiLayerCache();
    @Override public List<String> narration() {
      var lines = new ArrayList<String>();
      lines.add("Client hitbox contacts: " + hits.length + " hits, " + others.length
          + " other contacts. Position describes aim, not damage.");
      for (int i = 0; i < cells.length; i++) if (cells[i] > 0)
        lines.add("Column " + (i % COLS + 1) + " of " + COLS + ", row " + (i / COLS + 1)
            + " of " + ROWS + " from the top: " + cells[i] + " hits.");
      return lines;
    }

    public Hitbox(double[][] hits, double[][] others, boolean heat) {
      this.hits = hits;
      this.others = others;
      this.heat = heat;
      int m = 0;
      for (var p : hits) {
        int c = Math.min(COLS - 1, (int) (p[0] * COLS)),
            r = Math.min(ROWS - 1, (int) ((1 - p[1]) * ROWS));
        m = Math.max(m, ++cells[r * COLS + c]);
      }
      maxCell = m;
    }

    @Override public void close() {
      plot.retire();
    }

    @Override
    public void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
      var f = font();
      int bh = h - 8, bw = Math.max(24, bh / 3);
      int bx = x + Math.max(40, (w - bw) / 2 - 40), by = y + 4;
      int surfaceW = bw + 4, surfaceH = bh + 4;
      long version = ((long) bw << 44) ^ ((long) bh << 24)
          ^ (heat ? 0x9E3779B97F4A7C15L : 0L)
          ^ (com.aurora.client.theme.ThemeManager.generation() * 1_000_003L)
          ^ Float.floatToRawIntBits(Pixel.scale());
      // Cache the static hitbox backdrop, gridlines, density cells, and scatter points in one
      // UiLayerCache texture so Aim pages with hundreds of hits submit 1 blit per frame.
      UiLayerCache.drawSurface(g, plot, version, bx - 2, by - 2, surfaceW, surfaceH, () -> {
        int ox = 2, oy = 2;
        Pixel.fillLogical(g, ox, oy, ox + bw, oy + bh, Theme.SURFACE_2());
        if (heat && maxCell > 0) {
          for (int r = 0; r < ROWS; r++) {
            for (int c = 0; c < COLS; c++) {
              int v = cells[r * COLS + c];
              if (v <= 0) continue;
              int x0 = ox + c * bw / COLS, x1 = ox + (c + 1) * bw / COLS;
              int y0 = oy + r * bh / ROWS, y1 = oy + (r + 1) * bh / ROWS;
              Pixel.fillLogical(g, x0, y0, x1, y1,
                  Theme.mix(Theme.SURFACE_2(), Theme.SEQ_HIGH, .2 + .8 * v / (double) maxCell));
            }
          }
        }
        int q1 = oy + bh / 4, q3 = oy + bh * 3 / 4;
        Pixel.line(g, ox, q1 + .5f, ox + bw, q1 + .5f, 1, Theme.BORDER());
        Pixel.line(g, ox, q3 + .5f, ox + bw, q3 + .5f, 1, Theme.BORDER());
        int e1 = ox + (int) (bw * .15), e2 = ox + (int) Math.ceil(bw * .85);
        Pixel.line(g, e1 + .5f, q1, e1 + .5f, q3, 1, Theme.GRID());
        Pixel.line(g, e2 + .5f, q1, e2 + .5f, q3, 1, Theme.GRID());
        Pixel.outline(g, ox - 1, oy - 1, bw + 2, bh + 2, Theme.radiusSmall(), 1, Theme.BORDER());
        if (!heat) {
          for (var p : others) {
            float cx = ox + .5f + (float) (p[0] * (bw - 1)),
                cy = oy + .5f + (float) ((1 - p[1]) * (bh - 1));
            Pixel.outline(g, cx - 2, cy - 2, 5, 5, 2, 1, Theme.SERIES_2);
          }
          for (var p : hits) {
            float cx = ox + .5f + (float) (p[0] * (bw - 1)),
                cy = oy + .5f + (float) ((1 - p[1]) * (bh - 1));
            int color = p.length > 2 && p[2] >= 0 && p[2] < 4 ? HIT_COLORS[(int) p[2]] : Theme.SERIES_1;
            Pixel.circle(g, cx, cy, 1.6f, color);
          }
        }
      });
      if (heat && hover(mx, my, bx, by, bw, bh)) {
        int c = Math.max(0, Math.min(COLS - 1, (mx - bx) * COLS / Math.max(1, bw)));
        int r = Math.max(0, Math.min(ROWS - 1, (my - by) * ROWS / Math.max(1, bh)));
        int v = cells[r * COLS + c];
        int x0 = bx + c * bw / COLS, x1 = bx + (c + 1) * bw / COLS;
        int y0 = by + r * bh / ROWS, y1 = by + (r + 1) * bh / ROWS;
        tooltip(this, y0 * 65536 + x0, v + " hits in this cell", x0, y0, x1 - x0, y1 - y0);
      }
      int lx = bx + bw + 10;
      int rightRoom = Math.max(0, x + w - lx);
      g.text(f, caption(fitCaption(f, "High", rightRoom)), lx, captionY(f, by + bh / 8 - 4, 0), Theme.DIM(), false);
      g.text(f, caption(fitCaption(f, "Center / edge", rightRoom)), lx, captionY(f, by + bh / 2 - 4, 0), Theme.DIM(), false);
      g.text(f, caption(fitCaption(f, "Low", rightRoom)), lx, captionY(f, by + bh * 7 / 8 - 4, 0), Theme.DIM(), false);
      String l1 = heat ? "Hit density" : "Confirmed hit";
      int ly = by + bh - 20;
      int rx = x;
      int leftRoom = Math.max(0, bx - rx - 14);
      if (leftRoom >= 16) {
        Pixel.rounded(g, rx, ly, 6, 6, 2, heat ? Theme.SEQ_HIGH : Theme.SERIES_1);
        g.text(f, caption(fitCaption(f, l1, leftRoom)), rx + 9, captionY(f, ly - 1, 0), Theme.MUTED(), false);
        if (!heat) {
          Pixel.outline(g, rx, ly + 12, 6, 6, 2, 1, Theme.SERIES_2);
          g.text(f, caption(fitCaption(f, "Contact, unconfirmed", leftRoom)), rx + 9, captionY(f, ly + 11, 0), Theme.MUTED(), false);
        }
      }
      if (hits.length == 0 && others.length == 0) {
        String e = "No ray contacts";
        g.text(f, e, bx + (bw - f.width(e)) / 2, by + bh / 2 - 4, Theme.MUTED(), false);
      }
    }
  }

  // ---- table ---------------------------------------------------------------

  /** Virtualized text table; only rows inside the viewport are drawn. */
  public static final class Table implements Block {
    public static final int ROW = 15;
    private final String[] headers;
    private final List<String[]> rows;
    private final float[] weights;
    private final boolean[] right;
    private final int[] cachedCols;
    private int cachedWidth = -1;
    private final float totalWeight;
    @Override public List<String> narration() {
      if (rows.isEmpty()) return List.of("No rows.");
      var lines = new ArrayList<String>();
      for (var row : rows) {
        var text = new StringJoiner(". ");
        for (int i = 0; i < Math.min(headers.length, row.length); i++) text.add(headers[i] + ": " + row[i]);
        lines.add(text.toString());
      }
      return lines;
    }

    public Table(String[] headers, float[] weights, boolean[] right, List<String[]> rows) {
      this.headers = headers;
      this.weights = weights;
      this.right = right;
      this.rows = rows;
      this.cachedCols = new int[weights.length];
      float sum = 0;
      for (float wt : weights) sum += wt;
      this.totalWeight = sum;
    }

    public static int height(int rows) {
      return ROW + 2 + Math.max(1, rows) * ROW;
    }

    @Override
    public void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
      var f = font();
      if (cachedWidth != w) {
        for (int i = 0; i < cachedCols.length; i++) cachedCols[i] = (int) (w * weights[i] / totalWeight);
        cachedWidth = w;
      }
      int[] cw = cachedCols;
      panel(g, x, y, w, h);
      drawRow(g, f, headers, x, y + 4, cw, Theme.MUTED());
      Pixel.line(g, x + 7, y + ROW + .5f, x + w - 7, y + ROW + .5f, 1, Theme.BORDER_SOFT());
      if (rows.isEmpty()) {
        g.text(f, "No rows", x + 4, y + ROW + 3, Theme.DIM(), false);
        return;
      }
      var view = Viewport.get();
      int base = y + ROW + 2;
      int first = 0, last = rows.size() - 1;
      if (view != null) {
        first = Math.max(0, (view.y() - base) / ROW);
        last = Math.min(rows.size() - 1, (view.bottom() - base) / ROW + 1);
      }
      for (int i = first; i <= last; i++) {
        int ry = base + i * ROW;
        if (i % 2 == 1) g.fill(x, ry - 1, x + w, ry + ROW - 1, 0x0CFFFFFF);
        drawRow(g, f, rows.get(i), x, ry + 3, cw, Theme.TEXT());
      }
    }

    private void drawRow(GuiGraphicsExtractor g, Font f, String[] cells, int x, int y, int[] cw, int color) {
      int cx = x + 7;
      for (int c = 0; c < cw.length && c < cells.length; c++) {
        String t = KButton.fit(f, cells[c] == null ? "" : cells[c], cw[c] - 14);
        int tx = right[c] ? cx + cw[c] - 14 - f.width(t) : cx;
        g.text(f, t, tx, y, c == 0 && color == Theme.TEXT() ? Theme.MUTED() : color, false);
        cx += cw[c];
      }
    }
  }
}
