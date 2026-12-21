package com.aurora.client.memory;

import com.aurora.client.AuroraClient;
import com.aurora.client.health.MixinHealth;
import net.minecraft.client.Minecraft;
import org.lwjgl.openal.ALC;
import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.ALCCapabilities;
import org.lwjgl.openal.SOFTLoopback;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Deterministic in-game audio capture for Memory exports (ADR 0012).
 *
 * <p>While an export with audio runs, Minecraft's OpenAL {@code Library} is
 * reloaded onto an OpenAL Soft {@code ALC_SOFT_loopback} device (48 kHz,
 * 16-bit signed stereo). Each captured video frame renders exactly
 * {@code sampleRate / fps} audio sample frames (carrying any remainder) on
 * {@code SoundEngine}'s own executor thread, after all queued channel plays,
 * stream updates and listener moves for that frame have executed. Samples
 * stream to a WAV file on {@code MemoryExport}'s single writer thread; MP4
 * and WebM exports then run a quick stream-copy FFmpeg mux pass and replace
 * the output atomically, while PNG-frame exports keep {@code audio.wav}
 * beside the frames.
 *
 * <p>The real audio device is always restored on finish, cancel, failure,
 * leaving the clip and shutdown. If loopback capture or its hooks are
 * unavailable, exports proceed video-only and notify the player with a toast.
 */
public final class MemoryExportAudio {
    private static final Object DEVICE_LOCK = new Object();
    private static final long RENDER_TIMEOUT_MS = 2_000;
    private static final long BUFFER_LOAD_TIMEOUT_MS = 5_000;

    private static volatile boolean loopbackRequested;
    private static volatile long loopbackDevice;
    private static volatile Executor soundExecutor;

    private final MemoryExportAudioPlan plan;
    private final MemoryExportPlan.Format format;
    private final Path output;
    private final Path wavPath;
    private final AtomicBoolean restored = new AtomicBoolean();
    private final ConcurrentLinkedQueue<byte[]> pcmPool = new ConcurrentLinkedQueue<>();
    private short[] renderScratch = new short[0];
    private MemoryWavWriter writer;
    private volatile boolean failed;
    private volatile String writeFailure;

    private MemoryExportAudio(MemoryExportAudioPlan plan, MemoryExportPlan.Format format, Path output) {
        this.plan = plan;
        this.format = format;
        this.output = output;
        this.wavPath = MemoryExportAudioPlan.wavPath(output, format);
    }

    // ---- Mixin hooks (called from Library and SoundEngine mixins) ----

    /** True while an export wants OpenAL to open a loopback device on reload. */
    public static boolean wantsLoopback() {
        return loopbackRequested;
    }

    /** True while the active OpenAL device is our loopback capture device. */
    public static boolean isLoopbackActive() {
        return loopbackDevice != 0L;
    }

    /** True if {@code device} is our active loopback capture device handle. */
    public static boolean isLoopbackDevice(long device) {
        return device != 0L && device == loopbackDevice;
    }

    /** Records {@code SoundEngine}'s single-threaded executor so sample rendering serializes with AL calls. */
    public static void bindExecutor(Executor executor) {
        if (executor != null) {
            soundExecutor = executor;
        }
    }

    /**
     * Opens an OpenAL Soft loopback device for {@code Library.openDeviceOrFallback},
     * or returns {@code 0L} to let vanilla fall back to the real audio device.
     */
    public static long openLoopbackDevice() {
        if (!loopbackRequested) return 0L;
        try {
            // Ensure LWJGL's ALC ICD has the global ALC_SOFT_loopback function pointers loaded.
            ALCCapabilities globalCaps = ALC.createCapabilities(0L);
            if (!globalCaps.ALC_SOFT_loopback
                    || globalCaps.alcLoopbackOpenDeviceSOFT == 0L
                    || globalCaps.alcIsRenderFormatSupportedSOFT == 0L
                    || globalCaps.alcRenderSamplesSOFT == 0L) {
                return 0L;
            }
            long device = SOFTLoopback.alcLoopbackOpenDeviceSOFT((CharSequence) null);
            if (device == 0L) return 0L;
            if (ALC10.alcGetError(device) != ALC10.ALC_NO_ERROR) {
                ALC10.alcCloseDevice(device);
                return 0L;
            }
            boolean supported = SOFTLoopback.alcIsRenderFormatSupportedSOFT(
                    device,
                    MemoryExportAudioPlan.SAMPLE_RATE,
                    SOFTLoopback.ALC_STEREO_SOFT,
                    SOFTLoopback.ALC_SHORT_SOFT);
            if (!supported) {
                ALC10.alcCloseDevice(device);
                return 0L;
            }
            synchronized (DEVICE_LOCK) {
                loopbackDevice = device;
            }
            return device;
        } catch (Throwable t) {
            AuroraClient.LOGGER.warn("Memory could not open an OpenAL loopback device", t);
            return 0L;
        }
    }

    /** Clears our loopback handle before {@code Library.cleanup()} destroys the context and closes the device. */
    public static void onLibraryCleanup(long device) {
        if (device == 0L) return;
        synchronized (DEVICE_LOCK) {
            if (loopbackDevice == device) {
                loopbackDevice = 0L;
            }
        }
    }

    /**
     * Waits briefly for an async sound buffer/stream decode during loopback export
     * so {@code SoundEngine.play}'s {@code thenAccept} enqueues {@code channel.play()}
     * onto {@code SoundEngineExecutor} before this frame's audio samples are rendered.
     */
    public static void awaitFuture(CompletableFuture<?> future) {
        if (future == null || future.isDone()) return;
        try {
            future.get(BUFFER_LOAD_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            AuroraClient.LOGGER.debug("Memory export sound buffer decode did not complete cleanly", e);
        }
    }

    /** Checks whether OpenAL Soft exposes {@code ALC_SOFT_loopback} on this system. */
    static boolean isLoopbackSupported() {
        try {
            var fp = ALC.getFunctionProvider();
            if (fp == null) return false;
            return ALC10.alcIsExtensionPresent(0L, "ALC_SOFT_loopback")
                    && fp.getFunctionAddress("alcLoopbackOpenDeviceSOFT") != 0L
                    && fp.getFunctionAddress("alcIsRenderFormatSupportedSOFT") != 0L
                    && fp.getFunctionAddress("alcRenderSamplesSOFT") != 0L;
        } catch (Throwable t) {
            AuroraClient.LOGGER.debug("Memory could not probe ALC_SOFT_loopback", t);
            return false;
        }
    }

    // ---- Export lifecycle hooks (called from MemoryExport) ----

    // Only the client thread can hand a loopback device to the next shot. A failed
    // load, interrupted transition or stalled disk check must never leave the game muted.
    private static MemoryExportAudio retained;
    private static MemoryProjectMovie reel;
    private static long generation;

    static void retain(Minecraft mc, MemoryExportAudio audio, MemoryProjectMovie movie) {
        if (audio == null || audio.restored.get()) return;
        retained = audio;
        reel = movie;
        long ticket = ++generation;
        java.util.concurrent.CompletableFuture.delayedExecutor(5, java.util.concurrent.TimeUnit.SECONDS, mc)
                .execute(() -> { if (ticket == generation) releaseRetained(mc); });
    }

    static void releaseRetained(Minecraft mc) {
        restoreDevice(retained, mc);
        retained = null;
        reel = null;
        generation++;
    }


    /**
     * Starts loopback audio capture for an export when {@code enabled} is true.
     * Returns {@code null} when audio is disabled or unavailable (with a player
     * toast in the unavailable case so video-only export continues cleanly).
     */
    static MemoryExportAudio start(Minecraft mc, boolean enabled,
                                   MemoryExportPlan.Format format, Path output, int fps, MemoryProjectMovie movie) {
        if (retained != null && enabled && movie == reel && loopbackRequested && loopbackDevice != 0L
                && soundExecutor != null && retained.restored.compareAndSet(false, true)) {
            retained = null;
            reel = null;
            generation++;
            return new MemoryExportAudio(new MemoryExportAudioPlan(fps), format, output);
        }
        releaseRetained(mc);
        if (!enabled) return null;
        if (MixinHealth.failed("memory.MemoryExportAudioLibraryMixin")
                || MixinHealth.failed("memory.MemoryExportAudioEngineMixin")
                || !isLoopbackSupported()) {
            AuroraClient.LOGGER.info("Memory export audio unavailable (loopback or hooks missing); exporting video only");
            MemoryNotices.record("Game audio export isn't available; exporting video only");
            return null;
        }
        loopbackRequested = true;
        try {
            mc.getSoundManager().reload();
        } catch (RuntimeException e) {
            loopbackRequested = false;
            AuroraClient.LOGGER.warn("Memory could not reload the sound engine for loopback export", e);
            MemoryNotices.record("Game audio export isn't available; exporting video only");
            return null;
        }
        if (loopbackDevice == 0L || soundExecutor == null) {
            loopbackRequested = false;
            try {
                mc.getSoundManager().reload();
            } catch (RuntimeException ignored) { }
            AuroraClient.LOGGER.warn("Memory loopback audio device did not initialize; exporting video only");
            MemoryNotices.record("Game audio export isn't available; exporting video only");
            return null;
        }
        return new MemoryExportAudio(new MemoryExportAudioPlan(fps), format, output);
    }

    /** Clears catch-up sounds played while seeking to the in point right before frame 0 begins. */
    static void prepareToRecord(MemoryExportAudio audio, Minecraft mc) {
        if (audio == null || mc == null) return;
        mc.getSoundManager().stop();
    }

    /** Opens the WAV output file on {@code MemoryExport}'s writer thread. */
    static void openWriter(MemoryExportAudio audio) throws IOException {
        if (audio == null) return;
        audio.writer = new MemoryWavWriter(audio.wavPath);
    }

    /**
     * Renders exactly one video frame's worth of audio samples on the sound
     * engine's executor thread and queues them to {@code writerExecutor}.
     */
    static void captureFrame(MemoryExportAudio audio, Executor writerExecutor) {
        if (audio == null || audio.failed) return;
        int sampleFrames = audio.plan.nextFrameSamples();
        int shortCount = sampleFrames * MemoryExportAudioPlan.CHANNELS;
        int byteCount = sampleFrames * MemoryExportAudioPlan.BYTES_PER_SAMPLE_FRAME;
        byte[] pcm = audio.borrowPcm(byteCount);

        long dev = loopbackDevice;
        Executor exec = soundExecutor;
        if (dev == 0L || exec == null) {
            Arrays.fill(pcm, 0, byteCount, (byte) 0);
        } else {
            CompletableFuture<Void> done = new CompletableFuture<>();
            exec.execute(() -> {
                try {
                    synchronized (DEVICE_LOCK) {
                        long active = loopbackDevice;
                        if (active != 0L) {
                            short[] scratch = audio.shortScratch(shortCount);
                            SOFTLoopback.alcRenderSamplesSOFT(active, scratch, sampleFrames);
                            MemoryWavWriter.packShortSamplesLittleEndian(scratch, shortCount, pcm);
                        } else {
                            Arrays.fill(pcm, 0, byteCount, (byte) 0);
                        }
                    }
                    done.complete(null);
                } catch (Throwable t) {
                    done.completeExceptionally(t);
                }
            });
            try {
                done.get(RENDER_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                Arrays.fill(pcm, 0, byteCount, (byte) 0);
            } catch (Exception e) {
                AuroraClient.LOGGER.warn("Memory audio loopback render failed for a frame", e);
                Arrays.fill(pcm, 0, byteCount, (byte) 0);
            }
        }
        writerExecutor.execute(() -> audio.writeChunk(pcm, byteCount));
    }

    /**
     * Restores Minecraft's real audio device. Idempotent and safe to call on
     * finish, cancel, failure, leaving the clip and shutdown.
     */
    static void restoreDevice(MemoryExportAudio audio, Minecraft mc) {
        if (audio == null || !audio.restored.compareAndSet(false, true)) return;
        loopbackRequested = false;
        if (mc == null) return;
        if (mc.isSameThread()) {
            reloadRealDevice(mc);
        } else {
            mc.execute(() -> reloadRealDevice(mc));
        }
    }

    private static void reloadRealDevice(Minecraft mc) {
        try {
            if (mc.getSoundManager() != null) {
                mc.getSoundManager().reload();
            }
        } catch (RuntimeException e) {
            AuroraClient.LOGGER.warn("Memory could not restore the real audio device after export", e);
        }
    }

    /**
     * Finalizes the WAV file on the writer thread and, for MP4/WebM exports,
     * runs the stream-copy FFmpeg mux pass and replaces {@code output} atomically.
     */
    static void finishAndMux(MemoryExportAudio audio, Path ffmpeg, MemoryExportPlan.Format format,
                             Path output, MemoryExportProcess encoderProcess, Consumer<String> onFail) {
        if (audio == null) return;
        try {
            audio.closeWriter();
        } catch (IOException e) {
            AuroraClient.LOGGER.warn("Memory could not finalize export audio {}", audio.wavPath, e);
            onFail.accept("Couldn't write the export audio");
        }
        audio.pcmPool.clear();
        if (audio.writeFailure != null) {
            onFail.accept(audio.writeFailure);
            deleteQuietly(audio.wavPath);
            return;
        }
        if (format == MemoryExportPlan.Format.PNG) {
            return;
        }
        Path muxTemp = MemoryExportAudioPlan.muxTempPath(output, format);
        Path muxLog = null;
        Process proc = null;
        try {
            muxLog = Files.createTempFile("aurora-ffmpeg-mux", ".log");
            List<String> cmd = MemoryExportAudioPlan.muxCommand(
                    ffmpeg.toString(), output, audio.wavPath, format, muxTemp);
            encoderProcess.reserve(Files.size(output) + Files.size(audio.wavPath), muxTemp);
            proc = encoderProcess.start(new ProcessBuilder(cmd)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(muxLog.toFile()));
            if (!proc.waitFor(5, TimeUnit.MINUTES)) {
                proc.destroyForcibly();
                onFail.accept("FFmpeg took too long to add audio");
                deleteQuietly(muxTemp);
                return;
            }
            if (proc.exitValue() != 0) {
                AuroraClient.LOGGER.warn("FFmpeg mux exited with {} for {}: {}",
                        proc.exitValue(), output, readLogTail(muxLog));
                onFail.accept("FFmpeg couldn't add audio to the video");
                deleteQuietly(muxTemp);
                return;
            }
            try {
                Files.move(muxTemp, output, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(muxTemp, output, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (proc != null) proc.destroyForcibly();
            onFail.accept("Export interrupted");
            deleteQuietly(muxTemp);
        } catch (IOException | RuntimeException e) {
            AuroraClient.LOGGER.warn("Memory could not mux export audio into {}", output, e);
            onFail.accept("FFmpeg couldn't add audio to the video");
            deleteQuietly(muxTemp);
        } finally {
            deleteQuietly(audio.wavPath);
            deleteQuietly(muxLog);
        }
    }

    /** Closes and removes any partial WAV and temporary mux output on cancel or failure. */
    static void discard(MemoryExportAudio audio) {
        if (audio == null) return;
        audio.failed = true;
        try {
            audio.closeWriter();
        } catch (IOException ignored) { }
        audio.pcmPool.clear();
        deleteQuietly(audio.wavPath);
        if (audio.format.needsFfmpeg()) {
            deleteQuietly(MemoryExportAudioPlan.muxTempPath(audio.output, audio.format));
        }
    }

    // ---- Internal helpers ----

    private void writeChunk(byte[] pcm, int length) {
        try {
            if (failed || writer == null) return;
            writer.writePcm(pcm, 0, length);
        } catch (IOException | RuntimeException e) {
            if (!failed) {
                failed = true;
                writeFailure = "Couldn't write the export audio";
                AuroraClient.LOGGER.warn("Memory could not write export audio chunk", e);
            }
        } finally {
            returnPcm(pcm);
        }
    }

    private byte[] borrowPcm(int byteCount) {
        byte[] buf = pcmPool.poll();
        return buf != null && buf.length >= byteCount ? buf : new byte[byteCount];
    }

    private void returnPcm(byte[] buf) {
        if (!failed && buf != null && pcmPool.size() < 16) {
            pcmPool.offer(buf);
        }
    }

    private short[] shortScratch(int shortCount) {
        if (renderScratch.length < shortCount) {
            renderScratch = new short[shortCount];
        }
        return renderScratch;
    }

    private void closeWriter() throws IOException {
        MemoryWavWriter w = writer;
        writer = null;
        if (w != null) {
            w.close();
        }
    }

    private static String readLogTail(Path log) {
        if (log == null) return "";
        try {
            String text = Files.readString(log).strip();
            return text.length() > 600 ? text.substring(text.length() - 600) : text;
        } catch (IOException e) {
            return "";
        }
    }

    private static void deleteQuietly(Path path) {
        if (path == null) return;
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) { }
    }
}
