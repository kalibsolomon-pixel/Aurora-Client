package com.aurora.client.memory;

import com.aurora.client.AuroraClient;
import com.aurora.client.config.AuroraConfig;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Full recordings (ADR 0012): unlike the always-on buffer, a recording keeps
 * everything from Record to Stop, streamed to disk as the buffer's segments
 * are compressed, so its length is not limited by memory.
 *
 * <p>A recording starts at a fresh keyframe. Pausing stops writing; resuming
 * waits for another keyframe and writes a cut before it, so playback jumps
 * over the gap to a world it knows. A server switch ends the current part and,
 * with Keep Recording on Server Switch, starts the next part when the new
 * server's world arrives.
 */
public final class MemoryRecording {
    private static volatile Run current;
    private static int nextPart;
    private static boolean continueOnNextSession;

    private MemoryRecording() {}

    public static boolean active() { return current != null; }

    public static boolean paused() {
        Run run = current;
        return run != null && run.paused;
    }

    /** Recorded time so far, pauses left out. */
    public static long elapsedMs() {
        Run run = current;
        if (run == null) return 0;
        long now = System.nanoTime();
        long paused = run.pausedNanos + (run.paused ? now - run.pausedSince : 0);
        return Math.max(0, (now - run.startedNanos - paused) / 1_000_000L);
    }

    /** The Record key and button. */
    public static void toggle(Minecraft mc) {
        if (active()) stop(true);
        else start(mc);
    }

    public static void start(Minecraft mc) {
        if (active()) return;
        if (!MemoryRecorder.playing()) {
            MemoryNotices.record(MemoryRecorder.waitingForNextSession()
                    ? "Memory starts recording when you next join a world"
                    : "Join a world to record");
            return;
        }
        if (begin(mc, 1, false)) MemoryNotices.record("Recording started");
    }

    /** Opens a recording file and taps the buffer; the first keyframe from now on starts it. */
    private static boolean begin(Minecraft mc, int part, boolean waitForWorld) {
        try {
            MemoryClipFile.Meta meta = MemoryClips.meta(mc).asRecording(part);
            MemoryRecordingFile file = MemoryRecordingFile.create(MemoryClips.directory(), meta, MemoryRecorder.BUFFER.header());
            MemoryThumbnails.CaptureHandle thumbnail = MemoryThumbnails.requestCapture(waitForWorld);
            MemoryRecorder.WORKER.execute(() -> thumbnail.bindRecording(file.file()));
            Run run = new Run(file, part, MemoryRecorder.now(), thumbnail);
            current = run;
            MemoryRecorder.BUFFER.listen(run);
            MemoryCapture.requestKeyframe();
            return true;
        } catch (IOException e) {
            AuroraClient.LOGGER.warn("Memory could not start a recording", e);
            MemoryNotices.record("Couldn't start recording");
            return false;
        }
    }

    /** Stops and turns the recording into a clip, off the client thread. */
    public static void stop(boolean announce) {
        Run run = current;
        if (run == null) return;
        current = null;
        continueOnNextSession = false;
        MemoryRecorder.BUFFER.flush();
        MemoryRecorder.BUFFER.afterPending(() -> finish(run, announce));
    }

    private static void finish(Run run, boolean announce) {
        if (MemoryRecorder.BUFFER.listener() == run) MemoryRecorder.BUFFER.listen(null);
        try {
            run.file.close();
            Path clip = MemoryRecordingFile.finish(run.file.file(), MemoryClips.directory());
            run.thumbnail.onRecordingFinished(clip);
            if (clip == null) {
                if (announce) MemoryNotices.record("The recording was too short to keep");
                return;
            }
            AuroraClient.LOGGER.info("Memory saved a recording to {}", clip);
            if (announce) MemoryNotices.record("Recording saved (" + MemoryNotices.duration(MemoryClipFile.readMeta(clip).durationMs()) + ")");
        } catch (IOException | RuntimeException e) {
            run.thumbnail.discard();
            AuroraClient.LOGGER.warn("Memory could not finish a recording; it is kept as {}", run.file.file(), e);
            MemoryNotices.record("Couldn't save the recording; it will be recovered next launch");
        }
    }

    public static void togglePause() {
        Run run = current;
        if (run == null) {
            MemoryNotices.record("Not recording");
            return;
        }
        if (run.paused) {
            run.resumeFrom(MemoryRecorder.now());
            MemoryCapture.requestKeyframe();
            MemoryNotices.record("Recording resumed");
        } else {
            run.paused = true;
            run.pausedSince = System.nanoTime();
            MemoryNotices.record("Recording paused");
        }
    }

    /** A session's world is ready: start a part if the last session's carries on, or if Auto-Record is on. */
    static void onPlayStarted(Minecraft mc) {
        if (active()) return;
        AuroraConfig cfg = AuroraConfig.get();
        if (continueOnNextSession) {
            continueOnNextSession = false;
            if (begin(mc, nextPart, true)) MemoryNotices.record("Recording continues (part " + nextPart + ")");
        } else if (cfg.memoryAutoRecord) {
            if (begin(mc, 1, true)) MemoryNotices.record("Recording started");
        }
    }

    /** The server is switching (a proxy moving you): this part ends; the next may start. */
    static void onSessionSwitch() {
        Run run = current;
        if (run == null) return;
        boolean carryOn = AuroraConfig.get().memoryContinueAcrossServers;
        stop(!carryOn);
        if (carryOn) {
            continueOnNextSession = true;
            nextPart = run.part + 1;
        }
    }

    /** Left the world, or Memory was turned off. */
    public static void onSessionEnd() {
        continueOnNextSession = false;
        stop(true);
    }

    /** Recordings a crash left behind become clips again, off the client thread. */
    public static void recoverUnfinished() {
        if (!java.nio.file.Files.isDirectory(MemoryClips.directory())) return;
        MemoryRecorder.WORKER.execute(() -> {
            try {
                int recovered = 0;
                for (Path file : MemoryRecordingFile.unfinished(MemoryClips.directory())) {
                    if (MemoryRecordingFile.finish(file, MemoryClips.directory()) != null) recovered++;
                }
                if (recovered > 0) {
                    MemoryNotices.record(recovered == 1 ? "Recovered an interrupted recording" : "Recovered " + recovered + " interrupted recordings");
                }
            } catch (IOException | RuntimeException e) {
                AuroraClient.LOGGER.warn("Memory could not recover an interrupted recording", e);
            }
        });
    }

    /** One recording part: writes each segment from its first keyframe on, on the compressor thread. */
    private static final class Run implements MemoryBuffer.SegmentListener {
        final MemoryRecordingFile file;
        final int part;
        final MemoryThumbnails.CaptureHandle thumbnail;
        final long startedNanos = System.nanoTime();
        volatile boolean paused;
        volatile long pausedSince;
        volatile long pausedNanos;
        /** The writer waits for a keyframe starting at or after this recorded time. */
        private volatile long fromMs;
        private volatile boolean writing;
        private volatile boolean cutPending;
        private boolean failed;

        Run(MemoryRecordingFile file, int part, long fromMs, MemoryThumbnails.CaptureHandle thumbnail) {
            this.file = file;
            this.part = part;
            this.fromMs = fromMs;
            this.thumbnail = thumbnail;
        }

        void resumeFrom(long ms) {
            pausedNanos += System.nanoTime() - pausedSince;
            fromMs = ms;
            writing = false;
            cutPending = true;
            paused = false;
        }

        @Override
        public void segment(long startMs, boolean keyframeStart, byte[] deflated) {
            if (paused || failed) return;
            if (!writing) {
                if (!keyframeStart || startMs < fromMs) return;
                writing = true;
            }
            try {
                if (cutPending) {
                    MemoryRecords.Bytes cut = new MemoryRecords.Bytes(16);
                    cut.writeRecord(MemoryRecordKind.CUT, startMs, new byte[0], 0, 0);
                    file.appendRecords(cut.toByteArray());
                    cutPending = false;
                }
                file.appendDeflated(deflated);
            } catch (IOException e) {
                failed = true;
                AuroraClient.LOGGER.warn("Memory could not write to the recording {}", file.file(), e);
                MemoryNotices.record("Recording stopped: the disk could not be written");
            }
        }
    }
}
