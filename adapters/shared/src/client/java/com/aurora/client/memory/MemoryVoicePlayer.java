package com.aurora.client.memory;

import com.aurora.client.AuroraClient;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;
import org.lwjgl.openal.AL10;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * Plays a clip's recorded speech while it is watched (ADR 0012), in step with
 * the picture at any speed between half and double. The client thread mixes a
 * little ahead; the game's sound thread feeds it to one OpenAL source.
 * Exports mix the same speech themselves, so this stays silent for them.
 */
final class MemoryVoicePlayer {
    private static final int CHUNK_FRAMES = MemoryVoice.FRAME;
    private static final double CHUNK_MS = 1000.0 * CHUNK_FRAMES / MemoryVoice.SAMPLE_RATE;
    /** Enough to ride out a slow frame, little enough that volume changes are heard at once. */
    private static final int AHEAD = 9;
    /** The picture moves in ticks, so the sound may run this far from it before it is put back. */
    private static final double SLACK_MS = 150;

    private static Stream stream;
    private static MemoryViewer.Session owner;
    /** The device that would not play, so it is not asked again every tick. */
    private static int broken = -1;
    private static final MemoryVoiceTracks.Clock CLOCK = new MemoryVoiceTracks.Clock(SLACK_MS);
    private static final float[] MIX = new float[2 * CHUNK_FRAMES];

    private MemoryVoicePlayer() {}

    static void tick(Minecraft mc) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (stream == null && (s == null || s.voice.isEmpty() || broken == MemoryExportAudio.deviceGeneration())) return;
        if (stream != null && stream.failed) broken = stream.generation;
        Executor sound = MemoryExportAudio.soundExecutor();
        double speed = s == null ? 1 : s.playback.speed();
        boolean play = s != null && sound != null && !s.voice.isEmpty() && !s.loading && s.cameraPlaced && !s.playback.paused()
                && !MemoryExport.busy() && !s.queue.running()
                && speed >= MemoryVoiceTracks.MIN_SPEED && speed <= MemoryVoiceTracks.MAX_SPEED;
        double picture = play ? s.playback.positionMs() : 0;
        if (stream != null && (!play || owner != s || stream.dead()
                || Math.abs(picture + stream.queued() * CHUNK_MS * speed - CLOCK.end()) > SLACK_MS * Math.max(1, speed)))
            stop(sound);
        if (!play || broken == MemoryExportAudio.deviceGeneration()) return;
        if (stream == null) {
            stream = new Stream(MemoryExportAudio.deviceGeneration());
            owner = s;
            CLOCK.reset();
        }
        List<short[]> chunks = new ArrayList<>(3);
        for (int i = stream.queued(); i < AHEAD; i++) {
            double from = CLOCK.advance(picture + stream.queued() * CHUNK_MS * speed, CHUNK_MS, speed);
            java.util.Arrays.fill(MIX, 0);
            s.voice.mix(MemoryVoice.Source.MICROPHONE, from, CLOCK.end(), s.edits.microphoneVolume / 100f, MIX, CHUNK_FRAMES);
            s.voice.mix(MemoryVoice.Source.VOICE_CHAT, from, CLOCK.end(), s.edits.voiceVolume / 100f, MIX, CHUNK_FRAMES);
            short[] chunk = new short[MIX.length];
            MemoryVoiceTracks.addTo(chunk, MIX, chunk.length);
            chunks.add(chunk);
            stream.produced++;
        }
        float volume = mc.options.getSoundSourceVolume(SoundSource.MASTER);
        Stream to = stream;
        sound.execute(() -> to.submit(chunks, volume));
    }

    private static void stop(Executor sound) {
        Stream old = stream;
        stream = null;
        owner = null;
        if (sound != null) sound.execute(old::close);
    }

    /** One source, used only on the sound thread but for the counters. */
    private static final class Stream {
        private final int generation;
        private final ArrayDeque<Integer> free = new ArrayDeque<>();
        private int source;
        /** Chunks mixed (client thread) and played (sound thread). */
        int produced;
        private volatile int played;
        private volatile boolean failed;

        Stream(int generation) { this.generation = generation; }

        int queued() { return produced - played; }

        /** The device was replaced, and took the source and its buffers with it. */
        boolean dead() { return failed || generation != MemoryExportAudio.deviceGeneration(); }

        void submit(List<short[]> chunks, float volume) {
            if (dead()) return;
            try {
                if (source == 0) {
                    source = AL10.alGenSources();
                    if (AL10.alGetError() != AL10.AL_NO_ERROR || source == 0) throw new IllegalStateException("no free sound source");
                    AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
                    AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 0);
                }
                retire();
                for (short[] chunk : chunks) {
                    Integer buffer = free.poll();
                    if (buffer == null) buffer = AL10.alGenBuffers();
                    AL10.alBufferData(buffer, AL10.AL_FORMAT_STEREO16, chunk, MemoryVoice.SAMPLE_RATE);
                    AL10.alSourceQueueBuffers(source, buffer);
                }
                AL10.alSourcef(source, AL10.AL_GAIN, volume);
                if (AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE) != AL10.AL_PLAYING) AL10.alSourcePlay(source);
                int error = AL10.alGetError();
                if (error != AL10.AL_NO_ERROR) throw new IllegalStateException("OpenAL error " + error);
            } catch (RuntimeException | LinkageError e) {
                failed = true;
                AuroraClient.LOGGER.warn("Memory could not play a clip's voices", e);
            }
        }

        private void retire() {
            int done = AL10.alGetSourcei(source, AL10.AL_BUFFERS_PROCESSED);
            for (int i = 0; i < done; i++) free.add(AL10.alSourceUnqueueBuffers(source));
            played += done;
        }

        void close() {
            if (source == 0 || generation != MemoryExportAudio.deviceGeneration()) return;
            AL10.alSourceStop(source);
            retire();
            AL10.alDeleteSources(source);
            for (int buffer : free) AL10.alDeleteBuffers(buffer);
            AL10.alGetError();
            source = 0;
        }
    }
}
