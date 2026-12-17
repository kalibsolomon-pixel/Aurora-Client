package dev.phenomena.gui.screens;

import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.screen.IconCatalog;
import dev.phenomena.gui.ui.UiState.Tab;
import dev.phenomena.gui.components.*;
import dev.phenomena.gui.components.Blocks.Block;
import dev.phenomena.gui.theme.Theme;
import dev.phenomena.gui.ui.Layout;
import java.util.*;
import java.util.function.*;
import net.minecraft.client.gui.components.AbstractWidget;

/**
 * Builds a page as a vertical flow in content coordinates (x from 0, y from 0 at the top of the
 * scroll area). The screen later offsets every item by the viewport origin and scroll position.
 */
public final class Content {
  /** A widget or block with its content-space rectangle; widgets may have an inset. */
  public record Item(AbstractWidget widget, Block block, int x, int y, int w, int h, int insetX, int insetY) {}

  final List<Item> items = new ArrayList<>();
  final PhenomenaScreen screen;
  public final int width;
  public final boolean compact;
  public final int gap, rowH;
  int y;
  /** The viewport's height: where the page is cut at rest, before any scrolling. */
  private final int fold;
  /** The y just before the latest heading, or -1 when the latest block was not a heading. */
  private int headingTop = -1;
  /** Resting clip before a partial chart, text line or setting (DESIGN_LANGUAGE section 13.0). */
  int restBottom = Integer.MAX_VALUE;
  int fixedHeight, fixedBottom;
  static final int SECTION_PAD = 10;
  private int sectionStart = -1, sectionIndex;

  /** Each Settings group scrolls and clips as one surface behind its controls. */
  void finishSections() {
    if (sectionStart < 0) return;
    y += 5;
    items.add(sectionIndex, new Item(null, (g, x, yy, w, h, mx, my) -> Blocks.panel(g, x, yy, w, h), -SECTION_PAD, sectionStart,
        width + 2 * SECTION_PAD, y - sectionStart, 0, 0));
    y += gap;
    sectionStart = -1;
  }

  void guide(String icon, String title, String description) {
    var font = net.minecraft.client.Minecraft.getInstance().font;
    var text = new Blocks.Text(description, width - 50, Theme.MUTED());
    var role = AuroraFontRenderer.Role.HEADING;
    var label = AuroraFontRenderer.role(AuroraFontRenderer.ellipsizeRole(font, title, width - 50, role), role);
    var glyph = IconCatalog.glyph(icon);
    int pitch = AuroraFontRenderer.linePitch(font) + 4;
    space(6);
    block(23 + pitch + text.height(), new Block() {
      @Override public List<String> narration() { return List.of(title, description); }

      @Override public void render(net.minecraft.client.gui.GuiGraphicsExtractor g, int x, int y,
          int w, int h, int mx, int my) {
        Blocks.panel(g, x, y, w, h);
        MaterialIconRenderer.drawIcon(g, font, glyph, x + 19, y + 16, 14, Theme.accent());
        g.text(font, label, x + 37, y + 11, Theme.TEXT(), false);
        text.render(g, x + 37, y + 11 + pitch, w - 50, text.height(), mx, my);
      }
    });
  }

  Content(PhenomenaScreen screen, int width, int fold, boolean compact) {
    this.screen = screen;
    this.width = width;
    this.fold = fold;
    this.compact = compact;
    this.gap = compact ? 4 : 6;
    this.rowH = compact ? 16 : com.aurora.client.ui.util.UiDensity.FIELD_H; // Aurora's compact control height (was 16)
  }

  public int y() {
    return y;
  }

  public void space(int h) {
    y += h;
  }

  public void block(int h, Block block) {
    block(h, width, block);
  }

  /** Limit the readable widget's hit area when a button shares its row. */
  void block(int h, int readWidth, Block block) {
    place(0, readWidth, h, block);
    y += h + gap;
    headingTop = -1;
  }

  /**
   * Free text (headings, paragraphs, status lines, setting labels) starts in the window title's
   * column, where text inside the boxes beside it starts; boxes keep the frame edge.
   */
  public static final int TEXT_INSET =
      com.aurora.client.ui.util.UiDensity.TITLE_X - com.aurora.client.ui.util.UiDensity.FRAME_EDGE;

  /** A full-width text block in the free-text column ({@link #TEXT_INSET}). */
  public void textBlock(int h, Block block) {
    place(TEXT_INSET, width - TEXT_INSET, h, block);
    y += h + gap;
  }

  /**
   * Two blocks side by side at half width each, keyboard- and narrator-readable like {@link
   * #block}. Below {@code minWidth} for a half, they stack instead.
   */
  public void pair(int h, int minWidth, Block left, Block right) {
    int half = (width - gap) / 2;
    if (half < minWidth) {
      block(h, left);
      block(h, right);
      return;
    }
    place(0, half, h, left);
    place(width - half, half, h, right);
    y += h + gap;
    // A later heading below the fold cannot take this already placed pair with it.
    headingTop = -1;
  }

  private void place(int x, int w, int h, Block block) {
    var descriptions = block.narration();
    if (descriptions.isEmpty()) {
      items.add(new Item(null, block, x, y, w, h, 0, 0));
      return;
    }
    var readable = new ReadableBlock(block, descriptions, screen::reveal);
    readable.setWidth(w);
    readable.setHeight(h);
    items.add(new Item(readable, readable, x, y, w, h, 0, 0));
  }

  public void blockAt(int x, int w, int h, Block block) {
    items.add(new Item(null, block, x, y, w, h, 0, 0));
  }

  public void heading(String text) {
    heading(text, null);
  }

  public void heading(String text, String right) {
    if (screen.state.tab == Tab.SETTINGS) {
      finishSections();
      if (y > 0) y += 6;
      sectionStart = y;
      sectionIndex = items.size();
      y += 8;
      int height = AuroraFontRenderer.linePitch(net.minecraft.client.Minecraft.getInstance().font) + 3;
      restBeforePartialRow(height, height);
      textBlock(height, new Blocks.Heading(text, right));
      blockAt(TEXT_INSET, width - TEXT_INSET, 1,
          (g, x, yy, w, h, mx, my) -> g.fill(x, yy, x + w, yy + 1, Theme.BORDER_SOFT()));
      y += 4;
      headingTop = sectionStart;
      return;
    }
    int top = y;
    if (y > 0) y += compact ? 2 : 4;
    int height = AuroraFontRenderer.linePitch(net.minecraft.client.Minecraft.getInstance().font);
    restBeforePartialRow(height, height);
    textBlock(height, new Blocks.Heading(text, right));
    headingTop = top;
  }

  /** Keep the heading and its filter in one row, with separate narration and hit areas. */
  public void filteredHeading(String text, AbstractWidget filter) {
    if (y > 0) y += compact ? 2 : 4;
    int field = Math.min(width / 2, filter.getWidth());
    int top = y;
    y += (rowH - 11) / 2;
    place(TEXT_INSET, width - field - TEXT_INSET - 6, 11, new Blocks.Heading(text, null));
    add(filter, width - field, top, field, rowH);
    y = top + rowH + gap;
  }

  private void restBeforePartialRow(int height, int pitch) {
    restBottom = Math.min(restBottom, Layout.restBottom(fold, headingTop, y, height, pitch));
    headingTop = -1;
  }

  public void lines(int rows, Blocks.Lines lines) {
    int height = rows * lines.pitch();
    restBeforePartialRow(height, lines.pitch());
    textBlock(height, lines);
  }

  public void text(String text) {
    var t = new Blocks.Text(text, width - TEXT_INSET, Theme.MUTED());
    restBeforePartialRow(t.height(), Blocks.captionPitch());
    textBlock(t.height(), t);
  }

  public void note(String text) {
    note(text, Theme.BORDER());
  }

  public void note(String text, int rule) {
    var n = new Blocks.Note(text, width - TEXT_INSET, rule);
    restBeforePartialRow(n.height(), Blocks.captionPitch());
    textBlock(n.height(), n);
  }

  public void stats(List<Blocks.Stat> stats) {
    if (stats.isEmpty()) return;
    int max = Layout.columns(width, compact ? 96 : 104, Blocks.StatGrid.GAP, Math.min(5, stats.size()));
    // Prefer the widest column count whose last row holds more than one card; if every multi-column
    // width leaves a remainder of 1 (e.g., 7 cards with max=3), keep max columns rather than
    // collapsing the entire grid into a single vertical stack.
    if (stats.size() == 6) max = Math.min(max, 3);
    int cols = max;
    for (int c = max; c >= 2; c--) {
      int rem = stats.size() % c;
      if (rem != 1) {
        cols = c;
        break;
      }
    }
    int h = Blocks.StatGrid.height(stats.size(), cols, compact);
    restBeforePartialRow(h, Blocks.StatGrid.cardHeight(compact) + Blocks.StatGrid.GAP);
    block(h, new Blocks.StatGrid(stats, cols, compact, width));
  }

  /** Keep the bar and its labels together at the bottom of a short window. */
  public void stackBar(Blocks.StackBar bar) {
    int room = fold - y;
    if (room < 17 && restBottom == Integer.MAX_VALUE)
      restBottom = headingTop >= 0 ? headingTop : y;
    block(room >= 17 && room < 24 ? 17 : 24, bar);
  }

  public int chartHeight() {
    return chartHeight(0);
  }

  /**
   * A chart's plot height, for a block of that plus {@code extra}. The first chart that reaches
   * past the resting fold shrinks to end on it while it stays readable; one that cannot keeps
   * its size, and the resting page ends before it (and before its heading) instead of through
   * its axes.
   */
  public int chartHeight(int extra) {
    int full = compact ? 92 : 112;
    if (restBottom != Integer.MAX_VALUE) return full;
    if (y >= fold) {
      if (headingTop >= 0 && headingTop < fold) restBottom = headingTop;
      return full;
    }
    int room = fold - y - extra;
    if (room >= full) return full;
    // Charts with a separate legend reserve its space in extra, outside the plot.
    if (room >= Math.max(48, 64 - extra)) return room;
    restBottom = headingTop >= 0 ? headingTop : y;
    return full;
  }

  /** Pin the selected recording's actions below the list when at least three rows fit. */
  void recordings(FightList list, int count, int rowHeight, AbstractWidget... actions) {
    int h = FightList.heightFor(count, rowHeight);
    int captionH = Blocks.captionPitch() + 3;
    int header = y + FightList.HEADER;
    int reserved = header + rowH + 2 * gap + captionH;
    int available = fold - reserved;
    if (Layout.pinTable(fold, reserved, rowHeight, count)) {
      fixedHeight = header;
      int rows = available / rowHeight * rowHeight;
      fixedBottom = fold - fixedHeight - rows;
      add(list, 0, y, width, FightList.HEADER + rows);
      y = fixedHeight + rows + gap;
      var font = screen.getFont();
      String selection = list.selectedDescription();
      var summary = AuroraFontRenderer.caption(AuroraFontRenderer.ellipsizeCaption(font, selection, width - 8));
      blockAt(4, width - 8, captionH, (g, x, yy, w, height, mx, my) -> {
        g.text(font, summary, x, yy + 1, Theme.accent(), false);
        if (Viewport.contains(mx, my) && com.aurora.client.ui.component.TooltipPresenter.hit(x, yy, w, height, mx, my))
          com.aurora.client.ui.component.TooltipPresenter.offer(list, selection, x, yy, w, height);
      });
      y += captionH + gap;
      row(actions);
      // Scrolling moves only the list rows. Its header and the action row stay put.
      y = fixedHeight + count * rowHeight + gap;
    } else {
      boolean shortWindow = available < 3 * rowHeight && count * rowHeight > available + captionH;
      if (shortWindow) row(actions);
      widget(list, h);
      if (!shortWindow) {
        space(gap);
        row(actions);
      }
      if (count > 0 && y + 12 <= fold)
        text(count == 1 ? "Click the recording or press Enter in search for details."
            : "Use Up and Down in search to select a recording. Press Enter for details.");
    }
  }

  /** Places a widget at full width. */
  public <W extends AbstractWidget> W widget(W w, int h) {
    add(w, 0, y, width, h);
    y += h + gap;
    return w;
  }

  /** Chips at their label widths, wrapping onto further rows as whole controls. */
  public void chips(List<? extends AbstractWidget> chips) {
    wrap(chips, 6);
  }

  /** Raised actions reserve the full inset used by the shared button painter. */
  void actions(AbstractWidget... buttons) {
    wrap(List.of(buttons), 12);
  }

  private void wrap(List<? extends AbstractWidget> chips, int pad) {
    var font = net.minecraft.client.Minecraft.getInstance().font;
    var rects = Layout.wrap(chips, w -> font.width(w.getMessage().getString()), 0, y, width, rowH, pad, 4);
    for (int i = 0; i < chips.size(); i++) {
      var r = rects.get(i);
      add(chips.get(i), r.x(), r.y(), r.w(), r.h());
    }
    y += Layout.rowsHeight(rects, y) + gap;
  }

  /** Equal-width row of widgets. */
  public void row(AbstractWidget... ws) {
    var segs = Layout.segments(0, y, width, rowH, ws.length, 4);
    for (int i = 0; i < ws.length; i++) add(ws[i], segs.get(i).x(), y, segs.get(i).w(), rowH);
    y += rowH + gap;
  }

  /**
   * Label (and optional help text as its tooltip) on the left, control on the right. The control
   * takes at most half the width and the label wraps on whole words, so neither is truncated.
   */
  public void setting(String label, String help, AbstractWidget control) {
    var font = net.minecraft.client.Minecraft.getInstance().font;
    // A control is announced by the label shown beside it, never by its internal id.
    if (control instanceof KSlider slider) slider.narrate(label);
    else if (control instanceof KToggle toggle) toggle.narrate(label);
    int desired = control instanceof KToggle ? KToggle.W : control instanceof KSlider ? KSlider.ROW_W
        // A dropdown already measured itself with its chevron slot; keep that width.
        : Math.max(72, Math.min(130, Math.max(control.getWidth(), font.width(control.getMessage()) + 28)));
    int controlW = Math.min(desired, width / 2);
    int labelW = Math.max(20, width - controlW - 10);
    var lines = TextLayout.wrap(font, label, labelW - TEXT_INSET);
    int pitch = AuroraFontRenderer.linePitch(font);
    int height = Math.max(23, lines.size() * pitch + 7);
    restBeforePartialRow(height, height);
    int top = y;
    String tip = help == null ? null : label + ". " + help;
    blockAt(TEXT_INSET, labelW - TEXT_INSET, height, (g, x, yy, w, h, mx, my) -> {
      int first = AuroraFontRenderer.blockY(font, yy, h, lines.size());
      for (int i = 0; i < lines.size(); i++)
        g.text(font, lines.get(i), x, first + i * pitch, control.active ? Theme.TEXT() : Theme.DIM(), false);
      if (tip != null && Viewport.contains(mx, my) && (com.aurora.client.ui.component.TooltipPresenter.hit(x, yy, w, h, mx, my)
          || com.aurora.client.ui.component.TooltipPresenter.hit(control.getX(), control.getY(), control.getWidth(), control.getHeight(), mx, my))) {
        com.aurora.client.ui.component.TooltipPresenter.offer(control, tip, x, yy, width, h);
      }
    });
    add(control, width - controlW, top + (height - rowH) / 2, controlW, rowH);
    y = top + height + 2;
  }

  void add(AbstractWidget w, int x, int y, int width, int height) {
    headingTop = -1;
    if (w instanceof KToggle) {
      // Switches keep their intrinsic size, vertically centered on the row.
      w.setWidth(KToggle.W);
      w.setHeight(KToggle.H);
      items.add(
          new Item(w, null, x + width - KToggle.W, y + (height - KToggle.H) / 2, KToggle.W, KToggle.H, 0, 0));
    } else {
      w.setWidth(width);
      w.setHeight(height);
      items.add(new Item(w, null, x, y, width, height, 0, 0));
    }
  }

  public int height() {
    return Math.max(0, y - gap);
  }
}
