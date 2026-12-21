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
    private static volatile int nextPart;
    private static volatile boolean continueOnNextSession;
    private static volatile boolean transferring;

    private MemoryRecording() {}

    public static boolean active() { return current != null; }

    public static boolean preparing() {
        return active() && !paused() && !MemoryRecorder.BUFFER.listenerReady();
    }

    public static boolean paused() {
        Run run = current;
        return run != null && run.paused;
    }

    /** Recorded time so far, pauses left out. */
    public static long elapsedMs() {
        Run run = current;
        if (run == null) return 0;
        return run.completedMs + (run.paused ? 0 : MemoryRecorder.BUFFER.listenerDurationMs());
    }

    /** The Record key and button. */
    public static synchronized void toggle(Minecraft mc) {
        if (checking || active()) stop(true);
        else start(mc);
    }

    public static synchronized void start(Minecraft mc) {
        if (active()) return;
        if (!MemoryRecorder.playing()) {
            MemoryNotices.record(MemoryRecorder.waitingForNextSession()
                    ? "Memory starts recording when you next join a world"
                    : "Join a world to record");
            return;
        }
        begin(mc, 1, false);
    }

    // A large previous part may still be finalizing on IO_WORKER.
    static final java.util.concurrent.Executor preflight = MemoryRecorder.createWorker("Aurora-Memory-Space", Thread.MIN_PRIORITY);
    private static long startRequest;
    private static volatile boolean checking;
    private static int pendingPart;
    static boolean checking() { return checking; }

    private static void begin(Minecraft mc, int part, boolean waitForWorld) {
        begin(mc, part, waitForWorld, false);
    }

    private static void begin(Minecraft mc, int part, boolean waitForWorld, boolean continuing) {
        if (checking || MemoryRecorder.awaitingProfile()) return;
        long request = ++startRequest;
        int limit = AuroraConfig.get().memoryStorageGiB;
        String profile = AuroraConfig.get().activeProfile;
        var connection = mc.getConnection();
        pendingPart = part;
        checking = true;
        java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try { return MemoryStorage.canStart(MemoryClips.directory(), limit); }
            catch (IOException e) { return false; }
        }, preflight).whenCompleteAsync((allowed, failure) -> {
            synchronized (MemoryRecording.class) {
                if (request != startRequest) return;
                checking = false;
                var cfg = AuroraConfig.get();
                if (active() || !MemoryRecorder.playing() || !cfg.memoryEnabled || MemoryRecorder.awaitingProfile()
                        || connection != mc.getConnection() || !java.util.Objects.equals(profile, cfg.activeProfile)
                        || (waitForWorld && !(continuing ? cfg.memoryContinueAcrossServers : cfg.memoryAutoRecord))) return;
                if (failure != null || !Boolean.TRUE.equals(allowed)) {
                    MemoryNotices.record("Check free space and the Memory storage budget");
                    return;
                }
                open(mc, part, waitForWorld);
            }
        }, mc::execute);
    }

    private static void cancelStart() {
        startRequest++;
        checking = false;
    }

    private static void open(Minecraft mc, int part, boolean waitForWorld) {
        var meta = MemoryClips.meta(mc).asRecording(part);
        long requestedMs = MemoryRecorder.now();
        byte[] header = MemoryRecorder.BUFFER.header();
        Run run = new Run(part, MemoryThumbnails.requestCapture(waitForWorld));
        current = run;
        run.monitor = MemoryStorage.monitor(MemoryClips.directory(),
                () -> run.file == null ? null : run.file.file(), () -> mc.execute(() -> {
                    if (current != run) return;
                    stop(false);
                    MemoryNotices.record("Low disk space. Finishing recording");
                }));
        MemoryRecorder.WORKER.execute(() -> {
            try {
                run.file = MemoryRecordingFile.create(MemoryClips.directory(), meta, header, requestedMs);
                run.thumbnail.bindRecording(run.file.file());
            } catch (IOException | RuntimeException e) {
                run.fail("Couldn't start recording", e);
            }
        });
        MemoryRecorder.BUFFER.listen(run);
        if (waitForWorld) MemoryNotices.recordingStatus(part > 1
                ? "Recording continues (part " + part + ")" : "Recording started");
        else indicate("Preparing recording");
        MemoryCapture.requestKeyframe();
    }

    /** The corner indicator already shows manual transitions. Keep the notices when it is disabled. */
    static void indicate(String message) {
        MemoryNotices.recordingStatus(AuroraConfig.get().memoryRecordingIndicator ? null : message);
    }

    /** Stops and turns the recording into a clip, off the client thread. */
    public static synchronized void stop(boolean announce) {
        cancelStart();
        Run run = current;
        if (run == null) return;
        current = null;
        run.monitor.cancel(false);
        MemoryNotices.recordingStatus(null);
        continueOnNextSession = false;
        MemoryRecorder.BUFFER.listen(null);
        // Wait for all segment callbacks, then hand exclusive file ownership to disk I/O.
        MemoryRecorder.BUFFER.afterPending(() -> {
            run.thumbnail.beginFinish();
            MemoryRecorder.IO_WORKER.execute(() -> finish(run, announce));
        });
    }

    private static void finish(Run run, boolean announce) {
        if (run.file == null) return;
        try {
            run.file.close();
            Path clip = MemoryRecordingFile.finish(run.file.file(), MemoryClips.directory());
            MemoryRecorder.WORKER.execute(() -> run.thumbnail.onRecordingFinished(clip));
            if (clip == null) {
                if (announce && !run.failed) MemoryNotices.record("No footage saved. Wait for recording to start before stopping.");
                return;
            }
            MemoryClips.changed();
            AuroraClient.LOGGER.info("Memory saved a recording to {}", clip);
            if (announce && !run.failed) MemoryNotices.record("Recording saved (" + MemoryNotices.duration(MemoryClipFile.readMeta(clip).footageMs()) + ")");
        } catch (IOException | RuntimeException e) {
            MemoryRecorder.WORKER.execute(run.thumbnail::discard);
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
            run.paused = false;
            MemoryRecorder.BUFFER.afterPending(run::resume);
            MemoryRecorder.BUFFER.listen(run);
            MemoryCapture.requestKeyframe();
            indicate("Preparing to resume");
        } else {
            run.completedMs += MemoryRecorder.BUFFER.listen(null);
            run.paused = true;
            indicate("Recording paused");
        }
    }

    /** A session's world is ready: start a part if the last session's carries on, or if Auto-Record is on. */
    static synchronized void onPlayStarted(Minecraft mc) {
        if (active()) return;
        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.memoryContinueAcrossServers) continueOnNextSession = false;
        if (continueOnNextSession) {
            continueOnNextSession = false;
            begin(mc, nextPart, true, true);
        } else if (cfg.memoryAutoRecord) {
            begin(mc, 1, true);
        }
    }

    /** A server-initiated Transfer packet disconnects the old socket before connecting to the target host. */
    static synchronized void onTransferInitiated() {
        if (!AuroraConfig.get().memoryContinueAcrossServers) return;
        if (current == null && !checking) return;
        transferring = true;
        onSessionSwitch();
    }

    /** The server is switching (a proxy moving you): this part ends; the next may start. */
    static synchronized void onSessionSwitch() {
        if (checking) {
            continueOnNextSession = AuroraConfig.get().memoryContinueAcrossServers;
            nextPart = pendingPart;
        }
        cancelStart();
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
    public static synchronized void onSessionEnd() {
        cancelStart();
        if (transferring) {
            transferring = false;
            return;
        }
        continueOnNextSession = false;
        stop(true);
    }

    /** Drain file finalization and its thumbnail callback without waiting indefinitely at exit. */
    public static void shutdown() {
        MemoryProjects.shutdown();
        stop(false);
        var done = new java.util.concurrent.CompletableFuture<Void>();
        MemoryRecorder.BUFFER.afterPending(() -> MemoryRecorder.IO_WORKER.execute(() ->
                MemoryRecorder.WORKER.execute(() -> done.complete(null))));
        try { done.get(4, java.util.concurrent.TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        catch (Exception e) { AuroraClient.LOGGER.warn("Memory will recover unfinished recordings next launch", e); }
    }

    /** Recordings a crash left behind become clips again, off the client thread. */
    public static void recoverUnfinished() {
        MemoryRecorder.IO_WORKER.execute(() -> {
            try {
                int recovered = 0;
                for (Path file : MemoryRecordingFile.unfinished(MemoryClips.directory())) {
                    try {
                        if (MemoryRecordingFile.finish(file, MemoryClips.directory()) != null) {
                            MemoryClips.changed();
                            recovered++;
                        }
                    } catch (IOException | RuntimeException e) {
                        AuroraClient.LOGGER.warn("Memory could not recover {}", file, e);
                    }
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
        volatile MemoryRecordingFile file;
        java.util.concurrent.ScheduledFuture<?> monitor;
        final int part;
        final MemoryThumbnails.CaptureHandle thumbnail;
        volatile boolean paused;
        volatile long completedMs;
        // Only the FIFO worker touches the file and these flags.
        private boolean writing;
        private boolean cutPending;
        private boolean failed;

        Run(int part, MemoryThumbnails.CaptureHandle thumbnail) {
            this.part = part;
            this.thumbnail = thumbnail;
        }

        void resume() {
            cutPending |= writing;
            writing = false;
        }

        void fail(String message, Exception e) {
            failed = true;
            thumbnail.discard();
            AuroraClient.LOGGER.warn("Memory: {}", message, e);
            MemoryNotices.record(message);
            Minecraft.getInstance().execute(() -> {
                if (current == this) stop(false);
            });
        }

        @Override public void overloaded() {
            MemoryNotices.record("Recording stopped at the RAM limit. Saving captured footage.");
            Minecraft.getInstance().execute(() -> {
                if (current == this) stop(false);
            });
        }

        @Override
        public void segment(long startMs, boolean keyframeStart, byte[] deflated) {
            if (failed) return;
            if (!writing) {
                if (!keyframeStart) return;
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
                fail("Recording stopped. Couldn't write to disk.", e);
            }
        }
    }
}
