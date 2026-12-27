package com.aurora.client.memory;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * One playback interval, from open or seek to EOF or cancellation. Two reusable RGBA
 * buffers keep only the latest picture. Audio has an independent pipe so an absent
 * track or unavailable output device cannot stall the video decoder.
 */
public final class MemoryVideo implements AutoCloseable {
    public static final int WIDTH = 960, HEIGHT = 540, FPS = 30;
    private static final int FRAME_BYTES = WIDTH * HEIGHT * 4;
    private static final Pattern DURATION = Pattern.compile("^\\s*Duration: (\\d+):(\\d+):(\\d+)\\.(\\d{2})");
    private final Path executable, file;
    private final long offset;
    private final MemoryExportProcess video = new MemoryExportProcess(), audio = new MemoryExportProcess();
    private final CountDownLatch audioReady = new CountDownLatch(1), start = new CountDownLatch(1);
    private volatile boolean closed, ended, failed, paused, muted, hasAudio;
    private volatile long durationMs, positionMs;
    private byte[] latest;
    private boolean fresh;
    private long origin, pausedAt;

    public MemoryVideo(Path executable, Path file, long offset, boolean paused, boolean muted) {
        this.executable = executable;
        this.file = file;
        this.offset = positionMs = offset;
        this.paused = paused;
        this.muted = muted;
        Thread.ofPlatform().daemon().name("Aurora-Memory-Video").start(this::decode);
        Thread.ofPlatform().daemon().name("Aurora-Memory-Sound").start(this::sound);
    }

    public boolean ended() { return ended; }
    public boolean failed() { return failed; }
    public boolean paused() { return paused; }
    public boolean muted() { return muted; }
    public boolean hasAudio() { return hasAudio; }
    public void mute(boolean value) { muted = value; }
    public long durationMs() { return durationMs; }
    public long positionMs() { return positionMs; }

    public synchronized void togglePause() {
        long now = System.nanoTime();
        if (paused) origin += now - pausedAt;
        else pausedAt = now;
        paused = !paused;
        notifyAll();
    }

    /** Called by the render thread. Never wait for a frame or do I/O here. */
    public synchronized boolean copyFrame(ByteBuffer pixels) {
        if (!fresh) return false;
        pixels.clear().put(latest);
        fresh = false;
        return true;
    }

    private synchronized byte[] present(byte[] frame, long index) throws InterruptedException {
        if (index == 0) {
            origin = pausedAt = System.nanoTime();
            start.countDown();
        } else {
            while (!closed) {
                if (paused) { wait(); continue; }
                long remaining = origin + index * 1_000_000_000L / FPS - System.nanoTime();
                if (remaining <= 0) break;
                TimeUnit.NANOSECONDS.timedWait(this, remaining);
            }
        }
        byte[] spare = latest;
        latest = frame;
        fresh = true;
        positionMs = offset + index * 1000 / FPS;
        return spare;
    }

    private void decode() {
        long frames = 0;
        try {
            Process child = video.start(MemoryVideos.decoder(executable, file, offset, false));
            Thread.ofPlatform().daemon().name("Aurora-Memory-VideoInfo").start(() -> metadata(child));
            try (var input = child.getInputStream()) {
                byte[] frame = new byte[FRAME_BYTES];
                while (!closed && input.readNBytes(frame, 0, frame.length) == frame.length) {
                    if (frames == 0) audioReady.await(500, TimeUnit.MILLISECONDS);
                    frame = present(frame, frames++);
                    if (frame == null) frame = new byte[FRAME_BYTES];
                }
            }
            if (!closed) failed = frames == 0 || child.waitFor() != 0;
        } catch (IOException | InterruptedException | RuntimeException error) {
            failed = !closed;
        } finally {
            synchronized (this) {
                ended = true;
                notifyAll();
            }
            start.countDown();
            video.stop();
            audio.stop();
        }
    }

    private void metadata(Process child) {
        try (var reader = child.errorReader()) {
            for (String line; (line = reader.readLine()) != null;) {
                if (durationMs == 0) durationMs = parseDuration(line);
            }
        } catch (IOException ignored) {
            // Some containers have no duration. Relative seeks still work.
        }
    }

    static long parseDuration(String line) {
        var match = DURATION.matcher(line);
        if (!match.find()) return 0;
        try {
            long hours = Integer.parseInt(match.group(1));
            return hours * 3_600_000 + Integer.parseInt(match.group(2)) * 60_000L
                    + Integer.parseInt(match.group(3)) * 1000L + Integer.parseInt(match.group(4)) * 10L;
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }

    private void sound() {
        var format = new AudioFormat(48000, 16, 2, true, false);
        byte[] pcm = new byte[1920]; // ten milliseconds of stereo
        byte[] silence = new byte[pcm.length];
        try {
            var command = MemoryVideos.decoder(executable, file, offset, true);
            var child = audio.start(command.redirectError(ProcessBuilder.Redirect.DISCARD));
            try (var input = child.getInputStream()) {
                int count = input.readNBytes(pcm, 0, pcm.length);
                if (count == 0 || closed) return;
                try (var line = AudioSystem.getSourceDataLine(format)) {
                    line.open(format, pcm.length * 6);
                    hasAudio = true;
                    audioReady.countDown();
                    start.await();
                    line.start();
                    while (!closed && !ended && count > 0) {
                        if (paused) {
                            line.stop();
                            synchronized (this) {
                                while (paused && !closed && !ended) wait();
                            }
                            line.start();
                        }
                        if (closed || ended) break;
                        line.write(muted ? silence : pcm, 0, count);
                        count = input.readNBytes(pcm, 0, pcm.length);
                    }
                    if (!closed) line.drain();
                }
            }
        } catch (IOException | LineUnavailableException | InterruptedException | RuntimeException unavailable) {
            hasAudio = false;
        } finally {
            audioReady.countDown();
            audio.stop();
        }
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        start.countDown();
        audioReady.countDown();
        notifyAll();
        // Process destruction can close a pipe concurrently with a blocking read.
        Thread.startVirtualThread(() -> { video.stop(); audio.stop(); });
    }
}
