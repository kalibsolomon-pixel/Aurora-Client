package dev.phenomena.gui;

import com.aurora.client.memory.MemoryCamera;
import com.aurora.client.memory.MemoryClips;
import com.aurora.client.memory.MemoryViewer;
import com.aurora.client.pulsar.ClipOffers;
import com.aurora.client.pulsar.PulsarMemory;
import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.recording.MemoryPrompt;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** One dashboard's replay selection. A library read serves all selections made while it runs. */
public final class MemoryLink {
  private static final long FRESH_NANOS = 5_000_000_000L;
  private List<MemoryClips.Entry> clips;
  private PulsarMemory.Catalog<MemoryClips.Entry> catalog = new PulsarMemory.Catalog<>(Map.of(), Map.of(), Map.of());
  private boolean listing;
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

  /** One index per library refresh, shared by the visible rows and History search. */
  public Map<String, String> searchNames() { return catalog.searchNames(); }

  public Map<String, String> saved() { return catalog.labels(); }

  /** Only suggest switching versions if no playable recording covers the fight. */
  public MemoryClips.Entry otherVersion() {
    return selected == null || match != null ? null : catalog.incompatible().get(selected.id());
  }

  public void select(FightRecord fight) { select(fight, false); }

  public void select(FightRecord fight, boolean listing) {
    this.listing = listing;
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

  /** Recompute visible labels without waiting for a disk refresh when privacy settings change. */
  public void refreshLabels() {
    if (clips != null) catalog = PulsarMemory.catalog(clips, SharedConstants.getCurrentVersion().protocolVersion());
  }

  public void refresh() {
    if (selected == null && !listing) return;
    var nextState = selected == null ? ClipOffers.State.UNAVAILABLE : MemoryPrompt.state(selected.id());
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
      var updated = PulsarMemory.catalog(clips, SharedConstants.getCurrentVersion().protocolVersion());
      boolean changed = !catalog.equals(updated);
      if (initial || !Objects.equals(match, next) || changed) version++;
      if (changed) catalog = updated;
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
