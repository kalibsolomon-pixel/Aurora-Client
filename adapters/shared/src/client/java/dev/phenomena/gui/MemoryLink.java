package dev.phenomena.gui;

import com.aurora.client.memory.MemoryCamera;
import com.aurora.client.memory.MemoryClips;
import com.aurora.client.memory.MemoryViewer;
import com.aurora.client.pulsar.PulsarMemory;
import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.recording.MemoryPrompt;
import java.util.List;
import java.util.Objects;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** One dashboard's replay selection. A library read serves all selections made while it runs. */
public final class MemoryLink {
  private static final long FRESH_NANOS = 5_000_000_000L;
  private List<MemoryClips.Entry> clips;
  private long refreshed, revision;
  private boolean loading;
  private FightRecord selected;
  private PulsarMemory.Match<MemoryClips.Entry> match;
  private boolean offered;
  private int version;
  private int generation;

  public int version() { return version; }
  public boolean offered() { return offered; }
  public boolean looking() { return clips == null; }
  public PulsarMemory.Match<MemoryClips.Entry> match() { return match; }

  /** Called on page build. No library work for unrelated tabs or unselected lists. */
  public void select(FightRecord fight) {
    if (selected != fight) {
      selected = fight;
      offered = fight != null && MemoryPrompt.available(fight.id());
      match = find();
    }
    if (clips != null && System.nanoTime() - refreshed >= FRESH_NANOS) refreshed = 0;
    refresh();
  }

  private PulsarMemory.Match<MemoryClips.Entry> find() {
    if (selected == null || clips == null) return null;
    long from = selected.startEpochMillis();
    return PulsarMemory.find(clips, from, from + selected.durationNanos() / 1_000_000,
        SharedConstants.getCurrentVersion().protocolVersion());
  }

  public void refresh() {
    if (selected == null) return;
    boolean available = MemoryPrompt.available(selected.id());
    if (available != offered) {
      offered = available;
      version++;
      if (!available) refreshed = 0;
    }
    if (loading || (clips != null && refreshed != 0 && revision == MemoryClips.revision())) return;
    loading = true;
    int request = ++generation;
    long requestedRevision = MemoryClips.revision();
    MemoryClips.listLater(Minecraft.getInstance(), list -> {
      if (request != generation) return;
      boolean initial = clips == null;
      clips = list;
      refreshed = System.nanoTime();
      revision = requestedRevision;
      loading = false;
      var next = find();
      if (initial || !Objects.equals(match, next)) version++;
      match = next;
    });
  }

  public void save(FightRecord fight) {
    if (MemoryPrompt.save(fight.id()) == 1) {
      Notices.post("Saving clip to Memory…", Notices.Level.INFO);
      // The next scan follows the save in Memory's FIFO queue.
      loading = false;
      clips = null;
      match = null;
      version++;
    }
    refresh();
  }

  public void watch(Screen parent) {
    if (match == null) return;
    MemoryViewer.watch(Minecraft.getInstance(), parent, match.item().file(), match.offsetMs(), MemoryCamera.Mode.FOLLOW);
  }
}
