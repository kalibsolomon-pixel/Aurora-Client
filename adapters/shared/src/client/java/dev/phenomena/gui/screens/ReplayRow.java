package dev.phenomena.gui.screens;

import static com.aurora.client.memory.MemoryNotices.duration;
import static com.aurora.client.ui.util.AuroraFontRenderer.*;

import com.aurora.client.memory.MemoryPreview;
import dev.phenomena.gui.components.Blocks;
import com.aurora.client.ui.component.TooltipPresenter;
import dev.phenomena.PulsarLabels;
import dev.phenomena.analytics.Format;
import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.gui.components.Blocks.Block;
import dev.phenomena.gui.components.KButton;
import dev.phenomena.gui.components.Viewport;
import dev.phenomena.gui.theme.Theme;
import dev.phenomena.recording.MemoryPrompt;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** The latest fight on Overview, or the selected recording in History. */
final class ReplayRow {
  private ReplayRow() {}

  static void add(Content c, FightRecord fight, boolean latest) {
    var screen = c.screen;
    var link = screen.replay;
    var match = link.match();
    var other = link.otherVersion();
    var font = screen.getFont();
    String name = fight.manual() ? "Manual session" : PulsarLabels.opponent(fight);
    var clip = match == null ? other : match.item();
    boolean preview = clip != null;
    String title = latest ? "Latest · " + name + (fight.manual() ? "" : " · " + Format.result(fight))
        : clip != null && !link.saving() && !link.offered() ? clip.title().text() : "Memory";
    var offer = MemoryPrompt.available(fight.id());
    long expiresAt = offer == null ? 0 : offer.expiresAt();
    String detail = link.saving() ? "Saving clip to Memory…"
        : offer != null ? duration(offer.clip().durationMs()) + " clip · Save within "
        : match != null ? (match.covers(fight.durationNanos() / 1_000_000) ? "Replay"
            : "Partial replay · " + Format.duration(match.overlapMs() * 1_000_000) + " covered")
            + (match.offsetMs() == 0 ? "" : " from " + duration(match.offsetMs()))
            + " · " + (latest ? clip.title().text() : duration(clip.meta().footageMs()) + " in Memory")
        : other != null ? "Needs Minecraft " + other.meta().minecraftVersion() + " · "
            + (latest ? other.title().text() : duration(other.meta().footageMs()) + " in Memory")
        : link.looking() ? "Looking for a replay…"
        : link.incomplete() ? "Couldn’t check every Memory clip"
        : latest ? Format.dateTime(fight.startEpochMillis()) + " · " + Format.duration(fight.durationNanos())
        : "No compatible clip overlaps this recording";
    var actions = new java.util.ArrayList<KButton>();
    if (link.offered()) actions.add(new KButton("Save clip", () -> link.save(fight))
        .tooltip("Save the clip offered in chat. Both buttons save the same footage."));
    if (!latest && !link.offered() && !link.saving() && link.choices().size() > 1) {
      var choices = link.choices();
      int selected = link.choice();
      String label = "Clip " + (selected + 1) + " of " + choices.size();
      var options = new java.util.ArrayList<String>(choices.size());
      for (var option : choices) {
        String coverage = option.covers(fight.durationNanos() / 1_000_000)
            ? (fight.manual() ? "Full session" : "Full fight")
            : Format.duration(option.overlapMs() * 1_000_000) + " covered";
        options.add((options.size() + 1) + ". " + coverage + " · " + option.item().title().text());
      }
      actions.add(screen.dropdown("replay-choice", () -> label, options, () -> selected,
          i -> link.choose(choices.get(i))).tooltip("Switch recording. The first clip has the most coverage."));
    }
    if (match != null && !link.offered() && !link.saving()) actions.add(new KButton("Watch in Memory", () -> link.watch(screen))
        .tooltip("Follow your player from " + duration(match.offsetMs()) + ". You’ll be asked before leaving a world."));
    if (other != null && !link.offered() && !link.saving())
      actions.add(new KButton("Find clip", screen::locateClip)
          .tooltip("Find this clip in Memory Library. Playback needs Minecraft " + other.meta().minecraftVersion() + "."));
    if (clip == null && link.incomplete() && !link.offered() && !link.saving())
      actions.add(new KButton("Retry", link::retry).enabled(!link.looking()).tooltip("Check Memory Library again for a replay."));
    if (latest) actions.add(new KButton("Details", () -> {
      screen.state.openFight(fight.id());
      screen.rebuild();
    }));
    int needed = 0;
    for (var button : actions) {
      int w = Math.max(button.getWidth(), font.width(button.getMessage()) + 26);
      button.size(w, c.rowH);
      needed += w + 4;
    }
    boolean stack = c.width - needed < 154;
    int rowWidth = stack ? c.width : c.width - needed - 7;
    int top = c.y(), h = preview ? (c.compact ? 36 : 42) : (c.compact ? 38 : 42);
    int imageW = preview && rowWidth >= 196 ? Math.round((h - 8) * 16f / 9) : 0;
    int textX = imageW == 0 ? 8 : imageW + 12;
    int textW = rowWidth - textX - 8;
    var heading = role(ellipsizeRole(font, title, textW, Role.HEADING), Role.HEADING);
    c.block(h, rowWidth, new Block() {
      private long shownSeconds = -1;
      private String description;
      private Component fitted;

      private void update() {
        long seconds = expiresAt == 0 ? 0 : Math.max(0, expiresAt - System.currentTimeMillis() + 999) / 1000;
        if (shownSeconds == seconds) return;
        shownSeconds = seconds;
        String line = expiresAt == 0 ? detail : seconds == 0 ? "Offer expired" : detail + duration(seconds * 1000);
        description = title + ". " + line;
        fitted = caption(ellipsizeCaption(font, line, textW));
      }

      @Override public boolean liveNarration() { return expiresAt != 0; }
      @Override public List<String> narration() { update(); return List.of(description); }

      @Override public void render(GuiGraphicsExtractor g, int x, int y, int w, int height, int mx, int my) {
        Blocks.panel(g, x, y, c.width, height);
        if (imageW > 0) MemoryPreview.draw(g, font, clip, x + 4, y + 4, imageW, height - 8);
        int mid = y + height / 2;
        g.text(font, heading, x + textX, mid - 10, Theme.TEXT(), false);
        update();
        g.text(font, fitted, x + textX, captionY(font, mid + 2, -1), Theme.MUTED(), false);
        if (Viewport.contains(mx, my) && TooltipPresenter.hit(x, y, rowWidth, height, mx, my))
          TooltipPresenter.offer(this, description, x, y, w, height);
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
