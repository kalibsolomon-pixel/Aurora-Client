package com.aurora.client.memory;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Short player-facing Memory messages ("Clip saved, 2:00"), posted from the
 * clip writer thread and drained by the client into Aurora's {@code Toast}.
 */
public final class MemoryNotices {
    private static final Queue<String> PENDING = new ConcurrentLinkedQueue<>();

    /** Transient state replaces the previous message. Save results and errors still use the FIFO. */
    public record Status(String text) {}
    private static volatile Status recording;
    private static volatile Status editor;

    /** Rapid edits replace the previous acknowledgement. Save results and failures stay queued. */
    public static void editorStatus(String text) {
        editor = text == null ? null : new Status(text);
    }

    public static Status status() {
        Status edit = editor;
        return edit != null ? edit : recording;
    }

    public static void recordingStatus(String text) {
        recording = text == null ? null : new Status(text);
    }

    public static Status recordingStatus() { return recording; }

    private MemoryNotices() {}

    public static void record(String message) {
        if (message == null || message.isBlank()) return;
        PENDING.add(message);
    }

    public static String poll() { return PENDING.poll(); }

    public static boolean isEmpty() { return PENDING.isEmpty(); }

    public static void clear() { recording = editor = null; PENDING.clear(); }

    /** A live recording should never claim a second that has not finished yet. */
    public static String elapsed(long ms) {
        return duration(ms / 1000 * 1000);
    }

    /** {@code 125_000} -> {@code "2:05"}. */
    public static String duration(long ms) {
        long seconds = Math.max(0, Math.round(ms / 1000.0));
        return seconds / 60 + (seconds % 60 < 10 ? ":0" : ":") + seconds % 60;
    }
}
