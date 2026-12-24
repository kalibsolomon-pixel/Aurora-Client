package com.aurora.client.memory;

import com.aurora.client.adapter.NativeUi;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;

/**
 * Exports of the open clip that run one after another (ADR 0012). Each keeps
 * its settings and the clip's range, camera, speed and edits as they were when
 * it was added, so the player can queue several takes and change the clip
 * between them. The clip is put back as it was when the queue ends. Closing
 * the clip drops what is left.
 */
final class MemoryExportQueue {
    static final int MAX = 20;

    record Item(MemoryExportSettings settings, MemoryProject.Cut cut, String range, String visuals, String sound) {}

    private final MemoryViewer.Session session;
    private final List<Item> items = new ArrayList<>();
    private MemoryProject.Cut before;
    private Item current;
    private boolean finished;
    private int done, total;

    MemoryExportQueue(MemoryViewer.Session session) { this.session = session; }

    List<Item> items() { return items; }

    boolean running() { return before != null; }

    String progress() { return (done + 1) + "/" + total; }

    /** Adds an export of the clip as it stands. */
    void add(MemoryExportSettings settings) {
        var range = session.outputRange();
        if (running() || range == null) {
            MemoryNotices.editorStatus("Select a range with recorded footage");
            return;
        }
        if (items.size() >= MAX) {
            MemoryNotices.editorStatus("The queue is full");
            return;
        }
        items.add(new Item(settings, MemoryProjects.capture(session),
                MemoryTimelineView.formatPrecise(range.inMs() - session.timeline.startMs()) + " – "
                        + MemoryTimelineView.formatPrecise(range.outMs() - session.timeline.startMs()),
                MemoryOutputSummary.visuals(settings, session.edits), MemoryOutputSummary.sound(settings, session.edits,
                        session.voice.has(MemoryVoice.Source.MICROPHONE), session.voice.has(MemoryVoice.Source.VOICE_CHAT))));
        MemoryNotices.editorStatus("Added to the queue");
    }

    void remove(int index) {
        if (!running() && index >= 0 && index < items.size()) items.remove(index);
    }

    void start(Minecraft mc) {
        if (running() || items.isEmpty() || session.loading || MemoryExport.busy()) return;
        if (MemoryFfmpeg.find() == null && items.stream().anyMatch(item -> item.settings().format().needsFfmpeg())) {
            MemoryFfmpeg.openConsent(mc, NativeUi.screen(mc), () -> { if (MemoryViewer.session() == session) start(mc); });
            return;
        }
        before = MemoryProjects.capture(session);
        done = 0;
        total = items.size();
        next(mc);
    }

    private void next(Minecraft mc) {
        current = items.getFirst();
        finished = false;
        session.show(current.cut());
        MemoryExport.startQueued(mc, current);
    }

    /** The export of {@code item} is over; the next tick goes on from there. */
    void finished(Item item, boolean success) {
        if (item == current) finished = success;
    }

    /** Moves the queue on once no export is under way. True while the caller should leave the clip alone. */
    boolean tick(Minecraft mc) {
        if (!running() || MemoryExport.busy()) return false;
        if (finished) {
            items.remove(current);
            done++;
            if (!items.isEmpty()) {
                next(mc);
                return true;
            }
        }
        // Done, cancelled or refused. What didn't finish stays in the queue.
        var restore = before;
        before = null;
        current = null;
        session.show(restore);
        MemoryViewer.setPaused(true);
        MemoryViewer.seek(mc, session.timeline.startMs() + restore.position());
        MemoryNotices.record(items.isEmpty() ? done == 1 ? "Exported 1 video" : "Exported " + done + " videos"
                : "Queue stopped. " + items.size() + " left");
        return true;
    }
}
