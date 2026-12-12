package com.aurora.client.memory;

import com.aurora.client.ui.component.Slider;

/** The selected speed applies to playback and export until keys take over. */
final class MemorySpeedScreen extends MemoryValueScreen {
    private final long footageMs;
    private final String scope;

    MemorySpeedScreen(MemoryViewerScreen parent, MemoryViewer.Session session) {
        super(parent, session, "Playback speed", !session.edits.speedKeys.isEmpty(), MemoryPlayback.SPEEDS.length,
                Math.round(session.playback.selectedSpeed() * 100));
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
        if (keyed) return "Set a key to change the speed here.";
        if (footageMs == 0) return "Drag or enter a speed from 0.25× to 16×.";
        return scope + " at " + format(current) + "× · " +
                MemoryTimelineView.formatPrecise(Math.round(footageMs * 100.0 / current)) + " of playback";
    }

    @Override void save(boolean addKey) {
        if (addKey) {
            MemoryKeys.addSpeedKey(session, current / 100.0);
            MemoryKeys.tick(session);
        } else {
            session.playback.setPercent((int) current);
            if (keyed) MemoryNotices.editorStatus("Next speed key: " + format(current) + "×");
            else MemoryViewer.applyClock(session);
        }
    }
}
