package com.aurora.client.memory;

import com.aurora.client.ui.component.Slider;

/** Sky drafts affect only the paused replay, never its edits file. */
final class MemorySkyScreen extends MemoryValueScreen {
    MemorySkyScreen(MemoryViewerScreen parent, MemoryViewer.Session session) { this(parent, session, null, false); }

    MemorySkyScreen(MemoryViewerScreen parent, MemoryViewer.Session session, MemoryEdits.KeyRef editing, boolean keyOnly) {
        super(parent, session, keyOnly ? "Time of day key" : "Time of day", !session.edits.timeKeys.isEmpty(), MemoryVisuals.TIMES.length,
                editing != null ? Math.round(session.edits.timeKeys.get(editing.index()).value)
                        : session.edits.timeKeys.isEmpty() ? session.edits.timeOfDay : MemoryVisuals.visibleTicks(session), editing, keyOnly);
    }

    @Override long preset(int index) { return MemoryVisuals.TIMES[index]; }
    @Override String label(int index) { return MemoryVisuals.TIME_LABELS[index]; }
    @Override long parse(String draft) { return MemoryKeyTrack.parseClock(draft); }

    private long minute(long ticks) {
        return MemoryKeyTrack.dayMinute(ticks < 0 ? MemoryVisuals.visibleTicks(session) : ticks);
    }

    @Override String format(long value) { return MemoryVisuals.clockLabel(minute(value)); }

    @Override Slider slider() {
        return new Slider(() -> minute(current), n -> select(MemoryKeyTrack.dayTicks((int) n)), 0, 1439, 1);
    }

    @Override String preview(boolean valid) {
        session.skyPreview = valid ? current : null;
        MemoryVisuals.applyTime(session);
        return !valid ? "Enter a time from 00:00 to 23:59."
                : keyed ? "Preview only. Set a key to change the sky here."
                : "Drag to preview or enter a 24-hour time.";
    }

    @Override void save(boolean addKey) {
        if (editing != null) MemoryKeys.setValue(session, editing, current < 0 ? MemoryVisuals.visibleTicks(session) : current);
        else if (addKey) MemoryKeys.addTimeKey(session, current < 0 ? MemoryVisuals.visibleTicks(session) : current);
        else MemoryVisuals.setTime(session, current);
    }

    @Override void restore() {
        session.skyPreview = null;
        MemoryVisuals.applyTime(session);
    }
}
