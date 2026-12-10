package com.aurora.client.memory;

import com.aurora.client.AuroraClient;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.health.MixinHealth;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.WritableByteChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Renders the clip being watched to a video (ADR 0012): MP4 or WebM through
 * an FFmpeg the player installed, or a folder of PNG frames. Video only, at
 * the window's size (owner, 2026-12-10).
 *
 * <p>While it runs, the game clock moves one video frame per rendered frame
 * ({@code MemoryExportClockMixin}) and each frame is read back once the world
 * is drawn, before the interface ({@code MemoryExportCaptureMixin}). Frames go
 * to FFmpeg or to disk on a thread of their own; when more than a few are
 * waiting, the clock holds still until the writer catches up. The game runs
 * slower than real time while exporting and the video plays at full speed.
 */
public final class MemoryExport {
    private enum State { IDLE, PREPARING, RUNNING, FINISHING }

    /** Frames read back but not yet written; about 8 MB each at 1080p. */
    private static final int MAX_IN_FLIGHT = 6;
    /** Frames drawn at the start before recording, so the first frame is not half-built. */
    private static final int WARM_UP_FRAMES = 20;
    /** The longest the start waits for the world's chunks to be built. */
    private static final long WARM_UP_MAX_MS = 10_000;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss");
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Aurora-Memory-Export");
        t.setDaemon(true);
        return t;
    });

    private static State state = State.IDLE;
    private static Job job;
    /** Set when this frame's clock moved a whole video frame, so it is the next frame of the video. */
    private static boolean armed;

    private MemoryExport() {}

    /** An export is under way (from pressing Export until the file is closed). */
    public static boolean active() { return state != State.IDLE; }

    /** {@code "Exporting 42%"} and the like, for the viewer's bar. */
    static String status() {
        Job j = job;
        MemoryViewer.Session s = MemoryViewer.session();
        return switch (state) {
            case IDLE -> "";
            case PREPARING -> "Preparing export";
            case RUNNING -> "Exporting " + (j == null || s == null ? 0 : Math.round(100 * j.plan.progress(s.playback.positionMs()))) + "%";
            case FINISHING -> "Finishing export";
        };
    }

    /** Folder exports are saved in: {@code memories/exports}. */
    public static Path directory() {
        return MemoryClips.directory().resolve("exports");
    }

    /** Exports the in-to-out range of the clip being watched, or the whole clip, with Memory's export settings. */
    public static void start(Minecraft mc) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null || state != State.IDLE) return;
        if (MixinHealth.failed("memory.MemoryExportClockMixin") || MixinHealth.failed("memory.MemoryExportCaptureMixin")) {
            MemoryNotices.record("Export isn't available this session");
            return;
        }
        if (s.loading) {
            MemoryNotices.record("Wait for the clip to load");
            return;
        }
        long in = s.edits.inMs >= 0 ? s.edits.inMs : s.timeline.startMs();
        long out = s.edits.outMs >= 0 ? s.edits.outMs : s.timeline.endMs();
        if (out <= in) {
            MemoryNotices.record("The out point is before the in point");
            return;
        }
        AuroraConfig cfg = AuroraConfig.get();
        MemoryExportPlan.Format format = cfg.memoryExportFormat;
        Path ffmpeg = null;
        if (format.needsFfmpeg()) {
            ffmpeg = MemoryExportPlan.findFfmpeg(System.getenv("PATH"),
                    System.getProperty("os.name", "").startsWith("Windows"));
            if (ffmpeg == null) {
                MemoryNotices.record("Install FFmpeg to export video, or export PNG frames");
                return;
            }
        }
        String name = s.file.getFileName().toString();
        String clip = name.endsWith(MemoryClipFile.EXTENSION) ? name.substring(0, name.length() - MemoryClipFile.EXTENSION.length()) : name;
        Path output = directory().resolve(MemoryExportPlan.outputName(clip, STAMP.format(LocalDateTime.now()), format));
        job = new Job(new MemoryExportPlan(in, out, cfg.memoryExportFrameRate.fps, s.playback.speed()),
                format, cfg.memoryExportQuality, ffmpeg, output);
        state = State.PREPARING;
        armed = false;
        NativeUi.setScreen(mc, null);
        MemoryViewer.setPaused(true);
        MemoryViewer.seek(mc, in);
        AuroraClient.LOGGER.info("Memory is exporting {} to {}", s.file, output);
    }

    /** Stops the export and removes what it wrote so far. Once every frame is in, the export finishes regardless. */
    public static void cancel() {
        Job j = job;
        if (j == null || state == State.FINISHING) return;
        j.fail("Export cancelled");
        abort(j);
    }

    /**
     * The game clock's step this frame, in milliseconds, or -1 to run on the
     * wall clock as usual. Zero holds the clock still while the writer catches up.
     */
    public static float frameMs() {
        Job j = job;
        if (state != State.RUNNING || j == null) return -1;
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null || s.loading || !s.cameraPlaced || Minecraft.getInstance().level == null) return -1;
        if (j.inFlight.get() >= MAX_IN_FLIGHT) return 0;
        armed = true;
        return j.plan.frameMs();
    }

    /** Each frame, once the world is drawn and before the interface is. */
    public static void capture() {
        Job j = job;
        if (j == null) return;
        if (state == State.FINISHING) {
            // Every frame is captured; once the last is written, the writer closes the file (or, after a failure, removes it).
            if (j.inFlight.get() == 0 && !j.closing) {
                j.closing = true;
                WRITER.execute(() -> close(j));
            }
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) j.fail("Export stopped: the clip closed");
        if (j.failure != null) {
            abort(j);
            return;
        }
        switch (state) {
            case PREPARING -> {
                if (s.loading || !s.cameraPlaced || mc.level == null) return;
                if (++j.warmFrames == 1) j.warmStartedMs = System.currentTimeMillis();
                boolean built = mc.levelRenderer.hasRenderedAllSections();
                if (j.warmFrames < WARM_UP_FRAMES || (!built && System.currentTimeMillis() - j.warmStartedMs < WARM_UP_MAX_MS)) return;
                RenderTarget target = NativeUi.mainTarget(mc);
                j.width = target.width;
                j.height = target.height;
                WRITER.execute(() -> open(j));
                state = State.RUNNING;
                MemoryViewer.setPaused(false);
                grab(j, mc);
            }
            case RUNNING -> {
                if (armed) {
                    armed = false;
                    grab(j, mc);
                }
                if (s.playback.positionMs() >= j.plan.endMs()) {
                    state = State.FINISHING;
                    MemoryViewer.setPaused(true);
                }
            }
            case FINISHING, IDLE -> { }
        }
    }

    private static void grab(Job j, Minecraft mc) {
        RenderTarget target = NativeUi.mainTarget(mc);
        if (target.width != j.width || target.height != j.height) {
            j.fail("The window changed size, so the export stopped");
            return;
        }
        int index = j.captured++;
        j.inFlight.incrementAndGet();
        try {
            Screenshot.takeScreenshot(target, image -> WRITER.execute(() -> write(j, index, image)));
        } catch (RuntimeException e) {
            j.inFlight.decrementAndGet();
            AuroraClient.LOGGER.warn("Memory could not read back an export frame", e);
            j.fail("Couldn't read the frame back");
        }
    }

    /** Back to the wall clock with the clip paused; the writer removes the partial output. */
    private static void abort(Job j) {
        if (job != j) return;
        job = null;
        state = State.IDLE;
        armed = false;
        MemoryViewer.setPaused(true);
        WRITER.execute(() -> discard(j));
    }

    // ---- On the writer thread ----

    private static void open(Job j) {
        try {
            Files.createDirectories(directory());
            if (j.format == MemoryExportPlan.Format.PNG) {
                Files.createDirectories(j.output);
                return;
            }
            j.log = Files.createTempFile("aurora-ffmpeg", ".log");
            List<String> command = j.plan.ffmpegCommand(j.ffmpeg.toString(), j.width, j.height, j.format, j.quality, j.output);
            j.process = new ProcessBuilder(command)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(j.log.toFile())
                    .start();
            j.video = Channels.newChannel(j.process.getOutputStream());
        } catch (IOException | RuntimeException e) {
            AuroraClient.LOGGER.warn("Memory could not start its export to {}", j.output, e);
            j.fail(j.format.needsFfmpeg() ? "Couldn't start FFmpeg" : "Couldn't create the export folder");
        }
    }

    private static void write(Job j, int index, NativeImage image) {
        try (NativeImage frame = image) {
            if (j.failure != null) return;
            if (j.format == MemoryExportPlan.Format.PNG) {
                frame.writeToFile(j.output.resolve(MemoryExportPlan.frameName(index)));
            } else {
                ByteBuffer pixels = MemoryUtil.memByteBuffer(frame.getPointer(), frame.getWidth() * frame.getHeight() * 4);
                while (pixels.hasRemaining()) j.video.write(pixels);
            }
        } catch (IOException | RuntimeException e) {
            if (j.failure == null) AuroraClient.LOGGER.warn("Memory could not write export frame {}", index, e);
            j.fail(j.format.needsFfmpeg() ? "FFmpeg stopped, so the export stopped" : "Couldn't write the frames");
        } finally {
            j.inFlight.decrementAndGet();
        }
    }

    private static void close(Job j) {
        try {
            if (j.failure == null && j.process != null) {
                j.video.close();
                if (!j.process.waitFor(10, TimeUnit.MINUTES)) j.fail("FFmpeg took too long to finish");
                else if (j.process.exitValue() != 0) {
                    AuroraClient.LOGGER.warn("FFmpeg exited with {} exporting {}: {}", j.process.exitValue(), j.output, logTail(j));
                    j.fail("FFmpeg couldn't encode the video");
                }
            }
        } catch (IOException e) {
            j.fail("FFmpeg stopped, so the export stopped");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            j.fail("Export interrupted");
        }
        if (j.failure != null) {
            discard(j);
        } else {
            deleteLog(j);
            AuroraClient.LOGGER.info("Memory exported {} frames to {}", j.captured, j.output);
            MemoryNotices.record("Exported " + MemoryNotices.duration(j.plan.videoMs()) + " to memories/exports");
        }
        Minecraft.getInstance().execute(() -> {
            if (job == j) {
                job = null;
                state = State.IDLE;
            }
        });
    }

    /** Stops FFmpeg and removes this export's partial file or frames. */
    private static void discard(Job j) {
        try {
            if (j.video != null) j.video.close();
        } catch (IOException ignored) {
            // FFmpeg may already be gone.
        }
        if (j.process != null) {
            j.process.destroy();
            try {
                if (!j.process.waitFor(5, TimeUnit.SECONDS)) j.process.destroyForcibly();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (j.failure != null && !j.failure.equals("Export cancelled")) {
                AuroraClient.LOGGER.warn("Memory's export to {} failed ({}): {}", j.output, j.failure, logTail(j));
            }
        }
        try {
            if (j.format == MemoryExportPlan.Format.PNG) {
                if (Files.isDirectory(j.output)) {
                    try (DirectoryStream<Path> frames = Files.newDirectoryStream(j.output, "frame_*.png")) {
                        for (Path frame : frames) Files.deleteIfExists(frame);
                    }
                    try (DirectoryStream<Path> rest = Files.newDirectoryStream(j.output)) {
                        if (!rest.iterator().hasNext()) Files.delete(j.output);
                    }
                }
            } else {
                Files.deleteIfExists(j.output);
            }
        } catch (IOException e) {
            AuroraClient.LOGGER.warn("Memory could not remove the partial export {}", j.output, e);
        }
        deleteLog(j);
        MemoryNotices.record(j.failure == null ? "Export stopped" : j.failure);
    }

    private static String logTail(Job j) {
        if (j.log == null) return "";
        try {
            String text = Files.readString(j.log).strip();
            return text.length() > 600 ? text.substring(text.length() - 600) : text;
        } catch (IOException e) {
            return "";
        }
    }

    private static void deleteLog(Job j) {
        try {
            if (j.log != null) Files.deleteIfExists(j.log);
        } catch (IOException ignored) {
            // A temporary file; the system cleans it up.
        }
    }

    /** One export. Counters touched from both threads are atomic or volatile. */
    private static final class Job {
        final MemoryExportPlan plan;
        final MemoryExportPlan.Format format;
        final MemoryExportPlan.Quality quality;
        final Path ffmpeg;
        final Path output;
        final AtomicInteger inFlight = new AtomicInteger();
        volatile String failure;
        int width;
        int height;
        int captured;
        int warmFrames;
        long warmStartedMs;
        boolean closing;
        Process process;
        WritableByteChannel video;
        Path log;

        Job(MemoryExportPlan plan, MemoryExportPlan.Format format, MemoryExportPlan.Quality quality, Path ffmpeg, Path output) {
            this.plan = plan;
            this.format = format;
            this.quality = quality;
            this.ffmpeg = ffmpeg;
            this.output = output;
        }

        /** The first failure wins. */
        synchronized void fail(String message) {
            if (failure == null) failure = message;
        }
    }
}
