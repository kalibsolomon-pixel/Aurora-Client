package dev.phenomena.gui.screens;

import static com.aurora.client.memory.MemoryNotices.duration;
import static com.aurora.client.ui.util.AuroraFontRenderer.*;

import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.TooltipPresenter;
import dev.phenomena.analytics.Format;
import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.gui.components.Blocks.Block;
import dev.phenomena.gui.components.KButton;
import dev.phenomena.gui.components.Viewport;
import dev.phenomena.gui.theme.Theme;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** The latest fight on Overview, or the selected recording in History. */
final class ReplayRow {
  private ReplayRow() {}

  static void add(Content c, FightRecord fight, boolean latest) {
    var screen = c.screen;
    var link = screen.replay;
    var match = link.match();
    var font = screen.getFont();
    String name = fight.manual() ? "Manual session" : Format.opponent(fight.opponentLabel(), fight.opponent());
    String title = latest ? "Latest · " + name + " · " + Format.result(fight) : "Memory";
    String detail = match != null
        ? (match.covers(fight.durationNanos() / 1_000_000) ? "Replay" : "Partial replay")
            + " from " + duration(match.offsetMs()) + " · " + match.item().name()
        : link.offered() ? "Clip available for a limited time"
        : link.looking() ? "Looking for a replay…"
        : latest ? Format.dateTime(fight.startEpochMillis()) + " · " + Format.duration(fight.durationNanos())
        : "No compatible clip overlaps this recording";
    var actions = new java.util.ArrayList<KButton>();
    if (link.offered()) actions.add(new KButton("Save clip", () -> link.save(fight))
        .tooltip("Save the clip offered in chat. Both buttons save the same footage."));
    if (match != null) actions.add(new KButton("Watch in Memory", () -> link.watch(screen))
        .tooltip("Follow your player from " + duration(match.offsetMs()) + ". You’ll be asked before leaving a world."));
    if (latest) actions.add(new KButton("Details", () -> {
      screen.state.openFight(fight.id());
      screen.rebuild();
    }));
    int needed = 0;
    for (var button : actions) {
      int w = font.width(button.getMessage()) + 26;
      button.size(w, c.rowH);
      needed += w + 4;
    }
    boolean stack = c.width - needed < 154;
    int rowWidth = stack ? c.width : c.width - needed - 7;
    int textW = rowWidth - 16;
    int top = c.y(), h = c.compact ? 29 : 34;
    var heading = role(ellipsizeRole(font, title, textW, Role.HEADING), Role.HEADING);
    var caption = caption(ellipsizeCaption(font, detail, textW));
    c.block(h, rowWidth, new Block() {
      @Override public List<String> narration() { return List.of(title + ". " + detail); }

      @Override public void render(GuiGraphicsExtractor g, int x, int y, int w, int height, int mx, int my) {
        MaterialSurface.inset(g, x, y, c.width, height, Theme.radiusSmall(), false);
        int mid = y + height / 2;
        g.text(font, heading, x + 8, mid - 10, Theme.TEXT(), false);
        g.text(font, caption, x + 8, captionY(font, mid + 2, -1), Theme.MUTED(), false);
        if (Viewport.contains(mx, my) && TooltipPresenter.hit(x, y, textW + 8, height, mx, my))
          TooltipPresenter.offer(this, title + ". " + detail, x, y, w, height);
      }
    });
    if (stack && !actions.isEmpty()) {
      for (var button : actions) button.content();
      c.row(actions.toArray(KButton[]::new));
      return;
    }
    int right = rowWidth;
    for (var button : actions) {
      right += 4;
      c.add(button.content(), right, top + (h - c.rowH) / 2, button.getWidth(), c.rowH);
      right += button.getWidth();
    }
  }
}
