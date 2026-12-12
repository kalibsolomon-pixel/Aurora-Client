package dev.phenomena.gui;

import com.aurora.client.memory.MemoryCamera;
import com.aurora.client.memory.MemoryClips;
import com.aurora.client.memory.MemoryViewer;
import com.aurora.client.pulsar.ClipOffers;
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
  private ClipOffers.State state = ClipOffers.State.UNAVAILABLE;
  private int version;

  public int version() { return version; }
  public boolean offered() { return state == ClipOffers.State.AVAILABLE; }
  public boolean saving() { return state == ClipOffers.State.SAVING; }
  public boolean looking() { return clips == null; }
  public PulsarMemory.Match<MemoryClips.Entry> match() { return match; }

  /** Called on page build. No library work for unrelated tabs or unselected lists. */
  public void select(FightRecord fight) {
    if (selected != fight) {
      selected = fight;
      state = fight == null ? ClipOffers.State.UNAVAILABLE : MemoryPrompt.state(fight.id());
      match = find();
    }
    if (clips != null && System.nanoTime() - refreshed >= FRESH_NANOS) refreshed = 0;
    refresh();
  }

  private PulsarMemory.Match<MemoryClips.Entry> find() {
    if (selected == null || clips == null) return null;
    long from = selected.startEpochMillis();
    return PulsarMemory.find(clips, from, from + selected.durationNanos() / 1_000_000,
        SharedConstants.getCurrentVersion().protocolVersion(), selected.id());
  }

  public void refresh() {
    if (selected == null) return;
    var nextState = MemoryPrompt.state(selected.id());
    if (nextState != state) {
      state = nextState;
      version++;
    }
    if (loading || (clips != null && refreshed != 0 && revision == MemoryClips.revision())) return;
    loading = true;
    long requestedRevision = MemoryClips.revision();
    MemoryClips.listLater(Minecraft.getInstance(), list -> {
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
    MemoryPrompt.save(fight.id());
    refresh();
  }

  public void watch(Screen parent) {
    if (match == null) return;
    watch(parent, match.item(), match.offsetMs());
  }

  /** A history shortcut belongs to the file it was calculated for, even during a library refresh. */
  public void watch(Screen parent, MemoryClips.Entry clip, long offsetMs) {
    if (match == null || !match.item().equals(clip)) return;
    MemoryViewer.watch(Minecraft.getInstance(), parent, clip.file(), offsetMs, MemoryCamera.Mode.FOLLOW);
  }
}
