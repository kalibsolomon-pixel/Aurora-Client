package com.aurora.client.memory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import static com.aurora.client.memory.MemoryTimeline.*;

/** A transient, chronological edit list. Source clips, markers and saved handles are untouched. */
public final class HighlightReel {
    private final List<Range> scenes;
    private final Set<Integer> selected = new TreeSet<>();
    private int current = -1;
    private List<Gap> skips = List.of();
    private Range range;

    public HighlightReel(MemoryTimeline timeline) {
        List<Range> found = new ArrayList<>();
        for (Marker marker : timeline.markers()) {
            if (marker.cue() != Cue.HIT) continue;
            long at = marker.timeMs();
            Range shot = timeline.range(Math.max(timeline.startMs(), at - 1500), at + 1250);
            if (shot == null) continue;
            if (!found.isEmpty() && shot.inMs() <= found.getLast().outMs()) {
                shot = new Range(found.removeLast().inMs(), shot.outMs());
            }
            found.add(shot);
        }
        scenes = List.copyOf(found);
    }

    public int size() { return scenes.size(); }
    public int index() { return current; }
    public boolean chosen() { return selected.contains(current); }
    public int count() { return selected.size(); }
    public Range range() { return range; }
    public List<Gap> skips() { return skips; }
    public Range next() {
        if (scenes.isEmpty()) return null;
        current = (current + 1) % scenes.size();
        return scenes.get(current);
    }
    public void toggle(List<Gap> pauses) {
        if (current < 0) return;
        if (!selected.add(current)) selected.remove(current);
        rebuild(pauses);
    }

    /** Select all confirmed-hit scenes in a single pass through the edit list. */
    public void selectAll(List<Gap> pauses) {
        if (scenes.isEmpty()) return;
        current = 0;
        for (int i = 0; i < scenes.size(); i++) selected.add(i);
        rebuild(pauses);
    }

    private void rebuild(List<Gap> pauses) {
        List<Gap> all = new ArrayList<>(pauses);
        Range first = null, previous = null;
        for (int index : selected) {
            Range scene = scenes.get(index);
            if (first == null) first = scene;
            if (previous != null) all.add(new Gap(previous.outMs(), scene.inMs()));
            previous = scene;
        }
        range = first == null ? null : new Range(first.inMs(), previous.outMs());
        all.sort(Comparator.comparingLong(Gap::beforeMs));
        List<Gap> merged = new ArrayList<>();
        for (Gap gap : all) {
            if (!merged.isEmpty() && gap.beforeMs() <= merged.getLast().afterMs()) {
                Gap last = merged.removeLast();
                gap = new Gap(last.beforeMs(), Math.max(last.afterMs(), gap.afterMs()));
            }
            merged.add(gap);
        }
        skips = List.copyOf(merged);
    }
    public long jump(long position) {
        if (range == null) return -1;
        int i = MemoryTimeline.firstGapAfter(skips, position);
        if (i >= skips.size()) return -1;
        Gap gap = skips.get(i);
        return position >= gap.beforeMs() && gap.afterMs() < range.outMs() ? gap.afterMs() : -1;
    }
}
