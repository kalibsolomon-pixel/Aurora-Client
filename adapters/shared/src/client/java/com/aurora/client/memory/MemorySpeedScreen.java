package com.aurora.client.memory;

import com.aurora.client.ui.component.Slider;

/** The selected speed applies to playback and export until keys take over. */
final class MemorySpeedScreen extends MemoryValueScreen {
    private final long footageMs;
    private final String scope;

    MemorySpeedScreen(MemoryViewerScreen parent, MemoryViewer.Session session) { this(parent, session, null, false); }

    MemorySpeedScreen(MemoryViewerScreen parent, MemoryViewer.Session session, MemoryEdits.KeyRef editing, boolean keyOnly) {
        super(parent, session, keyOnly ? "Speed key" : "Playback speed", !session.edits.speedKeys.isEmpty(), MemoryPlayback.SPEEDS.length,
                Math.round((editing == null ? session.playback.selectedSpeed()
                        : session.edits.speedKeys.get(editing.index()).value) * 100), editing, keyOnly);
        var range = session.timeline.range(session.edits.inMs, session.edits.outMs);
        footageMs = range == null ? 0 : session.timeline.footageMs(range.inMs(), range.outMs());
        scope = MemoryViewer.hasRange() ? "Range" : "Clip";
    }

    @Override long preset(int index) { return Math.round(MemoryPlayback.SPEEDS[index] * 100); }
    @Override String label(int index) { return MemoryKeys.speedLabel(MemoryPlayback.SPEEDS[index]); }
    @Override long parse(String draft) { return MemoryPlayback.parsePercent(draft); }

    @Override String format(long value) {
        return value % 100 == 0 ? Long.toString(value / 100) : Double.toString(value / 100.0);
    }

    @Override Slider slider() {
        return new Slider(() -> current, percent -> select((long) percent), 25, 1600, 1);
    }

    @Override String preview(boolean valid) {
        if (!valid) return "Enter 0.25 to 16 with up to two decimal places.";
        if (keyed) return "Playback eases from one speed key to the next.";
        if (footageMs == 0) return "Drag or enter a speed from 0.25× to 16×.";
        return scope + " at " + format(current) + "× · " +
                MemoryTimelineView.formatPrecise(Math.round(footageMs * 100.0 / current)) + " of playback";
    }

    @Override void save(boolean addKey) {
        if (editing != null) {
            MemoryKeys.setValue(session, editing, current / 100.0);
            MemoryKeys.tick(session);
        } else if (addKey) {
            MemoryKeys.addSpeedKey(session, current / 100.0);
            MemoryKeys.tick(session);
        } else {
            session.playback.setPercent((int) current);
            if (keyed) MemoryNotices.editorStatus("Next speed key: " + format(current) + "×");
            else MemoryViewer.applyClock(session);
        }
    }
}
