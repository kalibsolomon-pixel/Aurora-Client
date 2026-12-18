package dev.phenomena.gui.components;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.memory.MemoryClips;
import com.aurora.client.memory.MemoryPreview;
import com.aurora.client.pulsar.PulsarMemory;
import com.aurora.client.ui.util.WordWrap;
import com.mojang.blaze3d.platform.InputConstants;
import dev.phenomena.PulsarLabels;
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
public final class FightList extends NativeGui.WidgetBase {
  private static final int INSET = 8;
  public static final int HEADER = 15;
  private final List<FightRecord> rows;
  private final PulsarMemory.Catalog<MemoryClips.Entry> clips;
  private final Map<Integer, String[]> formatted = new HashMap<>();
  private final Map<Integer, String> titles = new HashMap<>();
  private final Supplier<String> selected;
  private final Consumer<String> onSelect, onOpen;
  private final BiConsumer<Integer, Integer> reveal;
  private final int rowHeight;
  private int rowScroll;
  private int selectedIndex = -1;
  private String selection;
  private static final String[] TITLES = {"Recording", "Result", "Duration", "Accuracy", "Reach"};
  private final int[] widths = new int[TITLES.length];
  private int columnsWidth = -1, columnsStyle, previewWidth;

  public FightList(
      List<FightRecord> fights,
      PulsarMemory.Catalog<MemoryClips.Entry> clips,
      int rowHeight,
      Supplier<String> selected,
      Consumer<String> onSelect,
      Consumer<String> onOpen,
      BiConsumer<Integer, Integer> reveal) {
    super(0, 0, 100, HEADER + Math.max(1, fights.size()) * rowHeight, Component.literal("Recordings"));
    this.clips = clips;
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
      String clip = clips.labels().get(f.id());
      var replay = clips.replays().get(f.id());
      String footage = replay != null ? replay.full() ? "Full replay" : "Partial replay"
          : clips.incompatible().containsKey(f.id()) ? "Other version" : null;
      String who = f.manual() ? "Manual session" : PulsarLabels.opponent(f);
      boolean includesOpponent = clip != null && clip.startsWith("Fight vs " + who + " · ");
      String recording = clip == null ? who : (f.manual() || includesOpponent) ? clip : who + " · " + clip;
      String when = Format.historyTime(f.startEpochMillis());
      return new String[] {
        recording,
        Format.result(f),
        Format.duration(f.durationNanos()),
        Format.percent(Aggregate.trendValue(f, TrendMetric.ACCURACY)),
        Format.meters(Aggregate.trendValue(f, TrendMetric.REACH)),
        when + (footage == null ? "" : " · " + footage)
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
    titles.clear();
    columnsWidth = width;
    columnsStyle = style;
    int space = width - INSET * 2;
    String[] samples = {"Manual session", "No result (set by you)", "00m 00s", "100.0%", "0.00 m"};
    for (int i = 1; i < widths.length; i++) {
      widths[i] = Math.max(font.width(TITLES[i]), font.width(samples[i])) + 12;
      space -= widths[i];
    }
    int first = Math.max(font.width(samples[0]), com.aurora.client.ui.util.AuroraFontRenderer.captionWidth(
        font, "0000-00-00 00:00:00")) + 14;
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
    // Keep dates and coverage visible first. The thumbnail uses the free end of the first column.
    int label = com.aurora.client.ui.util.AuroraFontRenderer.captionWidth(font, "0000-00-00 00:00:00 · Other version");
    previewWidth = Math.min(36, Math.max(0, space - label - 15));
    if (previewWidth < 24) previewWidth = 0;
  }

  public int indexOf(String id) {
    if (id == null) return -1;
    if (selectedIndex >= 0 && rows.get(selectedIndex).id().equals(id)) return selectedIndex;
    for (int i = 0; i < rows.size(); i++) if (rows.get(i).id().equals(id)) return remember(i);
    return -1;
  }

  // Pointer and keyboard navigation already know the row. Reuse it across focus and action updates.
  private int remember(int index) {
    if (index != selectedIndex) selection = null;
    return selectedIndex = index;
  }

  private boolean selectionHidden() {
    int i = indexOf(selected.get());
    if (i < 0) return false;
    int top = HEADER + i * rowHeight - rowScroll;
    return top + rowHeight <= HEADER || top >= height;
  }

  public String selectedDescription() {
    int index = indexOf(selected.get());
    if (index < 0) return "";
    if (selection == null)
      selection = "Selected · " + Format.historyTime(rows.get(index).startEpochMillis()) + " · " + cells(index)[0];
    return selection;
  }

  public void scrollRows(int pixels) { rowScroll = pixels; }

  private int rowOrigin() { return getY() + HEADER - rowScroll; }

  /** A long list cannot fit in the viewport. Focus follows the active row, including on rebuild. */
  public void revealSelection() {
    int i = indexOf(selected.get());
    int top = rowOrigin() + Math.max(0, i) * rowHeight;
    reveal.accept(i < 0 ? getY() : top, top + rowHeight);
  }

  private int rowAt(double y) {
    if (y < getY() + HEADER) return -1;
    int i = (int) Math.floor((y - rowOrigin()) / rowHeight);
    return i >= 0 && i < rows.size() ? i : -1;
  }

  @Override
  public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
    if (!Viewport.contains(e.x(), e.y()) || !isMouseOver(e.x(), e.y()) || e.button() != InputConstants.MOUSE_BUTTON_LEFT)
      return false;
    int i = rowAt(e.y());
    if (i < 0) {
      if (selectionHidden()) revealSelection();
      return true;
    }
    remember(i);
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
    return isFocused() && navigate(e);
  }

  /** Also used while the History search owns text input and caret movement. */
  public boolean navigate(KeyEvent e) {
    if (rows.isEmpty()) return false;
    int i = indexOf(selected.get());
    int page = Viewport.get() == null ? 1 : Math.max(1, (Math.min(height - HEADER, Viewport.get().h()) - 16) / rowHeight);
    switch (e.key()) {
      case InputConstants.KEY_HOME -> i = 0;
      case InputConstants.KEY_END -> i = rows.size() - 1;
      case InputConstants.KEY_PAGEUP -> i = Math.max(0, i - page);
      case InputConstants.KEY_PAGEDOWN -> i = Math.min(rows.size() - 1, i + page);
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
    remember(i);
    onSelect.accept(rows.get(i).id());
    int top = rowOrigin() + i * rowHeight;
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
    drawCells(g, font, TITLES, y + 3, -1);
    if (isHovered() && my >= y && my < y + HEADER && selectionHidden())
      com.aurora.client.ui.component.TooltipPresenter.offer(this, -1,
          selectedDescription() + " · Click to return to this recording", x, y, width, HEADER);
    Pixel.fillLogical(g, x, y + HEADER - 1, x + width, y + HEADER, Theme.BORDER_SOFT());
    if (rows.isEmpty()) {
      g.text(
          font, "No recordings match.", x + 4, y + HEADER + (rowHeight - 8) / 2, Theme.MUTED(), false);
      return;
    }
    var view = Viewport.get();
    int first = 0, last = rows.size() - 1;
    if (view != null) {
      int top = Math.max(view.y(), y + HEADER);
      first = Math.max(0, (top - rowOrigin()) / rowHeight);
      last = Math.min(rows.size() - 1, (view.bottom() - 1 - rowOrigin()) / rowHeight);
    }
    com.aurora.client.ui.util.MenuScaleContext.enableScissor(g, x, y + HEADER, x + width, y + height);
    String sel = selected.get();
    int hovered = isHovered() ? rowAt(my) : -1;
    for (int i = first; i <= last; i++) {
      var row = rows.get(i);
      int ry = rowOrigin() + i * rowHeight;
      // Avoid a stray selection marker when only the first pixels enter the fade.
      if (view != null && view.bottom() - ry < 5) break;
      boolean isSel = row.id().equals(sel);
      if (isSel) {
        Pixel.rounded(g, x + 1, ry + 1, width - 2, rowHeight - 2, Theme.radiusSmall(), com.aurora.client.ui.component.MaterialSurface.inspectorSelection());
        Pixel.rounded(g, x + 1, ry + 2, 2, rowHeight - 4, Theme.radiusSmall(), Theme.accent());
      } else if (i == hovered)
        Pixel.rounded(g, x + 1, ry + 1, width - 2, rowHeight - 2, Theme.radiusSmall(), Theme.SURFACE_2());
      else if (i > 0) com.aurora.client.ui.component.MaterialSurface.groove(g, x + 4, ry, width - 8);
      var values = cells(i);
      boolean clipped = drawCells(g, font, values, ry + (rowHeight - 8) / 2, i);
      if (i == hovered && clipped)
        com.aurora.client.ui.component.TooltipPresenter.offer(
            this, i, String.join(" · ", values), x, ry, width, rowHeight);
    }
    g.disableScissor();
    if (KButton.keyboardFocus(this))
      Pixel.outline(g, x, y, width, height, 0, 1, Theme.alpha(Theme.accent(), 0x90));
  }

  private boolean drawCells(GuiGraphicsExtractor g, Font font, String[] values, int ty, int row) {
    boolean header = row < 0;
    int x = getX() + INSET;
    boolean clipped = false;
    for (int i = 0; i < widths.length; i++) {
      int w = widths[i];
      if (w == 0) { clipped = true; continue; }
      int reserve = 0;
      if (i == 0 && !header && previewWidth > 0) {
        var id = rows.get(row).id();
        var replay = clips.replays().get(id);
        var clip = replay != null ? replay.best().item() : clips.incompatible().get(id);
        if (clip != null) {
          int height = Math.round(previewWidth * 9f / 16);
          MemoryPreview.draw(g, font, clip, x + w - 10 - previewWidth, ty + 4 - height / 2, previewWidth, height);
          reserve = previewWidth + 5;
        }
      }
      int titleRoom = w - 10 - reserve;
      boolean numeric = i >= 2;
      String text = !header && i == 0
          ? titles.computeIfAbsent(row, key -> fitTitle(font, values[0], titleRoom))
          : KButton.fit(font, values[i], w - (numeric ? 6 : 10));
      clipped |= !text.equals(values[i]);
      int ink = header ? Theme.MUTED() : Theme.TEXT();
      if (!header && i == 1) {
        ink = Theme.MUTED();
        if (values[i].equals("Win (confirmed)")) ink = Theme.OK();
        else if (values[i].equals("Loss (confirmed)")) ink = Theme.ERROR();
      }
      int tx = numeric ? x + w - font.width(text) : x;
      if (i == 0 && !header) {
        g.text(font, text, tx, ty - 5, ink, false);
        String date = Blocks.fitCaption(font, values[5], titleRoom);
        clipped |= !date.equals(values[5]);
        g.text(font, Blocks.caption(date), tx,
            Blocks.captionY(font, ty + 6, -1), Theme.MUTED(), false);
      } else g.text(font, text, tx, ty, ink, false);
      x += w;
    }
    return clipped;
  }

  private static String fitTitle(Font font, String title, int width) {
    if (font.width(title) <= width) return title;
    var lines = WordWrap.lines(title, width, 1, font::width);
    return lines.isEmpty() ? "" : lines.getFirst();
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
