package dev.phenomena.gui;

import com.aurora.client.memory.MemoryTimeline;
import dev.phenomena.PhenomenaClient;
import dev.phenomena.analytics.FightAnalytics;
import com.aurora.client.memory.MemoryClips;
import com.aurora.client.memory.MemoryViewer;
import com.aurora.client.pulsar.ClipOffers;
import com.aurora.client.pulsar.PulsarMemory;
import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.recording.MemoryPrompt;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** One dashboard's replay selection. A library read serves all selections made while it runs. */
public final class MemoryLink {
  private static final long FRESH_NANOS = 5_000_000_000L;
  private record Library(List<MemoryClips.Entry> clips, PulsarMemory.Index<MemoryClips.Entry> index,
      boolean incomplete, long historyVersion, Map<String, PulsarMemory.Replay<MemoryClips.Entry>> replays) {}
  private Library library;
  private PulsarMemory.Catalog<MemoryClips.Entry> catalog = PulsarMemory.catalog(List.of(), -1);
  private boolean listing;
  private long refreshed, revision;
  private boolean loading;
  private FightRecord selected;
  private PulsarMemory.Match<MemoryClips.Entry> match;
  private List<PulsarMemory.Match<MemoryClips.Entry>> choices = List.of();
  private int choice;
  private String preferredFight;
  private Path preferred;
  private List<PulsarMemory.Moment> reviewMoments;
  private ClipOffers.State state = ClipOffers.State.UNAVAILABLE;
  private int version;

  public int version() { return version; }
  public boolean offered() { return state == ClipOffers.State.AVAILABLE; }
  public boolean saving() { return state == ClipOffers.State.SAVING; }
  public boolean looking() { return library == null || loading && incomplete(); }
  public boolean incomplete() { return library != null && library.incomplete(); }

  public void retry() {
    if (loading) return;
    refreshed = 0;
    version++;
    refresh();
  }
  public PulsarMemory.Match<MemoryClips.Entry> match() { return match; }

  /** One index per library refresh, shared by the visible rows and History search. */
  public PulsarMemory.Catalog<MemoryClips.Entry> catalog() { return catalog; }

  public boolean checkingHistory() {
    return library == null || library.historyVersion() != PhenomenaClient.historyVersion;
  }

  /** Only suggest switching versions if no playable recording covers the fight. */
  public MemoryClips.Entry otherVersion() {
    return selected == null || match != null ? null : catalog.incompatible().get(selected.id());
  }

  public void select(FightRecord fight) { select(fight, false); }

  public void select(FightRecord fight, boolean listing) {
    if (selected != fight || this.listing != listing) {
      this.listing = listing;
      selected = fight;
      reviewMoments = null;
      state = fight == null ? ClipOffers.State.UNAVAILABLE : MemoryPrompt.state(fight.id());
      resolve();
    }
    // Only time-expire the library snapshot when the previous scan was incomplete; otherwise
    // MemoryClips.revision() tracks every save/rename/delete without polling disk every 5 seconds.
    if (library != null && library.incomplete() && System.nanoTime() - refreshed >= FRESH_NANOS) refreshed = 0;
    refresh();
  }

  public String selectedId() { return selected == null ? null : selected.id(); }
  public List<PulsarMemory.Match<MemoryClips.Entry>> choices() { return choices; }
  public int choice() { return choice; }

  public void prefer(String fightId, Path file) {
    preferredFight = fightId;
    preferred = file;
  }

  public void choose(PulsarMemory.Match<MemoryClips.Entry> target) {
    int index = choices.indexOf(target);
    if (index < 0 || selected == null) return;
    prefer(selected.id(), target.item().file());
    choice = index;
    match = target;
    reviewMoments = null;
    version++;
  }

  private void resolve() {
    choice = 0;
    choices = List.of();
    if (selected != null && library != null) {
      long from = selected.startEpochMillis();
      long to = from + selected.durationNanos() / 1_000_000;
      boolean restore = preferred != null && selected.id().equals(preferredFight);
      if (listing && !restore && !checkingHistory()) {
        var replay = library.replays().get(selected.id());
        if (replay != null) choices = List.of(replay.best());
      } else {
        choices = library.index().matches(from, to, selected.id());
        if (restore) {
          for (int i = 0; i < choices.size(); i++) {
            if (preferred.equals(choices.get(i).item().file())) {
              choice = i;
              break;
            }
          }
        }
      }
    }
    var next = choices.isEmpty() ? null : choices.get(choice);
    if (!Objects.equals(match, next)) reviewMoments = null;
    match = next;
  }

  /** Recompute visible labels without waiting for a disk refresh when privacy settings change. */
  public void refreshLabels() {
    if (library != null) catalog = PulsarMemory.catalog(library.clips(),
        SharedConstants.getCurrentVersion().protocolVersion(), library.replays());
  }

  public void refresh() {
    if (selected == null && !listing) return;
    var nextState = selected == null ? ClipOffers.State.UNAVAILABLE : MemoryPrompt.state(selected.id());
    if (nextState != state) {
      state = nextState;
      version++;
    }
    if (loading || (!checkingHistory() && refreshed != 0 && revision == MemoryClips.revision())) return;
    loading = true;
    long requestedRevision = MemoryClips.revision();
    Library previous = library;
    int protocol = SharedConstants.getCurrentVersion().protocolVersion();
    long historyVersion = PhenomenaClient.historyVersion;
    var fights = List.copyOf(PhenomenaClient.history);
    MemoryClips.scanLater(Minecraft.getInstance(), scan -> {
      boolean reuse = previous != null && previous.clips().equals(scan.entries());
      if (reuse && previous.historyVersion() == historyVersion && previous.incomplete() == scan.incomplete()) return previous;
      var index = reuse ? previous.index() : new PulsarMemory.Index<>(scan.entries(), protocol);
      return new Library(scan.entries(), index, scan.incomplete(), historyVersion, index.coverage(fights));
    }, snapshot -> {
      library = snapshot;
      refreshed = System.nanoTime();
      revision = requestedRevision;
      loading = false;
      if (previous == snapshot) {
        if (snapshot.incomplete()) version++;
        return;
      }
      resolve();
      catalog = PulsarMemory.catalog(snapshot.clips(), protocol, snapshot.replays());
      version++;
    });
  }

  public void save(FightRecord fight) {
    MemoryPrompt.save(fight.id());
    refresh();
  }

  /** Details already resolved these offsets for the chart and shortcuts. */
  public void reviewMoments(MemoryClips.Entry clip, List<PulsarMemory.Moment> moments) {
    if (match != null && match.item().equals(clip)) reviewMoments = moments;
  }

  public void watch(Screen parent) {
    if (match == null) return;
    watch(parent, match.item(), match.offsetMs());
  }

  /** A history shortcut belongs to the file it was calculated for, even during a library refresh. */
  public void watch(Screen parent, MemoryClips.Entry clip, long offsetMs) {
    if (match == null || !match.item().equals(clip)) return;
    var fight = selected;
    var moments = reviewMoments;
    var full = moments == null ? DataCache.full(fight.id()) : null;
    var store = PhenomenaClient.store;
    // Loading, analysis and label formatting run on Memory's worker. Capture no screen or live world.
    var review = new MemoryViewer.Review(clip.meta(), () -> {
      try {
        if (moments != null) return PulsarMemory.reviewMarkers(moments);
        var recording = full != null ? full : store == null ? null : store.readOne(fight.id());
        if (recording == null) return List.<MemoryTimeline.Marker>of();
        var stats = FightAnalytics.of(recording);
        return PulsarMemory.reviewMarkers(PulsarMemory.attacks(clip.meta(), fight.startEpochMillis(), stats));
      } catch (java.io.IOException | RuntimeException unavailable) {
        PhenomenaClient.LOG.debug("Pulsar attack markers unavailable", unavailable);
        return List.of();
      }
    });
    MemoryViewer.watchReview(Minecraft.getInstance(), parent, clip.file(), offsetMs, review);
  }
}
