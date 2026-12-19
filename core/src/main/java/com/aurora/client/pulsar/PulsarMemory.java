package com.aurora.client.pulsar;

import com.aurora.client.memory.MemoryClipFile;
import com.aurora.client.memory.MemoryLibrary;
import com.aurora.client.memory.MemoryTimeline;
import dev.phenomena.analytics.FightAnalytics;
import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.combat.events.CombatEvent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Finds the saved Memory clip that shows a Pulsar recording, and where in it the fight begins. */
public final class PulsarMemory {
    /** Playback starts this long before the fight so its opening is on screen. */
    static final long LEAD_IN_MS = 3_000;

    /** The clip to open and the time into it, from its first frame, to start at. */
    public record Match<T extends MemoryLibrary.Item>(T item, long offsetMs, long overlapMs) {
        public boolean covers(long fightMs) { return overlapMs >= Math.max(1, fightMs); }
    }

    private PulsarMemory() {}

    public record Replay<T extends MemoryLibrary.Item>(Match<T> best, boolean full) {}

    public enum ReplayFilter {
        ALL("All recordings"), PLAYABLE("Playable here"), FULL("Full replay"), PARTIAL("Partial replay"),
        OTHER("Other version"), NONE("No replay");

        public final String label;
        ReplayFilter(String label) { this.label = label; }

        public static List<String> options(Catalog<?> catalog, List<FightRecord> matches) {
            int[] counts = new int[values().length];
            counts[ALL.ordinal()] = matches.size();
            for (var match : matches) {
                var replay = catalog.replays().get(match.id());
                if (replay != null) {
                    counts[PLAYABLE.ordinal()]++;
                    counts[(replay.full() ? FULL : PARTIAL).ordinal()]++;
                } else counts[(catalog.incompatible().containsKey(match.id()) ? OTHER : NONE).ordinal()]++;
            }
            var labels = new ArrayList<String>();
            for (var mode : values()) labels.add(mode.label + " (" + counts[mode.ordinal()] + ")");
            return List.copyOf(labels);
        }

        public boolean accepts(Catalog<?> catalog, String id) {
            Replay<?> replay = catalog.replays().get(id);
            return switch (this) {
                case ALL -> true;
                case PLAYABLE -> replay != null;
                case FULL -> replay != null && replay.full();
                case PARTIAL -> replay != null && !replay.full();
                case OTHER -> replay == null && catalog.incompatible().containsKey(id);
                case NONE -> replay == null && !catalog.incompatible().containsKey(id);
            };
        }
    }

    /** History may identify a dedicated clip even when this client cannot decode its packets. */
    public record Catalog<T extends MemoryLibrary.Item>(Map<String, String> labels,
                                                         Map<String, String> searchNames,
                                                         Map<String, T> incompatible,
                                                         Map<String, Replay<T>> replays) {}

    /** Library order breaks ties. A local playable copy always takes precedence over another version. */
    public static <T extends MemoryLibrary.Item> Catalog<T> catalog(List<T> items, int protocol) {
        return catalog(items, protocol, Map.of());
    }

    public static <T extends MemoryLibrary.Item> Catalog<T> catalog(
            List<T> items, int protocol, Map<String, Replay<T>> replays) {
        return catalog(items, protocol, replays, item -> item.title().text(), T::searchName);
    }

    /** A worker can supply labels for a single privacy setting without reading live client config. */
    public static <T extends MemoryLibrary.Item> Catalog<T> catalog(
            List<T> items, int protocol, Map<String, Replay<T>> replays,
            Function<T, String> title, Function<T, String> searchName) {
        var labels = new HashMap<String, String>();
        var names = new HashMap<String, java.util.StringJoiner>();
        var other = new HashMap<String, T>();
        for (T item : items) {
            String id = item.meta().fightId();
            if (id == null) continue;
            if (item.meta().protocolVersion() != protocol) other.putIfAbsent(id, item);
            else {
                labels.putIfAbsent(id, title.apply(item));
                names.computeIfAbsent(id, key -> new java.util.StringJoiner(" ")).add(searchName.apply(item));
            }
        }
        // A continuous recording can cover a fight better than an older dedicated clip.
        replays.forEach((id, replay) -> {
            T best = replay.best().item();
            labels.put(id, title.apply(best));
            if (best.meta().fightId() == null)
                names.computeIfAbsent(id, key -> new java.util.StringJoiner(" ")).add(searchName.apply(best));
        });
        var search = new HashMap<String, String>();
        names.forEach((id, joined) -> search.put(id, joined.toString()));
        other.keySet().removeAll(labels.keySet());
        other.forEach((id, item) -> {
            String version = "MC " + item.meta().minecraftVersion() + " · ";
            labels.put(id, version + title.apply(item));
            search.put(id, version + searchName.apply(item));
        });
        return new Catalog<>(Map.copyOf(labels), Map.copyOf(search), Map.copyOf(other), replays);
    }

    /** The fight clock is always available. Uncovered swings have no clip offsets. */
    public record Moment(long fightMs, long offsetMs, long swingMs, Outcome outcome, double reach, long sequence) {
        public boolean playable() { return swingMs >= 0; }
    }
    public enum Outcome {
        HIT("Hit", MemoryTimeline.Cue.HIT),
        EMPTY("Empty swing", MemoryTimeline.Cue.EMPTY),
        UNCONFIRMED("Unconfirmed", MemoryTimeline.Cue.UNCONFIRMED),
        BLOCKED("Blocked", MemoryTimeline.Cue.BLOCKED);

        public final String label;
        final MemoryTimeline.Cue cue;

        Outcome(String label, MemoryTimeline.Cue cue) {
            this.label = label;
            this.cue = cue;
        }
    }

    /**
     * Index swings once per timeline. The chart and replay markers always use
     * the full list, even when the shortcut row shows only one outcome. Null means all.
     */
    public static final class AttackIndex {
        private final List<Moment> moments;
        private final int[][] groups;

        public AttackIndex(List<Moment> moments) {
            this.moments = List.copyOf(moments);
            groups = new int[Outcome.values().length][];
            int[] counts = new int[groups.length];
            for (Moment m : moments) counts[m.outcome().ordinal()]++;
            for (int i = 0; i < groups.length; i++) groups[i] = new int[counts[i]];
            java.util.Arrays.fill(counts, 0);
            int source = 0;
            for (Moment m : moments) {
                int group = m.outcome().ordinal();
                groups[group][counts[group]++] = source++;
            }
        }

        public int size(Outcome filter) {
            return filter == null ? moments.size() : groups[filter.ordinal()].length;
        }

        public long sequence(int source) { return moments.get(source).sequence(); }

        public int source(Outcome filter, int position) {
            return filter == null ? position : groups[filter.ordinal()][position];
        }

        /** Position in the filtered row, or -1 for a chart point outside the current filter. */
        public int position(Outcome filter, int source) {
            if (source < 0 || source >= moments.size()) return -1;
            if (filter == null) return source;
            return Math.max(-1, java.util.Arrays.binarySearch(groups[filter.ordinal()], source));
        }
    }

    /** Include every recorded outcome, even if a clip is missing or contains a pause. */
    public static List<Moment> attacks(MemoryClipFile.Meta meta, long fightStartMs, FightAnalytics analytics) {
        return attacks(meta, fightStartMs, analytics.hits, analytics.misses, analytics.blocked);
    }

    static List<Moment> attacks(MemoryClipFile.Meta meta, long fightStartMs, List<FightAnalytics.Hit> hits,
                                List<FightAnalytics.Miss> misses, List<FightAnalytics.Blocked> blocked) {
        long[] bounds = span(meta);
        if (bounds == null) meta = null;
        long start = bounds == null ? 0 : fightStartMs - bounds[0];
        List<Moment> result = new ArrayList<>(hits.size() + misses.size() + blocked.size());
        for (var hit : hits) addMoment(result, meta, start, hit.time(), Outcome.HIT, hit.reach(), hit.attackSequence());
        for (var miss : misses) {
            addMoment(result, meta, start, miss.time(), miss.empty() ? Outcome.EMPTY : Outcome.UNCONFIRMED,
                    miss.geometry() ? miss.estimatedReach() : Double.NaN, miss.sequence());
        }
        for (var block : blocked)
            addMoment(result, meta, start, block.time(), Outcome.BLOCKED, Double.NaN, block.sequence());
        result.sort(Comparator.comparingLong(Moment::fightMs).thenComparingLong(Moment::sequence));
        return List.copyOf(result);
    }

    /** Playable subset for callers with only hit and miss samples. */
    public static List<Moment> moments(MemoryClipFile.Meta meta, long fightStartMs,
                                       List<FightAnalytics.Hit> hits, List<FightAnalytics.Miss> misses) {
        return attacks(meta, fightStartMs, hits, misses, List.of()).stream().filter(Moment::playable).toList();
    }

    /** Mark the swing itself. The shortcut starts earlier to show its lead-in. */
    public static List<MemoryTimeline.Marker> reviewMarkers(List<Moment> moments) {
        var markers = new ArrayList<MemoryTimeline.Marker>(moments.size());
        for (var moment : moments) {
            if (!moment.playable()) continue;
            var cue = moment.outcome().cue;
            String label = moment.outcome().label;
            if (Double.isFinite(moment.reach()) && moment.reach() >= 0) {
                label += cue == MemoryTimeline.Cue.HIT ? " · " : " · Estimated ";
                label += dev.phenomena.analytics.Format.meters(moment.reach());
            }
            markers.add(new MemoryTimeline.Marker(moment.swingMs(), label, cue));
        }
        return markers;
    }

    /** Match each swing with nearby attributed incoming damage, never infer a successful reset. */
    public static List<MemoryTimeline.Marker> reviewStats(List<Moment> moments, FightAnalytics stats) {
        var markers = reviewMarkers(moments);
        var incoming = stats.incoming.stream().filter(i -> i.attributed() && i.jumpOffsetTicks() != null)
                .sorted(Comparator.comparingDouble(FightAnalytics.Incoming::time)).toList();
        int index = 0, next = 0;
        String accuracy = Double.isFinite(stats.accuracy()) ? Math.round(stats.accuracy()) + "%" : "-";
        for (Moment moment : moments) {
            if (!moment.playable()) continue;
            double time = moment.fightMs() / 1000.0;
            while (next + 1 < incoming.size() && Math.abs(incoming.get(next + 1).time() - time)
                    <= Math.abs(incoming.get(next).time() - time)) next++;
            String jump = !incoming.isEmpty() && Math.abs(incoming.get(next).time() - time) <= 1
                    ? incoming.get(next).jumpOffsetTicks() + " ticks" : "-";
            var marker = markers.get(index);
            markers.set(index++, new MemoryTimeline.Marker(marker.timeMs(), marker.label()
                    + " | Aim " + accuracy + " | Jump " + jump, marker.cue()));
        }
        return markers;
    }

    /** Resolve by event identity because several swings can round to the same millisecond. */
    public static int momentIndex(List<Moment> moments, double seconds, long sequence) {
        if (!Double.isFinite(seconds) || seconds < 0) return -1;
        long time = Math.round(seconds * 1000);
        int lo = 0, hi = moments.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            Moment m = moments.get(mid);
            if (m.fightMs() < time || m.fightMs() == time && m.sequence() < sequence) lo = mid + 1;
            else hi = mid;
        }
        if (lo >= moments.size()) return -1;
        Moment found = moments.get(lo);
        return found.fightMs() == time && found.sequence() == sequence ? lo : -1;
    }

    private static int firstRangeEndingAtOrAfter(List<MemoryClipFile.Span> ranges, long at) {
        int lo = 0, hi = ranges.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (ranges.get(mid).toMs() < at) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    private static void addMoment(List<Moment> result, MemoryClipFile.Meta meta, long start,
                                  double seconds, Outcome outcome, double reach, long sequence) {
        if (!Double.isFinite(seconds) || seconds < 0) return;
        long fightMs = Math.round(seconds * 1000);
        long at = start + fightMs;
        boolean covered = meta != null && at >= 0 && at <= meta.durationMs();
        long earliest = 0, origin = 0;
        if (covered && !meta.playable().isEmpty()) {
            var ranges = meta.playable();
            int lo = firstRangeEndingAtOrAfter(ranges, at);
            covered = lo < ranges.size() && ranges.get(lo).fromMs() <= at;
            if (covered) {
                earliest = ranges.get(lo).fromMs();
                origin = ranges.getFirst().fromMs();
            }
        }
        if (!covered) {
            result.add(new Moment(fightMs, -1, -1, outcome, reach, sequence));
            return;
        }
        // Give the swing one second of context, without jumping back across a recording pause.
        result.add(new Moment(fightMs, Math.max(earliest, at - 1000) - origin, at - origin, outcome, reach, sequence));
    }

    /** A fight's clip runs on this long after its last action. */
    public static final long TAIL_MS = 1_000;

    /**
     * When the fight's last action happened, on the events' clock, or -1 when it has none: an attack,
     * a hit either way, a shield block, or how it ended (a death, spectator switch, teleport or the
     * opponent leaving). Movement and velocity samples go on after the fight and do not count.
     */
    public static long lastActionNanos(List<CombatEvent> events) {
        long last = -1;
        for (CombatEvent e : events) {
            switch (e.kind()) {
                case ATTACK, HURT, DAMAGE_IN, SHIELD, DEATH, SPECTATOR, TELEPORT, REMOVED ->
                        last = Math.max(last, e.nanoTime());
                default -> { }
            }
        }
        return last;
    }

    /**
     * How far back a clip cut at {@code nowMillis} reaches for a fight that began at {@code
     * fightStartMillis}: the whole fight and the same lead-in Watch in Memory starts from. Memory
     * caps it at what its buffer still holds.
     */
    public static long fightClipMs(long fightStartMillis, long nowMillis) {
        return Math.max(0, nowMillis - fightStartMillis) + LEAD_IN_MS;
    }

    /**
     * The wall-clock span {@code meta} covers, or null when it cannot be placed in time. A clip
     * saved from the buffer ends when it was saved; a recording (and each of its parts) starts then.
     * A trimmed copy keeps its source's time, so where its own content falls is unknown.
     */
    static long[] span(MemoryClipFile.Meta meta) {
        if (meta == null || meta.recordedAt() == null || meta.durationMs() <= 0) return null;
        if (meta.trimmed()) return null;
        try {
            long at = meta.recordedAt().toEpochMilli();
            return MemoryClipFile.KIND_RECORDING.equals(meta.kind())
                    ? new long[] {at, Math.addExact(at, meta.durationMs())}
                    : new long[] {Math.subtractExact(at, meta.durationMs()), at};
        } catch (ArithmeticException outsideTimeline) {
            return null;
        }
    }

    /**
     * The item that shows most of the fight from {@code fromMillis} to {@code toMillis} (the newest
     * on a tie), or null when none overlaps it.
     */
    public static <T extends MemoryLibrary.Item> Match<T> find(List<T> items, long fromMillis, long toMillis) {
        return find(items, fromMillis, toMillis, -1);
    }

    /** Rank only playable files, so an incompatible overlapping recording cannot hide a valid clip. */
    public static <T extends MemoryLibrary.Item> Match<T> find(List<T> items, long fromMillis, long toMillis,
                                                               int protocol) {
        return find(items, fromMillis, toMillis, protocol, null);
    }

    /** A dedicated highlight belongs to just one fight, even when adjacent rounds overlap. */
    public static <T extends MemoryLibrary.Item> Match<T> find(List<T> items, long fromMillis, long toMillis,
                                                               int protocol, String fightId) {
        var selection = new Selection<T>(fromMillis, toMillis, fightId);
        int order = 0;
        for (T item : items) {
            int original = order++;
            if (protocol >= 0 && item.meta().protocolVersion() != protocol) continue;
            long[] bounds = span(item.meta());
            if (bounds != null) selection.consider(item, original, bounds[0], bounds[1]);
        }
        return selection.result();
    }

    /** Rank by playable coverage, dedication, recency and finally the original library order. */
    private record Ranked<T extends MemoryLibrary.Item>(Match<T> match, boolean dedicated, int order)
            implements Comparable<Ranked<T>> {
        @Override public int compareTo(Ranked<T> other) {
            int result = Long.compare(other.match.overlapMs(), match.overlapMs());
            if (result == 0) result = Boolean.compare(other.dedicated, dedicated);
            if (result == 0) result = other.match.item().meta().recordedAt().compareTo(match.item().meta().recordedAt());
            return result != 0 ? result : Integer.compare(order, other.order);
        }
    }

    /** Single lookups need only the best candidate. The picker collects the same overlapping windows. */
    private static final class Selection<T extends MemoryLibrary.Item> {
        final long fromMillis, end;
        final String fightId;
        private Ranked<T> best;
        private List<Ranked<T>> choices;

        Selection(long from, long to, String id) {
            fromMillis = from;
            end = from == Long.MAX_VALUE ? from : Math.max(to, from + 1);
            fightId = id;
        }

        void consider(T item, int order, long clipStart, long clipEnd) {
            if (clipEnd <= fromMillis || clipStart >= end) return;
            String id = item.meta().fightId();
            if (id != null && fightId != null && !id.equals(fightId)) return;
            boolean dedicated = id != null && id.equals(fightId);
            long overlap = Math.min(clipEnd, end) - Math.max(clipStart, fromMillis);
            if (overlap <= 0) return;
            long localStart = Math.max(fromMillis, clipStart) - clipStart;
            long offset = Math.max(0, localStart - LEAD_IN_MS);
            var ranges = item.meta().playable();
            if (!ranges.isEmpty()) {
                overlap = 0;
                for (int i = firstRangeEndingAtOrAfter(ranges, localStart); i < ranges.size(); i++) {
                    var range = ranges.get(i);
                    long start = clipStart + range.fromMs();
                    if (start >= end) break;
                    long covered = Math.min(clipStart + range.toMs(), end) - Math.max(start, fromMillis);
                    if (covered <= 0) continue;
                    if (overlap == 0) {
                        // The lead-in cannot send playback into the gap before a resumed recording.
                        offset = Math.max(range.fromMs(), localStart - LEAD_IN_MS) - ranges.getFirst().fromMs();
                    }
                    overlap += covered;
                }
            }
            if (overlap <= 0) return;
            var candidate = new Ranked<>(new Match<>(item, offset, overlap), dedicated, order);
            if (choices != null) choices.add(candidate);
            else if (best == null || candidate.compareTo(best) < 0) best = candidate;
        }

        Match<T> result() { return best == null ? null : best.match(); }
    }

    /**
     * A balanced interval tree in start-time order. Each midpoint stores the latest end in its
     * subtree, so a long recording cannot force a scan through every short clip after it.
     */
    public static final class Index<T extends MemoryLibrary.Item> {
        private record Window<T>(T item, int order, long start, long end) {}
        private final List<Window<T>> windows = new ArrayList<>();
        private final long[] latest;

        public Index(List<T> items, int protocol) {
            int order = 0;
            for (T item : items) {
                int original = order++;
                if (protocol >= 0 && item.meta().protocolVersion() != protocol) continue;
                long[] bounds = span(item.meta());
                if (bounds != null) windows.add(new Window<>(item, original, bounds[0], bounds[1]));
            }
            windows.sort(Comparator.comparingLong(Window::start));
            latest = new long[windows.size()];
            build(0, windows.size());
        }

        private long build(int lo, int hi) {
            if (lo >= hi) return Long.MIN_VALUE;
            int mid = (lo + hi) >>> 1;
            return latest[mid] = Math.max(windows.get(mid).end(), Math.max(build(lo, mid), build(mid + 1, hi)));
        }

        public Match<T> find(long from, long to, String fightId) {
            var selection = new Selection<T>(from, to, fightId);
            search(0, windows.size(), selection);
            return selection.result();
        }

        /** Called on the library worker once per changed history or library, never per keystroke. */
        public Map<String, Replay<T>> coverage(List<FightRecord> summaries) {
            if (windows.isEmpty()) return Map.of();
            var found = new HashMap<String, Replay<T>>();
            for (var fight : summaries) {
                long from = fight.startEpochMillis();
                long duration = fight.durationNanos() / 1_000_000;
                var best = find(from, from + duration, fight.id());
                if (best != null) found.put(fight.id(), new Replay<>(best, best.covers(duration)));
            }
            return Map.copyOf(found);
        }

        /** All compatible replays for the picker, with the usual automatic selection first. */
        public List<Match<T>> matches(long from, long to, String fightId) {
            var selection = new Selection<T>(from, to, fightId);
            selection.choices = new ArrayList<>();
            search(0, windows.size(), selection);
            return selection.choices.stream().sorted().map(Ranked::match).toList();
        }

        private void search(int lo, int hi, Selection<T> selection) {
            if (lo >= hi || windows.get(lo).start() >= selection.end) return;
            int mid = (lo + hi) >>> 1;
            if (latest[mid] <= selection.fromMillis) return;
            var w = windows.get(mid);
            search(lo, mid, selection);
            if (w.start() >= selection.end) return;
            selection.consider(w.item(), w.order(), w.start(), w.end());
            search(mid + 1, hi, selection);
        }
    }
}
