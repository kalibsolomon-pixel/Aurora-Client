package dev.phenomena.gui;

import com.aurora.client.memory.MemoryTimeline;
import dev.phenomena.PhenomenaClient;
import dev.phenomena.analytics.FightAnalytics;
import com.aurora.client.memory.MemoryClips;
import com.aurora.client.memory.MemoryViewer;
import com.aurora.client.pulsar.ClipOffers;
import com.aurora.client.pulsar.PulsarMemory;
import com.aurora.client.util.StreamerMode;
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
  private static final PulsarMemory.Catalog<MemoryClips.Entry> EMPTY = PulsarMemory.catalog(List.of(), -1);

  record Library(List<MemoryClips.Entry> clips, PulsarMemory.Index<MemoryClips.Entry> index,
      boolean incomplete, long historyVersion, int protocol, boolean hidden,
      PulsarMemory.Catalog<MemoryClips.Entry> catalog) {
    static Library prepare(MemoryClips.Scan scan, Library previous, int protocol,
        long historyVersion, List<FightRecord> fights, boolean hidden) {
      boolean reuse = previous != null && previous.protocol == protocol && previous.clips.equals(scan.entries());
      if (reuse && previous.historyVersion == historyVersion && previous.incomplete == scan.incomplete())
        return previous.forPrivacy(hidden);
      var index = reuse ? previous.index : new PulsarMemory.Index<>(scan.entries(), protocol);
      return new Library(scan.entries(), index, scan.incomplete(), historyVersion, protocol, hidden,
          labels(scan.entries(), protocol, index.coverage(fights), hidden));
    }

    private static PulsarMemory.Catalog<MemoryClips.Entry> labels(List<MemoryClips.Entry> clips,
        int protocol, Map<String, PulsarMemory.Replay<MemoryClips.Entry>> replays, boolean hidden) {
      return PulsarMemory.catalog(clips, protocol, replays, entry -> entry.title(hidden).text(),
          entry -> entry.title(hidden).searchName(entry.displayName(hidden)));
    }

    /** A privacy toggle during a scan must take effect before the snapshot is published. */
    Library forPrivacy(boolean hideNames) {
      if (hidden == hideNames) return this;
      return new Library(clips, index, incomplete, historyVersion, protocol, hideNames,
          labels(clips, protocol, catalog.replays(), hideNames));
    }
  }
  private Library library;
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
  public PulsarMemory.Catalog<MemoryClips.Entry> catalog() { return library == null ? EMPTY : library.catalog(); }

  public boolean checkingHistory() {
    return library == null || library.historyVersion() != PhenomenaClient.historyVersion;
  }

  /** Only suggest switching versions if no playable recording covers the fight. */
  public MemoryClips.Entry otherVersion() {
    return selected == null || match != null ? null : catalog().incompatible().get(selected.id());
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
        var replay = library.catalog().replays().get(selected.id());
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
    if (library != null) library = library.forPrivacy(StreamerMode.hideOtherNames());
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
    boolean hidden = StreamerMode.hideOtherNames();
    MemoryClips.scanLater(Minecraft.getInstance(),
        scan -> Library.prepare(scan, previous, protocol, historyVersion, fights, hidden), snapshot -> {
      refreshed = System.nanoTime();
      revision = requestedRevision;
      loading = false;
      var next = snapshot.forPrivacy(StreamerMode.hideOtherNames());
      if (library == next) {
        if (snapshot.incomplete()) version++;
        return;
      }
      library = next;
      resolve();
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

  /** Open the existing export editor with the recorded fight's hit scenes selected. */
  public void highlights(Screen parent, MemoryClips.Entry clip) {
    if (match == null || !match.item().equals(clip) || selected == null) return;
    MemoryViewer.watchReview(Minecraft.getInstance(), parent, clip.file(), match.offsetMs(),
        new MemoryViewer.Review(clip.meta(), cues(clip, selected, reviewMoments), true));
  }

  public void watch(Screen parent) {
    if (match == null) return;
    watch(parent, match.item(), match.offsetMs());
  }

  /** A history shortcut belongs to the file it was calculated for, even during a library refresh. */
  public void watch(Screen parent, MemoryClips.Entry clip, long offsetMs) {
    if (match == null || !match.item().equals(clip)) return;
    MemoryViewer.watchReview(Minecraft.getInstance(), parent, clip.file(), offsetMs,
        new MemoryViewer.Review(clip.meta(), cues(clip, selected, reviewMoments)));
  }

  private PulsarMemory.Match<MemoryClips.Entry> overlap(FightRecord other) {
    if (match == null || other == null || selected == null || other.id().equals(selected.id())) return null;
    long start = other.startEpochMillis();
    return PulsarMemory.find(List.of(match.item()), start, start + other.durationNanos() / 1_000_000,
        SharedConstants.getCurrentVersion().protocolVersion(), other.id());
  }

  public boolean sharesClip(FightRecord other) { return overlap(other) != null; }

  public void watchBoth(Screen parent, FightRecord other) {
    var earlier = overlap(other);
    if (earlier == null) return;
    var clip = match.item();
    var first = cues(clip, other, null);
    var second = cues(clip, selected, reviewMoments);
    var review = new MemoryViewer.Review(clip.meta(), () -> {
      var combined = new java.util.LinkedHashSet<>(first.get());
      combined.addAll(second.get());
      return List.copyOf(combined);
    });
    MemoryViewer.watchReview(Minecraft.getInstance(), parent, clip.file(),
        Math.min(earlier.offsetMs(), match.offsetMs()), review);
  }

  private static java.util.function.Supplier<List<MemoryTimeline.Marker>> cues(
      MemoryClips.Entry clip, FightRecord fight, List<PulsarMemory.Moment> moments) {
    var full = DataCache.full(fight.id());
    var store = PhenomenaClient.store;
    // Loading, analysis and label formatting run on Memory's worker. Capture no screen or live world.
    return () -> {
      try {
        var recording = full != null ? full : store == null ? null : store.readOne(fight.id());
        if (recording == null) return moments == null ? List.of() : PulsarMemory.reviewMarkers(moments);
        var stats = FightAnalytics.of(recording);
        return PulsarMemory.reviewStats(moments != null ? moments : PulsarMemory.attacks(clip.meta(), fight.startEpochMillis(), stats), stats);
      } catch (java.io.IOException | RuntimeException unavailable) {
        PhenomenaClient.LOG.debug("Pulsar attack markers unavailable", unavailable);
        return moments == null ? List.of() : PulsarMemory.reviewMarkers(moments);
      }
    };
  }
}
