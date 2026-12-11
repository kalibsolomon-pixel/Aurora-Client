package dev.phenomena.gui.components;

import com.mojang.blaze3d.platform.InputConstants;
import dev.phenomena.analytics.*;
import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.gui.pixel.Pixel;
import dev.phenomena.gui.theme.Theme;
import java.util.*;
import java.util.function.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;


/**
 * One focusable widget for a list of fight summaries. Rows outside the viewport are not drawn, row
 * text is formatted once, and no timeline is touched. Click selects, double-click or Enter opens
 * details.
 */
public final class FightList extends AbstractWidget {
  private record Row(FightRecord fight, String[] cells) {}

  /** {@code inset}: room after the text; a right-aligned column before left-aligned text keeps a wider gutter. */
  private record Column(String title, int width, boolean right, int inset) {}

  private static final int INSET = 6, GUTTER = 14;

  public static final int HEADER = 13;
  private final List<Row> rows = new ArrayList<>();
  private final Supplier<String> selected;
  private final Consumer<String> onSelect, onOpen;
  private final BiConsumer<Integer, Integer> reveal;
  private final int rowHeight;
  private List<Column> columns = List.of();
  private boolean[] shown = new boolean[0];
  private int columnsWidth = -1, columnsStyle;
  private static final String[] TITLES = {"Date", "Duration", "Opponent", "Result", "Accuracy", "Reach"};

  public FightList(
      List<FightRecord> fights,
      int rowHeight,
      Supplier<String> selected,
      Consumer<String> onSelect,
      Consumer<String> onOpen,
      BiConsumer<Integer, Integer> reveal) {
    super(0, 0, 100, HEADER + Math.max(1, fights.size()) * rowHeight, Component.literal("Recordings"));
    this.rowHeight = rowHeight;
    this.selected = selected;
    this.onSelect = onSelect;
    this.onOpen = onOpen;
    this.reveal = reveal;
    for (var f : fights)
      rows.add(
          new Row(
              f,
              new String[] {
                Format.dateTime(f.startEpochMillis()),
                Format.duration(f.durationNanos()),
                f.manual() ? "Manual session" : Format.opponent(f.opponentLabel(), f.opponent()),
                Format.result(f),
                Format.percent(Aggregate.trendValue(f, TrendMetric.ACCURACY)),
                Format.meters(Aggregate.trendValue(f, TrendMetric.REACH))
              }));
  }

  public static int heightFor(int count, int rowHeight) {
    return HEADER + Math.max(1, count) * rowHeight;
  }

  private static final boolean[] RIGHT = {false, true, false, false, true, true};

  /** Chooses visible columns for the current width: least important columns drop first. */
  private void layoutColumns(Font font) {
    boolean[] right = RIGHT;
    int style = com.aurora.client.ui.util.AuroraFontRenderer.styleKey();
    if (columnsWidth == width && columnsStyle == style) return;
    columnsWidth = width;
    columnsStyle = style;
    String[] titles = TITLES;
    String[] samples = {
      "0000-00-00 00:00", "00m 00s", "Opponent", "Loss (confirmed)", "100.0%", "0.00 m"
    };
    int[] widths = new int[titles.length];
    for (int i = 0; i < titles.length; i++)
      widths[i] = Math.max(font.width(titles[i]), font.width(samples[i])) + (i >= 4 ? 12 : 8)
          + (right[i] && i + 1 < titles.length && !right[i + 1] ? GUTTER - INSET : 0);
    widths[2] = Math.max(widths[2], 78);
    int[] dropOrder = {1, 5, 0, 3};
    shown = new boolean[titles.length];
    Arrays.fill(shown, true);
    int total = 0;
    for (int i = 0; i < titles.length; i++) if (shown[i]) total += widths[i];
    for (int d : dropOrder) {
      if (total <= width - 4) break;
      shown[d] = false;
      total -= widths[d];
    }
    if (shown[0] && total > width - 4) {
      widths[0] = font.width("00-00 00:00") + 8;
    }
    // Spread spare width over the opponent (or date) column.
    int spare = Math.max(0, width - 4 - total);
    if (shown[2]) widths[2] += spare;
    else if (shown[0]) widths[0] += spare;
    List<Column> cols = new ArrayList<>();
    for (int i = 0; i < titles.length; i++) {
      // Duration (right-aligned) beside Opponent (left-aligned) read as one run; a wider gutter
      // separates them when the next shown column starts its text at its left edge.
      int next = i + 1;
      while (next < titles.length && !shown[next]) next++;
      int inset = right[i] && next < titles.length && !right[next] ? GUTTER : INSET;
      cols.add(new Column(titles[i], shown[i] ? widths[i] : 0, right[i], inset));
    }
    columns = cols;
  }

  private int indexOf(String id) {
    for (int i = 0; i < rows.size(); i++) if (rows.get(i).fight.id().equals(id)) return i;
    return -1;
  }

  private int rowAt(double y) {
    int i = (int) Math.floor((y - getY() - HEADER) / rowHeight);
    return i >= 0 && i < rows.size() ? i : -1;
  }

  @Override
  public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
    if (!Viewport.contains(e.x(), e.y()) || !isMouseOver(e.x(), e.y()) || e.button() != 0)
      return false;
    int i = rowAt(e.y());
    if (i < 0) return true;
    String id = rows.get(i).fight.id();
    setFocused(true);
    if (doubleClick || Objects.equals(selected.get(), id)) onOpen.accept(id);
    else onSelect.accept(id);
    playDownSound(Minecraft.getInstance().getSoundManager());
    return true;
  }

  @Override
  public boolean isMouseOver(double x, double y) {
    return Viewport.contains(x, y) && super.isMouseOver(x, y);
  }

  @Override
  public boolean keyPressed(KeyEvent e) {
    if (!isFocused() || rows.isEmpty()) return false;
    int i = indexOf(selected.get());
    switch (e.key()) {
      case InputConstants.KEY_DOWN -> i = Math.min(rows.size() - 1, i + 1);
      case InputConstants.KEY_UP -> i = Math.max(0, i < 0 ? 0 : i - 1);
      case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
        if (i >= 0) onOpen.accept(rows.get(i).fight.id());
        return true;
      }
      default -> {
        return false;
      }
    }
    if (i < 0) i = 0;
    onSelect.accept(rows.get(i).fight.id());
    int top = getY() + HEADER + i * rowHeight;
    reveal.accept(top, top + rowHeight);
    return true;
  }

  @Override
  protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mx, int my, float d) {
    var font = Minecraft.getInstance().font;
    layoutColumns(font);
    int x = getX(), y = getY();
    // The table sits in one sunken well, as Pulsar's charts and stat cards do, so its rows read
    // as a group; hairlines separate rows instead of alternating stripes.
    com.aurora.client.ui.component.MaterialSurface.inset(g, x, y, width, height, Theme.radiusSmall(), false);
    Pixel.fillLogical(g, x, y, x + width, y + HEADER - 1, Theme.SURFACE_2());
    drawCells(
        g, font, TITLES, y + 2, Theme.DIM());
    Pixel.fillLogical(g, x, y + HEADER - 1, x + width, y + HEADER, Theme.BORDER_SOFT());
    if (rows.isEmpty()) {
      g.text(
          font, "No recordings match.", x + 4, y + HEADER + (rowHeight - 8) / 2, Theme.MUTED(), false);
      return;
    }
    var view = Viewport.get();
    int first = 0, last = rows.size() - 1;
    if (view != null) {
      first = Math.max(0, (view.y() - y - HEADER) / rowHeight);
      last = Math.min(rows.size() - 1, (view.bottom() - y - HEADER) / rowHeight + 1);
    }
    String sel = selected.get();
    int hovered = isHovered() ? rowAt(my) : -1;
    for (int i = first; i <= last; i++) {
      var row = rows.get(i);
      int ry = y + HEADER + i * rowHeight;
      boolean isSel = row.fight.id().equals(sel);
      if (isSel) {
        Pixel.rounded(g, x + 1, ry + 1, width - 2, rowHeight - 2, Theme.radiusSmall(), Theme.SURFACE_HOVER());
        Pixel.rounded(g, x + 1, ry + 2, 2, rowHeight - 4, Theme.radiusSmall(), Theme.accent());
      } else if (i == hovered)
        Pixel.rounded(g, x + 1, ry + 1, width - 2, rowHeight - 2, Theme.radiusSmall(), Theme.SURFACE_2());
      else if (i > 0) com.aurora.client.ui.component.MaterialSurface.groove(g, x + 4, ry, width - 8);
      drawCells(g, font, row.cells, ry + (rowHeight - 8) / 2, -1);
    }
    if (KButton.keyboardFocus(this))
      Pixel.outline(g, x, y, width, height, 0, 1, Theme.alpha(Theme.accent(), 0x90));
  }

  private void drawCells(GuiGraphicsExtractor g, Font font, String[] cells, int ty, int color) {
    int cx = getX() + 4;
    for (int c = 0; c < columns.size(); c++) {
      var col = columns.get(c);
      if (col.width == 0) continue;
      String text = KButton.fit(font, cells[c], col.width - col.inset);
      int ink = color;
      if (ink == -1) {
        ink = c == 0 || c >= 4 ? Theme.TEXT() : Theme.MUTED();
        // Result column: semantic status ink, never color alone — the word carries the meaning.
        // Only confirmed results take status ink; inferred ones must not borrow it.
        boolean confirmed = c == 3 && cells[c].contains("confirmed");
        if (confirmed && text.startsWith("Win")) ink = Theme.OK();
        else if (confirmed && text.startsWith("Loss")) ink = Theme.ERROR();
      }
      int tx = col.right ? cx + col.width - col.inset - font.width(text) : cx;
      g.text(font, text, tx, ty, ink, false);
      cx += col.width;
    }
  }

  @Override
  protected void updateWidgetNarration(NarrationElementOutput out) {
    int i = indexOf(selected.get());
    String text =
        i < 0
            ? rows.size() + (rows.size() == 1 ? " recording" : " recordings") + ". Use arrow keys to select."
            : String.join(", ", rows.get(i).cells);
    out.add(NarratedElementType.TITLE, Component.literal(text));
  }
}
