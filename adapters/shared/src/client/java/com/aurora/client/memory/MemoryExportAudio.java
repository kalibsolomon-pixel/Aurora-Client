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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * The sound of Memory exports (ADR 0012): the game's own, captured
 * deterministically, and the clip's recorded microphone and voice chat.
 *
 * <p>While an export with audio runs, Minecraft's OpenAL {@code Library} is
 * reloaded onto an OpenAL Soft {@code ALC_SOFT_loopback} device (48 kHz,
 * 16-bit signed stereo). Each captured video frame renders exactly
 * {@code sampleRate / fps} audio sample frames (carrying any remainder) on
 * {@code SoundEngine}'s own executor thread, after all queued channel plays,
 * stream updates and listener moves for that frame have executed. Samples
 * stream to WAV files on {@code MemoryExport}'s single writer thread; videos
 * then run a quick stream-copy FFmpeg mux pass and replace the output
 * atomically, while PNG-frame exports keep the WAVs beside the frames.
 *
 * <p>The real audio device is always restored on finish, cancel, failure,
 * leaving the clip and shutdown. If loopback capture or its hooks are
 * unavailable, exports go on without the game's sound and say so.
 */
public final class MemoryExportAudio {
    private static final Object DEVICE_LOCK = new Object();
    private static final long RENDER_TIMEOUT_MS = 2_000;
    private static final long BUFFER_LOAD_TIMEOUT_MS = 5_000;

    private static volatile boolean loopbackRequested;
    private static volatile long loopbackDevice;
    private static volatile Executor soundExecutor;
    private static volatile int deviceGeneration;

    /** One WAV being written. The writer thread owns {@code writer}. */
    private static final class Sink {
        final String title;
        final Path wav;
        MemoryWavWriter writer;

        Sink(String title, Path wav) {
            this.title = title;
            this.wav = wav;
        }
    }

    private final MemoryExportAudioPlan plan;
    private final MemoryExportSettings settings;
    private final MemoryExportPlan.Format format;
    private final Path output;
    /** Whether the game's own sound is captured; speech alone needs no loopback device. */
    private final boolean loopback;
    private final MemoryVoiceTracks speech;
    private final MemoryVoiceTracks.Clock clock = new MemoryVoiceTracks.Clock();
    private final float microphoneVolume, voiceVolume;
    /** The mix first, then each part on its own where separate tracks are wanted (else null). */
    private final List<Sink> sinks = new ArrayList<>();
    private final Sink mix, game, microphone, voice;
    private final AtomicBoolean restored;
    private final ConcurrentLinkedQueue<byte[]> pcmPool = new ConcurrentLinkedQueue<>();
    private short[] renderScratch = new short[0];
    private float[] speechScratch = new float[0];
    private short[] laneScratch = new short[0];
    private volatile boolean failed;
    private volatile String writeFailure;

    private MemoryExportAudio(MemoryExportSettings settings, MemoryViewer.Session s, Path output, boolean loopback) {
        this.plan = new MemoryExportAudioPlan(settings.captureFps());
        this.settings = settings;
        this.format = settings.format();
        this.output = output;
        this.loopback = loopback;
        this.speech = s.voice;
        this.microphoneVolume = s.edits.microphoneVolume / 100f;
        this.voiceVolume = s.edits.voiceVolume / 100f;
        this.restored = new AtomicBoolean(!loopback);
        mix = sink("Mix", MemoryExportAudioPlan.wavPath(output, format));
        boolean split = settings.separateTracks();
        game = split && loopback ? sink("Game", MemoryExportAudioPlan.trackPath(output, format, "game")) : null;
        microphone = split && speaks(settings, s, MemoryVoice.Source.MICROPHONE)
                ? sink("Microphone", MemoryExportAudioPlan.trackPath(output, format, "microphone")) : null;
        voice = split && speaks(settings, s, MemoryVoice.Source.VOICE_CHAT)
                ? sink("Voice Chat", MemoryExportAudioPlan.trackPath(output, format, "voice-chat")) : null;
    }

    private Sink sink(String title, Path wav) {
        Sink sink = new Sink(title, wav);
        sinks.add(sink);
        return sink;
    }

    private static boolean speaks(MemoryExportSettings settings, MemoryViewer.Session s, MemoryVoice.Source source) {
        return (source == MemoryVoice.Source.MICROPHONE ? settings.microphone() : settings.voiceChat()) && s.voice.has(source);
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
            deviceGeneration++;
        }
    }

    /** The sound engine's thread, where every OpenAL call belongs, or null before it has loaded. */
    static Executor soundExecutor() { return soundExecutor; }

    /** Counts the sound engine's devices: sources made on an earlier one are gone. */
    static int deviceGeneration() { return deviceGeneration; }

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
     * Starts the sound of an export: the game's own through a loopback device,
     * and the clip's recorded speech. Returns {@code null} when the settings or
     * the clip leave nothing to hear. A reel's shots always get a track, silent
     * if need be, so they can be joined.
     */
    static MemoryExportAudio start(Minecraft mc, MemoryExportSettings settings, MemoryViewer.Session s,
                                   Path output, MemoryProjectMovie movie) {
        boolean wanted = settings.gameAudio();
        if (retained != null && wanted && movie == reel && loopbackRequested && loopbackDevice != 0L
                && soundExecutor != null && retained.restored.compareAndSet(false, true)) {
            retained = null;
            reel = null;
            generation++;
            return new MemoryExportAudio(settings, s, output, true);
        }
        releaseRetained(mc);
        boolean speech = speaks(settings, s, MemoryVoice.Source.MICROPHONE) || speaks(settings, s, MemoryVoice.Source.VOICE_CHAT);
        boolean loopback = wanted && openLoopback(mc);
        if (wanted && !loopback) MemoryNotices.record(speech ? "Game audio export isn't available; exporting voices only"
                : "Game audio export isn't available; exporting video only");
        return loopback || speech || movie != null && settings.audio() ? new MemoryExportAudio(settings, s, output, loopback) : null;
    }

    private static boolean openLoopback(Minecraft mc) {
        if (MixinHealth.failed("memory.MemoryExportAudioLibraryMixin")
                || MixinHealth.failed("memory.MemoryExportAudioEngineMixin")
                || !isLoopbackSupported()) {
            AuroraClient.LOGGER.info("Memory export audio unavailable (loopback or hooks missing)");
            return false;
        }
        loopbackRequested = true;
        try {
            mc.getSoundManager().reload();
        } catch (RuntimeException e) {
            loopbackRequested = false;
            AuroraClient.LOGGER.warn("Memory could not reload the sound engine for loopback export", e);
            return false;
        }
        if (loopbackDevice != 0L && soundExecutor != null) return true;
        loopbackRequested = false;
        try {
            mc.getSoundManager().reload();
        } catch (RuntimeException ignored) { }
        AuroraClient.LOGGER.warn("Memory loopback audio device did not initialize");
        return false;
    }

    /** Clears catch-up sounds played while seeking to the in point right before frame 0 begins. */
    static void prepareToRecord(MemoryExportAudio audio, Minecraft mc) {
        if (audio == null || !audio.loopback || mc == null) return;
        mc.getSoundManager().stop();
    }

    /** Opens the WAV output files on {@code MemoryExport}'s writer thread. */
    static void openWriter(MemoryExportAudio audio) throws IOException {
        if (audio == null) return;
        for (Sink sink : audio.sinks) sink.writer = new MemoryWavWriter(sink.wav);
    }

    /**
     * Renders exactly one captured frame's worth of samples: the game's on the
     * sound engine's own thread, then the clip's speech at {@code pictureMs},
     * and queues them to {@code writerExecutor}.
     */
    static void captureFrame(MemoryExportAudio audio, Executor writerExecutor, double pictureMs, double speed) {
        if (audio == null || audio.failed) return;
        int frames = audio.plan.nextFrameSamples();
        int samples = frames * MemoryExportAudioPlan.CHANNELS;
        short[] pcm = audio.renderGame(frames, samples);
        int volume = audio.settings.gameVolume();
        if (audio.loopback && volume != 100)
            for (int i = 0; i < samples; i++) pcm[i] = (short) Math.clamp(pcm[i] * (long) volume / 100, Short.MIN_VALUE, Short.MAX_VALUE);
        if (audio.game != null) audio.queue(audio.game, pcm, samples, writerExecutor);

        double from = audio.clock.advance(pictureMs, frames * 1000.0 / MemoryExportAudioPlan.SAMPLE_RATE, speed);
        boolean intelligible = speed >= MemoryVoiceTracks.MIN_SPEED && speed <= MemoryVoiceTracks.MAX_SPEED;
        audio.speak(MemoryVoice.Source.MICROPHONE, audio.settings.microphone() && intelligible, audio.microphone,
                audio.microphoneVolume, from, frames, pcm, writerExecutor);
        audio.speak(MemoryVoice.Source.VOICE_CHAT, audio.settings.voiceChat() && intelligible, audio.voice,
                audio.voiceVolume, from, frames, pcm, writerExecutor);
        audio.queue(audio.mix, pcm, samples, writerExecutor);
    }

    /** The game's own sound for {@code frames} sample frames, or silence. */
    private short[] renderGame(int frames, int samples) {
        if (renderScratch.length < samples) renderScratch = new short[samples];
        short[] pcm = renderScratch;
        Executor exec = soundExecutor;
        if (!loopback || loopbackDevice == 0L || exec == null) {
            Arrays.fill(pcm, 0, samples, (short) 0);
            return pcm;
        }
        CompletableFuture<Void> done = new CompletableFuture<>();
        exec.execute(() -> {
            try {
                synchronized (DEVICE_LOCK) {
                    long active = loopbackDevice;
                    if (active != 0L) SOFTLoopback.alcRenderSamplesSOFT(active, pcm, frames);
                    else Arrays.fill(pcm, 0, samples, (short) 0);
                }
                done.complete(null);
            } catch (Throwable t) {
                done.completeExceptionally(t);
            }
        });
        try {
            done.get(RENDER_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            return pcm;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            AuroraClient.LOGGER.warn("Memory audio loopback render failed for a frame", e);
        }
        // The sound thread may still write to the old buffer, so leave it behind.
        renderScratch = new short[samples];
        return renderScratch;
    }

    /** Adds one kind of speech to {@code pcm}, and writes it to its own track where it has one. */
    private void speak(MemoryVoice.Source source, boolean audible, Sink own, float volume, double from, int frames,
                       short[] pcm, Executor writerExecutor) {
        int samples = frames * MemoryExportAudioPlan.CHANNELS;
        boolean heard = audible && speech.has(source);
        if (!heard && own == null) return;
        if (speechScratch.length < samples) {
            speechScratch = new float[samples];
            laneScratch = new short[samples];
        }
        Arrays.fill(speechScratch, 0, samples, 0);
        if (heard) speech.mix(source, from, clock.end(), volume, speechScratch, frames);
        if (own != null) {
            Arrays.fill(laneScratch, 0, samples, (short) 0);
            MemoryVoiceTracks.addTo(laneScratch, speechScratch, samples);
            queue(own, laneScratch, samples, writerExecutor);
        }
        if (heard) MemoryVoiceTracks.addTo(pcm, speechScratch, samples);
    }

    /** Hands a copy of {@code samples} samples to the writer thread. */
    private void queue(Sink sink, short[] samples, int count, Executor writerExecutor) {
        byte[] pcm = borrowPcm(count * 2);
        MemoryWavWriter.packShortSamplesLittleEndian(samples, count, pcm);
        writerExecutor.execute(() -> writeChunk(sink, pcm, count * 2));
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
     * Finalizes the WAV files on the writer thread and, for videos, runs the
     * stream-copy FFmpeg mux pass and replaces {@code output} atomically.
     */
    static void finishAndMux(MemoryExportAudio audio, Path ffmpeg, Path output,
                             MemoryExportProcess encoderProcess, Consumer<String> onFail) {
        if (audio == null) return;
        try {
            audio.closeWriter();
        } catch (IOException e) {
            AuroraClient.LOGGER.warn("Memory could not finalize export audio {}", audio.mix.wav, e);
            onFail.accept("Couldn't write the export audio");
        }
        audio.pcmPool.clear();
        if (audio.writeFailure != null) {
            onFail.accept(audio.writeFailure);
            audio.deleteWavs();
            return;
        }
        MemoryExportPlan.Format format = audio.format;
        if (format == MemoryExportPlan.Format.PNG) {
            return;
        }
        Path muxTemp = MemoryExportAudioPlan.muxTempPath(output, format);
        Path muxLog = null;
        Process proc = null;
        try {
            muxLog = Files.createTempFile("aurora-ffmpeg-mux", ".log");
            List<String> cmd = MemoryExportAudioPlan.muxCommand(
                    ffmpeg.toString(), output, audio.sinks.stream().map(sink -> new MemoryExportAudioPlan.Track(sink.wav, sink.title)).toList(),
                    format, audio.settings.audioCodec(), audio.settings.audioKbps(), muxTemp);
            long bytes = Files.size(output);
            for (Sink sink : audio.sinks) bytes += Files.size(sink.wav);
            encoderProcess.reserve(bytes, muxTemp);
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
            audio.deleteWavs();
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
        audio.deleteWavs();
        if (audio.format.needsFfmpeg()) {
            deleteQuietly(MemoryExportAudioPlan.muxTempPath(audio.output, audio.format));
        }
    }

    // ---- Internal helpers ----

    private void deleteWavs() {
        for (Sink sink : sinks) deleteQuietly(sink.wav);
    }

    private void writeChunk(Sink sink, byte[] pcm, int length) {
        try {
            if (failed || sink.writer == null) return;
            sink.writer.writePcm(pcm, 0, length);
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
        if (!failed && buf != null && pcmPool.size() < 16 * sinks.size()) {
            pcmPool.offer(buf);
        }
    }

    private void closeWriter() throws IOException {
        IOException failure = null;
        for (Sink sink : sinks) {
            MemoryWavWriter writer = sink.writer;
            sink.writer = null;
            if (writer == null) continue;
            try { writer.close(); }
            catch (IOException e) { if (failure == null) failure = e; }
        }
        if (failure != null) throw failure;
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
