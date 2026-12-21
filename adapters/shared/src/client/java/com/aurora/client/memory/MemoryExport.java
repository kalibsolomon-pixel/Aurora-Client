package com.aurora.client.memory;

import com.aurora.client.AuroraClient;
import com.aurora.client.adapter.MemoryExportPreview;
import com.aurora.client.adapter.MemoryExportReadback;
import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.health.MixinHealth;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.InactivityFpsLimit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.WindowRenderState;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Renders the clip being watched to a video (ADR 0012): MP4 or WebM through
 * an FFmpeg the player installed, or a folder of PNG frames, at either the
 * window's size or a chosen resolution preset (720p, 1080p, 1440p, 4K, or
 * Vertical 1080×1920), with optional synced game audio ({@link MemoryExportAudio}).
 *
 * <p>While it runs, the game clock moves one video frame per rendered frame
 * ({@code MemoryExportClockMixin}), the main render target and camera aspect
 * ratio follow the locked export resolution ({@code MemoryExportCameraMixin},
 * {@code MemoryExportCaptureMixin}), the frame-rate cap, VSync and inactivity
 * throttle are lifted (and restored afterwards), and each frame is bulk-copied
 * from a pooled GPU staging buffer once the world is drawn, before the
 * interface. When the export size differs from the OS window (including if the
 * window is resized mid-export), a letterboxed preview target shows the export
 * and progress bar cleanly on screen ({@code MemoryExportPresentMixin}).
 * Video frames stream in order directly to FFmpeg's stdin ({@code rgb0} +
 * {@code vflip}); PNG frames encode in parallel onto a bounded worker pool.
 */
public final class MemoryExport {
    private enum State { IDLE, PREPARING, RUNNING, FINISHING }

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss");
    private static final int PNG_THREADS = Math.max(2, Math.min(8, Runtime.getRuntime().availableProcessors() / 2));
    private static final AtomicInteger PNG_THREAD_ID = new AtomicInteger(1);

    /** Lazily created so normal play spawns zero export threads; idle threads exit automatically after export. */
    private static final class WriterPool {
        static final ExecutorService EXECUTOR = create();
        private static ExecutorService create() {
            ThreadPoolExecutor exec = new ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
                Thread t = new Thread(r, "Aurora-Memory-Export");
                t.setDaemon(true);
                return t;
            });
            exec.allowCoreThreadTimeOut(true);
            return exec;
        }
    }

    /** Lazily created PNG encoder pool; workers time out and free stacks once a PNG export completes. */
    private static final class PngPool {
        static final ExecutorService EXECUTOR = create();
        private static ExecutorService create() {
            ThreadPoolExecutor exec = new ThreadPoolExecutor(PNG_THREADS, PNG_THREADS, 30L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
                Thread t = new Thread(r, "Aurora-Memory-PNG-" + PNG_THREAD_ID.getAndIncrement());
                t.setDaemon(true);
                return t;
            });
            exec.allowCoreThreadTimeOut(true);
            return exec;
        }
    }

    private static ExecutorService writer() { return WriterPool.EXECUTOR; }
    private static ExecutorService pngWorkers() { return PngPool.EXECUTOR; }

    private static State state = State.IDLE;
    private static boolean probing;
    private static long probeGeneration;
    static boolean busy() { return probing || active(); }
    private static Job job;
    /** Set when this frame's clock moved a whole video frame, so it is the next frame of the video. */
    private static boolean armed;
    /** Locked export framebuffer dimensions while rendering an export, or 0 when inactive. */
    private static int overrideWidth;
    private static int overrideHeight;
    /** True once an export has resized targets and needs cleanup on the next normal frame. */
    private static boolean releasePreviewPending;

    private MemoryExport() {}

    /** An export is under way (from pressing Export until the file is closed). */
    public static boolean active() { return state != State.IDLE; }

    /**
     * An export that records the game's interface is under way: Aurora's own
     * HUD, the viewer's bar and toasts, and the crosshair stay off the screen,
     * so only the clip's interface (chat, scoreboard, boss bar, titles) is recorded.
     */
    public static boolean interfaceExport() {
        Job j = job;
        return j != null && j.includeHud && state != State.IDLE;
    }

    /** Set when this frame's video frame waits until the interface is drawn. */
    private static boolean interfaceGrabPending;
    private static long titleUpdatedMs;

    /** Export framebuffer width override in pixels, or 0 when using the real window size. */
    public static int overrideWidth() { return overrideWidth; }

    /** Export framebuffer height override in pixels, or 0 when using the real window size. */
    public static int overrideHeight() { return overrideHeight; }

    /** Applies the export dimensions to the extracted window state before rendering. */
    public static void applyWindowState(WindowRenderState windowState) {
        if (windowState == null || overrideWidth <= 0 || overrideHeight <= 0) return;
        windowState.width = overrideWidth;
        windowState.height = overrideHeight;
    }

    /**
     * Runs at the start of {@code GameRenderer.render}: clears any preview target
     * binding from the previous frame, releases preview buffers once export has
     * ended, and ensures the main render target matches {@code windowState} on
     * every supported Minecraft version (including 26.1.2's {@code isResized} path).
     */
    public static void beforeRender(GameRenderer gameRenderer, WindowRenderState windowState) {
        if (state == State.IDLE && overrideWidth == 0 && !releasePreviewPending) return;
        MemoryExportPreview.endPresent();
        if (releasePreviewPending && overrideWidth == 0 && state == State.IDLE) {
            releasePreviewPending = false;
            MemoryExportPreview.release();
        }
        if (gameRenderer == null || windowState == null) return;
        if (windowState.width <= 0 || windowState.height <= 0) return;
        Minecraft mc = Minecraft.getInstance();
        RenderTarget main = NativeUi.mainTarget(mc);
        if (main == null) return;
        if (main.width != windowState.width || main.height != windowState.height) {
            gameRenderer.resize(windowState.width, windowState.height);
            MemoryExportPreview.clearResizedFlag(windowState);
        } else if (overrideWidth > 0) {
            // An OS window resize mid-export must not force a redundant resize of the locked export target.
            MemoryExportPreview.clearResizedFlag(windowState);
        }
    }

    /**
     * Runs after {@link #capture()} and before {@code GuiRenderer.render}: when
     * the main render target differs from the real OS window size (custom preset
     * or mid-export window resize), renders a letterboxed preview into a
     * window-sized target so the progress bar and swapchain stay unclipped.
     */
    public static void preparePreview(WindowRenderState windowState) {
        if (windowState == null) return;
        if (overrideWidth <= 0 && !releasePreviewPending) return;
        if (!previewAvailable()) return;
        Minecraft mc = Minecraft.getInstance();
        RenderTarget main = NativeUi.mainTarget(mc);
        if (main == null) return;
        int realW = mc.getWindow().getWidth();
        int realH = mc.getWindow().getHeight();
        if (realW > 0 && realH > 0 && (main.width != realW || main.height != realH)) {
            MemoryExportPreview.beginPreview(mc, main, windowState);
        }
    }

    /** False when the preview mixin failed or stood down (VulkanMod presents frames itself). */
    private static boolean previewAvailable() {
        return !MixinHealth.failed("memory.MemoryExportPresentMixin")
                && !MixinHealth.stoodDown("memory.MemoryExportPresentMixin");
    }

    /** One reading for the bar, percentage and clock. Never show source timestamps or count cuts. */
    record Display(String status, String output, String detail, float progress, boolean cancellable) {}

    static Display display(MemoryViewer.Session s) {
        Job j = job;
        if (j == null) return null;
        long now = System.nanoTime();
        if (j.display != null && state == j.displayState && now - j.displayAt < 100_000_000L
                && j.displayWidth == j.targetWidth) return j.display;
        j.displayState = state;
        j.displayAt = now;
        if (j.outputLabel == null || j.displayWidth != j.targetWidth) {
            j.displayWidth = j.targetWidth;
            j.outputLabel = j.plan.outputLabel(j.format, j.targetWidth, j.targetHeight);
        }
        boolean done = state == State.FINISHING;
        // Rebuilding the world at a cut can temporarily put the playhead on an earlier keyframe.
        if (done) j.elapsedMs = j.plan.playableMs();
        else if (j.captured > 0) j.elapsedMs = Math.max(j.elapsedMs, j.plan.elapsedMs(s.playback.positionMs()));
        float progress = (float) j.elapsedMs / j.plan.playableMs();
        String status = switch (state) {
            case IDLE -> "";
            case PREPARING -> j.readback != null ? "Loading next scene" : "Preparing export";
            case RUNNING -> "Exporting " + Math.min(99, (int) (100 * progress)) + "%";
            case FINISHING -> "Finishing export";
        };
        if (j.visit != null) status = "Shot " + (j.visit.index() + 1) + "/" + j.visit.project().cuts().size()
                + MemoryText.SEPARATOR + status;
        String detail = "Footage " + MemoryTimelineView.formatPrecise(j.elapsedMs) + " / "
                + MemoryTimelineView.formatPrecise(j.plan.playableMs()) + MemoryText.SEPARATOR
                + j.captured + (j.captured == 1 ? " frame" : " frames");
        return j.display = new Display(status, j.outputLabel, detail, progress, !done || j.visit != null);
    }

    /** Folder exports are saved in: {@code memories/exports}. */
    public static Path directory() {
        return MemoryClips.directory().resolve("exports");
    }

    /** Exports the in-to-out range of the clip being watched, or the whole clip, with Memory's export settings. */
    public static void start(Minecraft mc) {
        start(mc, false, null);
    }

    static void startProject(Minecraft mc, MemoryProjects.Visit visit) {
        start(mc, false, visit);
    }

    private static void start(Minecraft mc, boolean checked, MemoryProjects.Visit visit) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null || state != State.IDLE || probing || visit != null && s.visit != visit) return;
        if (MixinHealth.failed("memory.MemoryExportClockMixin") || MixinHealth.failed("memory.MemoryExportCaptureMixin")) {
            MemoryNotices.record("Export isn't available this session");
            return;
        }
        if (s.loading) {
            MemoryNotices.record("Wait for the clip to load");
            return;
        }
        var range = s.outputRange();
        if (range == null) {
            MemoryNotices.record("Select a range with recorded footage");
            return;
        }
        long in = range.inMs(), out = range.outMs();
        AuroraConfig cfg = AuroraConfig.get();
        MemoryExportPlan.Resolution resolution = cfg.memoryExportResolution == null
                ? MemoryExportPlan.Resolution.WINDOW : cfg.memoryExportResolution;
        if (!resolution.isWindow() && (MixinHealth.failed("memory.MemoryExportCameraMixin")
                || !previewAvailable())) {
            MemoryNotices.record("Custom export resolution isn't available this session");
            return;
        }
        MemoryExportPlan.Format format = visit == null ? cfg.memoryExportFormat : MemoryExportPlan.Format.MP4;
        Path ffmpeg = null;
        MemoryFfmpegPlan.VideoEncoder encoder = null;
        if (format.needsFfmpeg()) {
            MemoryFfmpegPlan.Found found = MemoryFfmpeg.find();
            if (found == null) {
                MemoryFfmpeg.openConsent(mc, NativeUi.screen(mc), () -> { if (s == MemoryViewer.session()) start(mc, false, visit); });
                return;
            }
            MemoryFfmpegPlan.ProbeResult probe = MemoryFfmpeg.cachedProbe(found);
            if (probe == null) {
                probing = true;
                long ticket = ++probeGeneration;
                MemoryFfmpeg.probeAsync(found, mc,
                        ignored -> {
                            if (ticket != probeGeneration) return;
                            probing = false;
                            if (s == MemoryViewer.session() && (visit == null || NativeUi.screen(mc) == null)) start(mc, false, visit);
                        },
                        error -> {
                            if (ticket != probeGeneration) return;
                            probing = false;
                            MemoryNotices.record(error);
                        });
                return;
            }
            encoder = probe.encoderFor(format);
            if (encoder == null) {
                MemoryNotices.record(format == MemoryExportPlan.Format.WEBM
                        ? "This FFmpeg build doesn't support WebM export; try MP4 or PNG frames"
                        : "This FFmpeg build has no H.264 encoder; try PNG frames");
                return;
            }
            ffmpeg = found.executable();
        }
        if (!checked) {
            int limit = cfg.memoryStorageGiB;
            probing = true;
            long ticket = ++probeGeneration;
            java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try { return MemoryStorage.canStart(MemoryClips.directory(), limit); }
                catch (IOException e) { return false; }
            }, MemoryRecording.preflight).whenCompleteAsync((allowed, error) -> {
                if (!probing || ticket != probeGeneration) return;
                probing = false;
                if (s != MemoryViewer.session() || state != State.IDLE || visit != null && NativeUi.screen(mc) != null) return;
                if (error != null || !Boolean.TRUE.equals(allowed)) {
                    MemoryNotices.record("Check free space and the Memory storage budget");
                    return;
                }
                start(mc, true, visit);
            }, mc::execute);
            return;
        }
        String name = s.file.getFileName().toString();
        String clip = name.endsWith(MemoryClipFile.EXTENSION) ? name.substring(0, name.length() - MemoryClipFile.EXTENSION.length()) : name;
        Path output = directory().resolve(MemoryExportPlan.outputName(clip, STAMP.format(LocalDateTime.now()), format));
        if (visit != null) output = visit.movie().part(visit.index());
        job = new Job(new MemoryExportPlan(in, out, cfg.memoryExportFrameRate.fps, s.playback.selectedSpeed(), s.outputGaps(), s.edits.speedKeys),
                format, cfg.memoryExportQuality, resolution, ffmpeg, encoder, output);
        job.visit = visit;
        Job active = job;
        active.monitor = MemoryStorage.monitorSpace(MemoryClips.directory(), active.encoderProcess::remaining, () -> {
            active.fail("Export stopped. Check free disk space");
            active.encoderProcess.stop();
        });
        job.audio = MemoryExportAudio.start(mc, cfg.memoryExportAudio && format.carriesAudio(), format, job.output,
                cfg.memoryExportFrameRate.fps, visit == null ? null : visit.movie());
        liftLimits(job, mc);
        state = State.PREPARING;
        armed = false;
        NativeUi.setScreen(mc, null);
        MemoryViewer.setPaused(true);
        MemoryViewer.seek(mc, in);
        // The interface is drawn at the window's size, so it can only go into Window-resolution exports.
        job.includeHud = cfg.memoryExportHud && resolution.isWindow();
        if (cfg.memoryExportHud && !resolution.isWindow()) {
            MemoryNotices.record("The interface goes into Window-resolution exports only; exporting without it");
        }
        interfaceGrabPending = false;
        AuroraClient.LOGGER.info("Memory is exporting {} ({}, {}) to {}", s.file, resolution.label,
                encoder == null ? format.label : encoder.ffmpegName, output);
    }

    /** Stops the export and removes what it wrote so far. A finishing reel must not start another shot. */
    public static void cancel() {
        MemoryExportAudio.releaseRetained(Minecraft.getInstance());
        Job j = job;
        probeGeneration++;
        probing = false;
        if (j == null) return;
        if (state == State.FINISHING) {
            if (j.visit != null) {
                j.cancelAdvance = true;
                j.encoderProcess.stop();
            }
            return;
        }
        j.fail("Export cancelled");
        abort(j);
    }

    /** Restores lifted frame-rate limits, resolution override and GPU buffers if the client shuts down mid-export. */
    public static void shutdown(Minecraft mc) {
        MemoryExportAudio.releaseRetained(mc);
        probeGeneration++;
        probing = false;
        Job j = job;
        clearOverride();
        MemoryExportPreview.release();
        releasePreviewPending = false;
        if (j == null) return;
        restoreLimits(j, mc);
        MemoryExportAudio.restoreDevice(j.audio, mc);
        j.cancelAdvance = true;
        j.monitor.cancel(false);
        j.fail("Export cancelled");
        j.encoderProcess.stop();
        if (state != State.FINISHING) {
            abort(j);
            deleteLog(j);
        } else if (j.readback != null) {
            j.readback.close();
            j.readback = null;
            deleteLog(j);
        }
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
        if (j.inFlight.get() >= j.maxInFlight) return 0;
        armed = true;
        return j.plan.frameMs();
    }

    /** Drop the fractional tick accumulated on the wall clock before a segment starts. */
    public static boolean takeClockReset() {
        if (job == null || !job.resetClock) return false;
        job.resetClock = false;
        return true;
    }

    /** Never feed packets past the chosen out point, even if the next tick would cross a cut. */
    static long playbackLimit(long clipEndMs) {
        return state == State.RUNNING && job != null ? job.plan.endMs() : clipEndMs;
    }

    /** A resume keyframe rebuilds the world. Warm it up before writing another video or audio frame. */
    static void beforeCut() {
        if (state != State.RUNNING || job == null) return;
        armed = false;
        interfaceGrabPending = false;
        job.warmup.reset();
        job.warmStartedMs = System.currentTimeMillis();
        state = State.PREPARING;
        MemoryViewer.setPaused(true);
    }

    /** Each frame, once the world is drawn and before the interface is. */
    public static void capture() {
        Job j = job;
        if (j == null) return;
        if (state == State.FINISHING) {
            // Every frame is captured; once the last GPU readback finishes, restore the render target and close the output.
            if (j.inFlight.get() == 0 && !j.closing) {
                j.closing = true;
                if (j.readback != null) {
                    j.readback.close();
                    j.readback = null;
                }
                clearOverride();
                writer().execute(() -> close(j));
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
                if (!j.overrideLocked) {
                    int winW = Math.max(2, mc.getWindow().getWidth());
                    int winH = Math.max(2, mc.getWindow().getHeight());
                    MemoryExportPlan.Dimensions dims = MemoryExportPlan.resolveDimensions(
                            j.resolution, winW, winH, MemoryExportPreview.maxTextureSize());
                    j.targetWidth = dims.width();
                    j.targetHeight = dims.height();
                    j.overrideLocked = true;
                    j.warmStartedMs = System.currentTimeMillis();
                    if (!MixinHealth.failed("memory.MemoryExportCameraMixin")) {
                        overrideWidth = dims.width();
                        overrideHeight = dims.height();
                        releasePreviewPending = true;
                    }
                    RenderTarget current = NativeUi.mainTarget(mc);
                    if (current == null || current.width != dims.width() || current.height != dims.height()) {
                        // Let the next frame apply the export projection and resized targets before warming up.
                        return;
                    }
                }
                RenderTarget target = NativeUi.mainTarget(mc);
                if (target == null || target.width != j.targetWidth || target.height != j.targetHeight) {
                    if (System.currentTimeMillis() - j.warmStartedMs >= MemoryExportPlan.Warmup.MAX_WAIT_MS) {
                        j.fail("The export size could not be applied");
                    }
                    return;
                }
                long fadeMs = (long) Math.ceil(mc.options.chunkSectionFadeInTime().get() * 1000.0);
                if (!j.warmup.ready(System.nanoTime() / 1_000_000L, mc.levelRenderer.hasRenderedAllSections(), fadeMs))
                    return;
                if (j.readback == null) {
                    j.width = target.width;
                    j.height = target.height;
                    j.frameBytes = j.width * j.height * 4;
                    j.maxInFlight = MemoryExportPlan.maxInFlight(j.frameBytes, j.format);
                    j.readback = new MemoryExportReadback(j.width, j.height);
                    writer().execute(() -> open(j));
                }
                MemoryExportAudio.prepareToRecord(j.audio, mc);
                j.resetClock = true;
                state = State.RUNNING;
                MemoryViewer.setPaused(false);
                if (j.includeHud) interfaceGrabPending = true;
                else captureFrame(j, mc, s);
            }
            case RUNNING -> {
                if (!armed) return;
                armed = false;
                if (s.loading || !s.cameraPlaced || mc.level == null) return;
                if (j.includeHud) interfaceGrabPending = true;
                else captureFrame(j, mc, s);
            }
            case FINISHING, IDLE -> { }
        }
    }

    /**
     * Each frame, once the interface is drawn too: an export that records the
     * interface reads its frame here instead of before the interface. Its
     * progress shows in the window title, since the bar is kept out of the video.
     */
    public static void captureAfterInterface() {
        Job j = job;
        if (j == null || !interfaceGrabPending) return;
        interfaceGrabPending = false;
        Minecraft mc = Minecraft.getInstance();
        MemoryViewer.Session s = MemoryViewer.session();
        if (state != State.RUNNING || s == null) return;
        captureFrame(j, mc, s);
        long now = System.currentTimeMillis();
        if (state == State.FINISHING || now - titleUpdatedMs > 500) {
            titleUpdatedMs = now;
            var display = display(s);
            if (display != null) mc.getWindow().setTitle("Minecraft · Memory: " + display.status()
                    + (display.cancellable() ? " (Esc cancels)" : ""));
        }
    }

    /** Finalize only after the last frame has actually been submitted, including HUD exports. */
    private static void captureFrame(Job j, Minecraft mc, MemoryViewer.Session s) {
        if (!j.plan.shouldCapture(j.captured, s.playback.positionMs())) return;
        grab(j, mc);
        if (j.failure == null && s.playback.positionMs() >= j.plan.endMs()) {
            state = State.FINISHING;
            restoreLimits(j, mc);
            if (j.visit == null || j.visit.index() + 1 == j.visit.project().cuts().size())
                MemoryExportAudio.restoreDevice(j.audio, mc);
            MemoryViewer.setPaused(true);
        }
    }

    private static void grab(Job j, Minecraft mc) {
        RenderTarget target = NativeUi.mainTarget(mc);
        if (target.width != j.width || target.height != j.height) {
            j.fail("The render target changed size, so the export stopped");
            return;
        }
        int index = j.captured++;
        byte[] frame = j.borrowFrame();
        j.inFlight.incrementAndGet();
        try {
            boolean scheduled = j.readback.readback(target, frame, ok -> {
                if (!ok) {
                    j.returnFrame(frame);
                    if (j.failure == null && job == j) {
                        j.fail("Couldn't read the frame back");
                    }
                    j.finishInFlight();
                    return;
                }
                if (j.format == MemoryExportPlan.Format.PNG) {
                    pngWorkers().execute(() -> writePng(j, index, frame));
                } else {
                    writer().execute(() -> writeVideo(j, index, frame));
                }
            });
            if (!scheduled) {
                j.returnFrame(frame);
                j.finishInFlight();
                j.fail("Couldn't read the frame back");
            } else {
                MemoryExportAudio.captureFrame(j.audio, writer());
            }
        } catch (RuntimeException e) {
            j.returnFrame(frame);
            j.finishInFlight();
            AuroraClient.LOGGER.warn("Memory could not read back an export frame", e);
            j.fail("Couldn't read the frame back");
        }
    }

    /** Back to the wall clock with the clip paused; the writer removes the partial output. */
    private static void abort(Job j) {
        if (job != j) return;
        j.monitor.cancel(false);
        j.encoderProcess.stop();
        job = null;
        state = State.IDLE;
        armed = false;
        clearOverride();
        restoreLimits(j, Minecraft.getInstance());
        MemoryExportAudio.restoreDevice(j.audio, Minecraft.getInstance());
        if (j.readback != null) {
            j.readback.close();
            j.readback = null;
        }
        MemoryViewer.setPaused(true);
        interfaceGrabPending = false;
        if (j.includeHud) Minecraft.getInstance().updateTitle();
        writer().execute(() -> discard(j));
    }

    /** Clears the export framebuffer override so the next frame restores the real window size. */
    private static void clearOverride() {
        if (overrideWidth != 0 || overrideHeight != 0) {
            overrideWidth = 0;
            overrideHeight = 0;
            releasePreviewPending = true;
        }
    }

    /** Lifts VSync, FPS cap and AFK throttling while exporting so frame pacing doesn't cap throughput. */
    private static void liftLimits(Job j, Minecraft mc) {
        if (mc == null || mc.options == null || j.limitsLifted) return;
        j.prevVsync = mc.options.enableVsync().get();
        j.prevFramerateLimit = mc.options.framerateLimit().get();
        j.prevInactivityLimit = mc.options.inactivityFpsLimit().get();
        j.limitsLifted = true;
        mc.options.enableVsync().set(false);
        mc.options.framerateLimit().set(Options.UNLIMITED_FRAMERATE_CUTOFF);
        mc.options.inactivityFpsLimit().set(InactivityFpsLimit.MINIMIZED);
    }

    /** Restores the player's exact VSync, FPS cap and inactivity settings (idempotent). */
    private static void restoreLimits(Job j, Minecraft mc) {
        if (j == null || !j.limitsLifted || mc == null || mc.options == null) return;
        j.limitsLifted = false;
        mc.options.enableVsync().set(j.prevVsync);
        mc.options.framerateLimit().set(j.prevFramerateLimit);
        mc.options.inactivityFpsLimit().set(j.prevInactivityLimit);
    }

    // ---- On the writer / PNG worker threads ----

    private static void open(Job j) {
        try {
            j.files.prepare();
            MemoryExportAudio.openWriter(j.audio);
            if (j.format == MemoryExportPlan.Format.PNG) return;
            j.log = Files.createTempFile("aurora-ffmpeg", ".log");
            // A GIF's frames go to an intermediate video first; gif() turns it into the GIF once they are all in.
            Path encodeTo = j.format == MemoryExportPlan.Format.GIF ? MemoryExportPlan.gifIntermediate(j.output) : j.output;
            List<String> command = j.plan.ffmpegCommand(j.ffmpeg.toString(), j.width, j.height, j.format, j.quality, j.encoder, encodeTo);
            j.process = j.encoderProcess.start(new ProcessBuilder(command)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(j.log.toFile()));
            j.video = j.process.getOutputStream();
        } catch (IOException | RuntimeException e) {
            AuroraClient.LOGGER.warn("Memory could not start its export to {}", j.output, e);
            j.fail(j.format.needsFfmpeg() ? "Couldn't start FFmpeg" : "Couldn't create the export folder");
        } finally {
            j.opened.countDown();
        }
    }

    private static void writeVideo(Job j, int index, byte[] frame) {
        try {
            if (j.failure != null || j.video == null) return;
            j.video.write(frame, 0, j.frameBytes);
        } catch (IOException | RuntimeException e) {
            if (j.failure == null) AuroraClient.LOGGER.warn("Memory could not write export frame {}", index, e);
            j.fail("FFmpeg stopped, so the export stopped");
        } finally {
            j.returnFrame(frame);
            j.finishInFlight();
        }
    }

    private static void writePng(Job j, int index, byte[] frame) {
        MemoryPngWriter.Scratch scratch = null;
        try {
            j.opened.await();
            if (j.failure != null) return;
            scratch = j.borrowScratch();
            MemoryPngWriter.writeOpaqueBottomUp(j.output.resolve(MemoryExportPlan.frameName(index)),
                    frame, j.width, j.height, scratch);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            j.fail("Export interrupted");
        } catch (IOException | RuntimeException e) {
            if (j.failure == null) AuroraClient.LOGGER.warn("Memory could not write export frame {}", index, e);
            j.fail("Couldn't write the frames");
        } finally {
            if (scratch != null) j.returnScratch(scratch);
            j.returnFrame(frame);
            j.finishInFlight();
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
        j.releasePools();
        if (j.failure == null && j.format == MemoryExportPlan.Format.GIF) gif(j);
        if (j.failure == null) {
            MemoryExportAudio.finishAndMux(j.audio, j.ffmpeg, j.format, j.output, j.encoderProcess, j::fail);
        }
        j.monitor.cancel(false);
        if (j.failure != null) {
            j.encoderProcess.stop();
            discard(j);
        } else {
            deleteLog(j);
            try {
                Path saved = j.files.publish();
                AuroraClient.LOGGER.info("Memory exported {} frames to {}", j.captured, saved);
                if (j.visit != null) {
                    try {
                        var shape = new MemoryProjectMovie.Shape(j.width, j.height, j.plan.fps(),
                                j.audio != null, j.encoder, j.quality);
                        boolean done = j.visit.movie().add(j.visit.index(), saved, shape, j.captured,
                                j.ffmpeg, j.encoderProcess);
                        j.projectSuccess = true;
                        if (done) MemoryNotices.record("Reel saved in memories/exports");
                    } catch (IOException | RuntimeException failure) {
                        AuroraClient.LOGGER.warn("Memory could not assemble project", failure);
                        MemoryNotices.record("Couldn't join the reel. Finished shots kept in exports");
                    }
                } else MemoryNotices.record("Exported " + MemoryNotices.duration(Math.round(j.captured * 1000.0 / j.plan.fps()))
                        + " to memories/exports");
                cleanup(j);
            } catch (IOException | RuntimeException e) {
                // The render is complete. Preserve it even when the final rename fails.
                AuroraClient.LOGGER.warn("Memory kept a finished export at {}", j.output, e);
                MemoryNotices.record("Couldn’t rename export. Kept in exports/" + j.output.getParent().getFileName());
            }
        }
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            clearOverride();
            restoreLimits(j, mc);
            if (j.includeHud) mc.updateTitle();
            if (job == j) {
                job = null;
                state = State.IDLE;
                var s = MemoryViewer.session();
                if (j.projectSuccess && !j.cancelAdvance && s != null && NativeUi.screen(mc) == null) {
                    boolean next = false;
                    try {
                        next = j.visit.advance(mc, s);
                    } finally {
                        if (next) MemoryExportAudio.retain(mc, j.audio, j.visit.movie());
                        else MemoryExportAudio.restoreDevice(j.audio, mc);
                    }
                    return;
                }
            }
            MemoryExportAudio.restoreDevice(j.audio, mc);
        });
    }

    /** The GIF's two passes over its intermediate video: a palette for the whole clip, then the GIF through it. */
    private static void gif(Job j) {
        Path part = MemoryExportPlan.gifIntermediate(j.output);
        Path palette = MemoryExportPlan.gifPalette(j.output);
        try {
            j.encoderProcess.reserve(Files.size(part), j.output);
            for (List<String> pass : List.of(j.plan.gifPaletteCommand(j.ffmpeg.toString(), part, palette),
                    j.plan.gifEncodeCommand(j.ffmpeg.toString(), part, palette, j.output))) {
                Process p = j.encoderProcess.start(new ProcessBuilder(pass)
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.appendTo(j.log.toFile())));
                if (!p.waitFor(10, TimeUnit.MINUTES)) {
                    p.destroyForcibly();
                    j.fail("FFmpeg took too long to make the GIF");
                    return;
                }
                if (p.exitValue() != 0) {
                    AuroraClient.LOGGER.warn("FFmpeg exited with {} making the GIF {}: {}", p.exitValue(), j.output, logTail(j));
                    j.fail("FFmpeg couldn't make the GIF");
                    return;
                }
            }
        } catch (IOException e) {
            AuroraClient.LOGGER.warn("Memory could not make the GIF {}", j.output, e);
            j.fail("FFmpeg couldn't make the GIF");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            j.fail("Export interrupted");
        } finally {
            deleteGifParts(j);
        }
    }

    private static void deleteGifParts(Job j) {
        if (j.format != MemoryExportPlan.Format.GIF) return;
        try {
            Files.deleteIfExists(MemoryExportPlan.gifIntermediate(j.output));
            Files.deleteIfExists(MemoryExportPlan.gifPalette(j.output));
        } catch (IOException e) {
            AuroraClient.LOGGER.warn("Memory could not remove the GIF's working files beside {}", j.output, e);
        }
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
        if (j.format == MemoryExportPlan.Format.PNG) {
            j.awaitInFlightDrain(5_000);
        }
        j.releasePools();
        if (j.files.ownsWork()) {
            MemoryExportAudio.discard(j.audio);
            deleteGifParts(j);
            cleanup(j);
        }
        deleteLog(j);
        MemoryNotices.record(j.failure == null ? "Export stopped" : j.failure);
    }

    private static void cleanup(Job j) {
        try {
            j.files.cleanup();
        } catch (IOException | RuntimeException e) {
            AuroraClient.LOGGER.warn("Memory could not remove export working files for {}", j.output, e);
        }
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
        /** Records the game's interface too (Window resolution only). */
        boolean includeHud;
        final MemoryExportPlan.Resolution resolution;
        final Path ffmpeg;
        final MemoryFfmpegPlan.VideoEncoder encoder;
        final MemoryExportFiles files;
        final Path output;
        final AtomicInteger inFlight = new AtomicInteger();
        final Object drainMonitor = new Object();
        final CountDownLatch opened = new CountDownLatch(1);
        final ConcurrentLinkedQueue<byte[]> framePool = new ConcurrentLinkedQueue<>();
        final ConcurrentLinkedQueue<MemoryPngWriter.Scratch> pngScratchPool = new ConcurrentLinkedQueue<>();
        MemoryProjects.Visit visit;
        boolean projectSuccess;
        volatile boolean cancelAdvance;
        final MemoryExportProcess encoderProcess = new MemoryExportProcess();
        java.util.concurrent.ScheduledFuture<?> monitor;
        volatile String failure;
        volatile boolean poolsClosed;
        boolean overrideLocked;
        int targetWidth;
        int targetHeight;
        int width;
        int height;
        int frameBytes;
        int maxInFlight = 8;
        int captured;
        Display display;
        State displayState;
        long displayAt, elapsedMs;
        int displayWidth;
        String outputLabel;
        final MemoryExportPlan.Warmup warmup = new MemoryExportPlan.Warmup();
        boolean resetClock;
        long warmStartedMs;
        boolean closing;
        boolean limitsLifted;
        boolean prevVsync;
        int prevFramerateLimit;
        InactivityFpsLimit prevInactivityLimit;
        MemoryExportReadback readback;
        MemoryExportAudio audio;
        Process process;
        OutputStream video;
        Path log;

        Job(MemoryExportPlan plan, MemoryExportPlan.Format format, MemoryExportPlan.Quality quality,
            MemoryExportPlan.Resolution resolution, Path ffmpeg, MemoryFfmpegPlan.VideoEncoder encoder, Path output) {
            this.plan = plan;
            this.format = format;
            this.quality = quality;
            this.resolution = resolution;
            this.ffmpeg = ffmpeg;
            this.encoder = encoder;
            this.files = new MemoryExportFiles(output, format);
            this.output = files.output;
        }

        byte[] borrowFrame() {
            byte[] buf = framePool.poll();
            return buf != null ? buf : new byte[frameBytes];
        }

        void returnFrame(byte[] buf) {
            if (!poolsClosed && buf != null && buf.length == frameBytes) {
                framePool.offer(buf);
            }
        }

        MemoryPngWriter.Scratch borrowScratch() {
            MemoryPngWriter.Scratch s = pngScratchPool.poll();
            return s != null ? s : new MemoryPngWriter.Scratch();
        }

        void returnScratch(MemoryPngWriter.Scratch s) {
            if (poolsClosed) {
                s.close();
            } else {
                pngScratchPool.offer(s);
            }
        }

        void finishInFlight() {
            if (inFlight.decrementAndGet() == 0) {
                synchronized (drainMonitor) {
                    drainMonitor.notifyAll();
                }
            }
        }

        void awaitInFlightDrain(long timeoutMs) {
            long deadline = System.currentTimeMillis() + timeoutMs;
            synchronized (drainMonitor) {
                while (inFlight.get() > 0) {
                    long rem = deadline - System.currentTimeMillis();
                    if (rem <= 0) break;
                    try {
                        drainMonitor.wait(rem);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }

        void releasePools() {
            poolsClosed = true;
            framePool.clear();
            MemoryPngWriter.Scratch s;
            while ((s = pngScratchPool.poll()) != null) {
                s.close();
            }
        }

        /** The first failure wins. */
        synchronized void fail(String message) {
            if (failure == null) failure = message;
        }
    }
}
