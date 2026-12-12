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
  private static final int INSET = 8;
  public static final int HEADER = 15;
  private final List<FightRecord> rows;
  private final Map<Integer, String[]> formatted = new HashMap<>();
  private final Supplier<String> selected;
  private final Consumer<String> onSelect, onOpen;
  private final BiConsumer<Integer, Integer> reveal;
  private final int rowHeight;
  private static final String[] TITLES = {"Opponent", "Result", "Duration", "Accuracy", "Reach"};
  private final int[] widths = new int[TITLES.length];
  private int columnsWidth = -1, columnsStyle;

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
    rows = List.copyOf(fights);
  }

  /** Only visible rows pay for date and number formatting, once per layout. */
  private String[] cells(int index) {
    return formatted.computeIfAbsent(index, i -> {
      var f = rows.get(i);
      return new String[] {
        f.manual() ? "Manual session" : Format.opponent(f.opponentLabel(), f.opponent()),
        Format.result(f),
        Format.duration(f.durationNanos()),
        Format.percent(Aggregate.trendValue(f, TrendMetric.ACCURACY)),
        Format.meters(Aggregate.trendValue(f, TrendMetric.REACH)),
        Format.dateTime(f.startEpochMillis())
      };
    });
  }

  public static int heightFor(int count, int rowHeight) {
    return HEADER + Math.max(1, count) * rowHeight;
  }

  /** Keep the result and its evidence visible. The date sits under the opponent at every width. */
  private void layoutColumns(Font font) {
    int style = com.aurora.client.ui.util.AuroraFontRenderer.styleKey();
    if (columnsWidth == width && columnsStyle == style) return;
    columnsWidth = width;
    columnsStyle = style;
    int space = width - INSET * 2;
    String[] samples = {"Manual session", "No result (set by you)", "00m 00s", "100.0%", "0.00 m"};
    for (int i = 1; i < widths.length; i++) {
      widths[i] = Math.max(font.width(TITLES[i]), font.width(samples[i])) + 12;
      space -= widths[i];
    }
    int first = Math.max(font.width(samples[0]), com.aurora.client.ui.util.AuroraFontRenderer.captionWidth(
        font, "0000-00-00 00:00")) + 14;
    for (int drop : new int[] {2, 4, 3}) {
      if (space >= first) break;
      space += widths[drop];
      widths[drop] = 0;
    }
    if (space < first) {
      int total = space + widths[1];
      space = total / 2;
      widths[1] = total - space;
    }
    widths[0] = space;
  }

  private int indexOf(String id) {
    for (int i = 0; i < rows.size(); i++) if (rows.get(i).id().equals(id)) return i;
    return -1;
  }

  private int rowAt(double y) {
    int i = (int) Math.floor((y - getY() - HEADER) / rowHeight);
    return i >= 0 && i < rows.size() ? i : -1;
  }

  @Override
  public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
    if (!Viewport.contains(e.x(), e.y()) || !isMouseOver(e.x(), e.y()) || e.button() != InputConstants.MOUSE_BUTTON_LEFT)
      return false;
    int i = rowAt(e.y());
    if (i < 0) return true;
    String id = rows.get(i).id();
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
        if (i >= 0) onOpen.accept(rows.get(i).id());
        return true;
      }
      default -> {
        return false;
      }
    }
    if (i < 0) i = 0;
    onSelect.accept(rows.get(i).id());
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
        g, font, TITLES, y + 3, true);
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
      boolean isSel = row.id().equals(sel);
      if (isSel) {
        Pixel.rounded(g, x + 1, ry + 1, width - 2, rowHeight - 2, Theme.radiusSmall(), Theme.SURFACE_HOVER());
        Pixel.rounded(g, x + 1, ry + 2, 2, rowHeight - 4, Theme.radiusSmall(), Theme.accent());
      } else if (i == hovered)
        Pixel.rounded(g, x + 1, ry + 1, width - 2, rowHeight - 2, Theme.radiusSmall(), Theme.SURFACE_2());
      else if (i > 0) com.aurora.client.ui.component.MaterialSurface.groove(g, x + 4, ry, width - 8);
      var values = cells(i);
      drawCells(g, font, values, ry + (rowHeight - 8) / 2, false);
      if (i == hovered)
        com.aurora.client.ui.component.TooltipPresenter.offer(
            this, i, String.join(" · ", values), x, ry, width, rowHeight);
    }
    if (KButton.keyboardFocus(this))
      Pixel.outline(g, x, y, width, height, 0, 1, Theme.alpha(Theme.accent(), 0x90));
  }

  private void drawCells(GuiGraphicsExtractor g, Font font, String[] values, int ty, boolean header) {
    int x = getX() + INSET;
    for (int i = 0; i < widths.length; i++) {
      int w = widths[i];
      if (w == 0) continue;
      boolean numeric = i >= 2;
      String text = KButton.fit(font, values[i], w - (numeric ? 6 : 10));
      int ink = header ? Theme.MUTED() : Theme.TEXT();
      if (!header && i == 1) {
        ink = Theme.MUTED();
        if (values[i].equals("Win (confirmed)")) ink = Theme.OK();
        else if (values[i].equals("Loss (confirmed)")) ink = Theme.ERROR();
      }
      int tx = numeric ? x + w - font.width(text) : x;
      if (i == 0 && !header) {
        g.text(font, text, tx, ty - 5, ink, false);
        g.text(font, Blocks.caption(Blocks.fitCaption(font, values[5], w - 10)), tx,
            Blocks.captionY(font, ty + 6, -1), Theme.MUTED(), false);
      } else g.text(font, text, tx, ty, ink, false);
      x += w;
    }
  }

  @Override
  protected void updateWidgetNarration(NarrationElementOutput out) {
    int i = indexOf(selected.get());
    String text =
        i < 0
            ? rows.size() + (rows.size() == 1 ? " recording" : " recordings") + ". Use arrow keys to select."
            : String.join(", ", cells(i));
    out.add(NarratedElementType.TITLE, Component.literal(text));
  }
}
