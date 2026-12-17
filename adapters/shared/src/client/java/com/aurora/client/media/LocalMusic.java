package com.aurora.client.media;

import com.aurora.client.adapter.NativeUi;
import org.lwjgl.stb.STBVorbisInfo;

import static org.lwjgl.stb.STBVorbis.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

import javax.sound.sampled.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;

/** A single worker owns the playlist, decoder and bounded output queue. No track data is saved. */
final class LocalMusic implements Runnable {
    private record Command(MediaAction action, double seek) {}
    private final LinkedBlockingQueue<Command> commands = new LinkedBlockingQueue<>(32);
    private final Thread worker = Thread.ofPlatform().daemon().name("Aurora local music").unstarted(this);
    volatile MediaTrackState state = MediaTrackState.EMPTY;
    volatile String message = "Press Play to load the music folder";
    volatile AudioSpectrum spectrum;
    volatile int volume;
    volatile boolean visualize;
    private List<Path> tracks = List.of();
    private int index;
    private AudioInputStream input;
    private long vorbis;
    private short[] samples;
    private volatile boolean stopping;
    private SourceDataLine line;
    private long frames, origin, lineStart;
    private int rate, channels;
    private String title, artist;
    private boolean playing;
    private final byte[] block = new byte[4096];

    static Path directory() { return FabricLoader.getInstance().getGameDir().resolve("music"); }

    static void openFolder() {
        Thread.startVirtualThread(() -> {
            try {
                Path folder = Files.createDirectories(directory());
                Minecraft.getInstance().execute(() -> NativeUi.openPath(folder));
            } catch (IOException e) {
                com.aurora.client.AuroraClient.LOGGER.warn("Could not create the music folder", e);
            }
        });
    }

    void start() { worker.start(); }
    void stop() { stopping = true; worker.interrupt(); }
    void dispatch(MediaAction action) { commands.offer(new Command(action, -1)); }
    void seek(double fraction) { commands.offer(new Command(null, Math.clamp(fraction, 0, 1))); }

    @Override public void run() {
        try {
            while (!stopping && !Thread.currentThread().isInterrupted()) {
                try {
                    Command cmd = playing ? commands.poll() : commands.take();
                    if (cmd != null) handle(cmd);
                    else pump();
                } catch (IOException | UnsupportedAudioFileException | LineUnavailableException | RuntimeException ex) {
                    close();
                    state = MediaTrackState.EMPTY;
                    message = ex instanceof LineUnavailableException ? "Audio output unavailable"
                            : "Cannot play this file. Try Next Track.";
                }
            }
        } catch (InterruptedException finished) {
            Thread.currentThread().interrupt();
        } finally {
            close();
        }
    }

    private void handle(Command cmd) throws IOException, UnsupportedAudioFileException, LineUnavailableException {
        if (cmd.action == null) {
            if (line == null) return;
            boolean resume = playing;
            open(cmd.seek, resume);
        } else if (cmd.action == MediaAction.PLAY_PAUSE && line != null) {
            if (playing) line.stop(); else line.start();
            playing = !playing;
            snapshot();
        } else {
            if (line == null) {
                try (var list = Files.list(Files.createDirectories(directory()))) {
                    tracks = list.filter(p -> Files.isRegularFile(p, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                            .filter(LocalMusic::supported).sorted(Comparator.comparing(p -> p.getFileName().toString(),
                                    String.CASE_INSENSITIVE_ORDER)).toList();
                }
                if (tracks.isEmpty()) {
                    message = "Add OGG, WAV or AIFF to the music folder";
                    return;
                }
                if (cmd.action == MediaAction.PLAY_PAUSE) index = 0;
            }
            if (cmd.action == MediaAction.NEXT) index++;
            if (cmd.action == MediaAction.PREVIOUS) index--;
            index = Math.floorMod(index, tracks.size());
            open(0, true);
        }
    }

    static boolean supported(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".ogg") || name.endsWith(".wav") || name.endsWith(".aif") || name.endsWith(".aiff");
    }

    private void open(double fraction, boolean play) throws IOException, UnsupportedAudioFileException, LineUnavailableException {
        close();
        Path path = tracks.get(index);
        String name = path.getFileName().toString();
        name = name.substring(0, name.lastIndexOf('.'));
        int split = name.indexOf(" - ");
        title = split < 0 ? name : name.substring(split + 3);
        artist = split < 0 ? "Local music" : name.substring(0, split);
        if (path.toString().toLowerCase(Locale.ROOT).endsWith(".ogg")) {
            vorbis = stb_vorbis_open_filename(path.toString(), new int[1], null);
            if (vorbis == 0) throw new UnsupportedAudioFileException();
            try (var info = STBVorbisInfo.malloc()) {
                stb_vorbis_get_info(vorbis, info);
                channels = info.channels();
                rate = info.sample_rate();
                frames = stb_vorbis_stream_length_in_samples(vorbis);
            }
        } else {
            input = AudioSystem.getAudioInputStream(path.toFile());
            AudioFormat src = input.getFormat();
            channels = src.getChannels();
            rate = Math.round(src.getSampleRate());
            frames = input.getFrameLength();
        }
        if (rate < 8000 || rate > 192000 || channels < 1 || channels > 2 || frames <= 0)
            throw new UnsupportedAudioFileException();
        AudioFormat pcm = new AudioFormat(rate, 16, channels, true, false);
        origin = Math.min(frames - 1, Math.round(fraction * frames));
        if (vorbis != 0) {
            samples = new short[1024 * channels];
            if (origin != 0 && !stb_vorbis_seek(vorbis, (int) origin)) throw new IOException("Seek failed");
        } else {
            input = AudioSystem.getAudioInputStream(pcm, input);
            input.skipNBytes(origin * pcm.getFrameSize());
        }
        line = AudioSystem.getSourceDataLine(pcm);
        line.open(pcm, Math.max(2048, rate / 16) * pcm.getFrameSize());
        lineStart = line.getLongFramePosition();
        spectrum = new AudioSpectrum(rate);
        playing = play;
        if (play) line.start();
        snapshot();
    }

    private void snapshot() {
        long pos = origin + line.getLongFramePosition() - lineStart;
        state = new MediaTrackState(true, playing, title, artist, "", pos * 1000 / rate,
                frames * 1000 / rate, System.currentTimeMillis());
    }

    private void pump() throws IOException, UnsupportedAudioFileException, LineUnavailableException {
        int n;
        if (vorbis != 0) {
            int count = stb_vorbis_get_samples_short_interleaved(vorbis, channels, samples) * channels;
            for (int i = 0; i < count; i++) {
                block[2 * i] = (byte) samples[i];
                block[2 * i + 1] = (byte) (samples[i] >> 8);
            }
            n = count == 0 ? -1 : count * 2;
        } else n = input.read(block, 0, 1024 * channels * 2);
        if (n < 0) {
            line.drain();
            close();
            if (++index < tracks.size()) open(0, true);
            else {
                state = MediaTrackState.EMPTY;
                message = "Playlist finished. Press Play to restart.";
            }
            return;
        }
        double gain = Math.clamp(volume, 0, 100) / 100.0;
        boolean analyze = visualize;
        for (int i = 0; i < n;) {
            int sum = 0;
            for (int channel = 0; channel < channels; channel++, i += 2) {
                int value = (int) (((block[i] & 255) | (block[i + 1] << 8)) * gain);
                sum += value;
                block[i] = (byte) value;
                block[i + 1] = (byte) (value >> 8);
            }
            if (analyze) spectrum.sample(sum / (32768.0 * channels));
        }
        line.write(block, 0, n);
        snapshot();
    }

    private void close() {
        playing = false;
        if (line != null) {
            line.stop();
            line.flush();
            line.close();
            line = null;
        }
        if (vorbis != 0) {
            stb_vorbis_close(vorbis);
            vorbis = 0;
        }
        if (input != null) {
            try { input.close(); } catch (IOException ignored) {}
            input = null;
        }
        spectrum = null;
    }
}
