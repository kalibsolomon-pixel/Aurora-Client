package com.aurora.client.memory;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class MemoryVoiceTest {
    private static final UUID ALEX = new UUID(1, 2), SAM = new UUID(3, 4);

    private static short[] tone(int count, int from, double hz, int amplitude) {
        short[] pcm = new short[count];
        for (int i = 0; i < count; i++)
            pcm[i] = (short) (amplitude * Math.sin(2 * Math.PI * hz * (from + i) / MemoryVoice.SAMPLE_RATE));
        return pcm;
    }

    /** A clip whose voice records arrive every 20 ms from {@code startMs}, each late by up to {@code jitter}. */
    private static MemoryRecords.Bytes clip(long endMs) {
        var out = new MemoryRecords.Bytes(64);
        out.writeRecord(MemoryRecordKind.KEYFRAME_BEGIN, 0, new byte[0], 0, 0);
        out.writeRecord(MemoryRecordKind.KEYFRAME_END, 0, new byte[0], 0, 0);
        return out;
    }

    private static void speak(MemoryRecords.Bytes out, MemoryVoice.Encoder encoder, long startMs, int frames, int[] late, float gain, float pan) {
        for (int i = 0; i < frames; i++) {
            byte[] record = encoder.encode(tone(MemoryVoice.FRAME, i * MemoryVoice.FRAME, 440, 8000), 0, MemoryVoice.FRAME, gain, pan);
            out.writeRecord(MemoryRecordKind.VOICE, startMs + 20L * (i + 1) + late[i % late.length], record, 0, record.length);
        }
    }

    private static MemoryVoiceTracks tracks(MemoryRecords.Bytes out, long endMs) {
        out.writeRecord(MemoryRecordKind.END, endMs, new byte[0], 0, 0);
        return MemoryVoiceTracks.index(MemoryTimeline.index(out.toByteArray()));
    }

    private static double rms(float[] stereo, int channel, int from, int to) {
        double sum = 0;
        for (int i = from; i < to; i++) sum += stereo[2 * i + channel] * stereo[2 * i + channel];
        return Math.sqrt(sum / (to - from));
    }

    @Test void speechSurvivesTheCodecAndEveryRecordDecodesAlone() {
        var encoder = new MemoryVoice.Encoder(MemoryVoice.Source.VOICE_CHAT, ALEX);
        double error = 0, signal = 0;
        for (int f = 0; f < 10; f++) {
            short[] in = tone(MemoryVoice.FRAME, f * MemoryVoice.FRAME, 440, 12000);
            byte[] record = encoder.encode(in, 0, in.length, 0.5f, -1);
            assertTrue(MemoryVoice.valid(record, 0, record.length));
            assertEquals(ALEX, MemoryVoice.speaker(record, 0));
            assertEquals(0.5f, MemoryVoice.gain(record, 0), 0.01f);
            assertEquals(-1f, MemoryVoice.pan(record, 0), 0.001f);
            assertTrue(record.length < in.length * 2 / 3, "a quarter of the PCM plus a header");
            short[] back = new short[MemoryVoice.MAX_SAMPLES];
            assertEquals(in.length, MemoryVoice.decode(record, 0, back));
            if (f == 0) continue;
            for (int i = 0; i < in.length; i++) {
                error += Math.pow(in[i] - back[i], 2);
                signal += Math.pow(in[i], 2);
            }
        }
        assertTrue(10 * Math.log10(signal / error) > 25, "signal to noise");
    }

    @Test void damagedOrNewerRecordsAreSkipped() {
        byte[] good = new MemoryVoice.Encoder(MemoryVoice.Source.MICROPHONE, null).encode(new short[960], 0, 960, 1, 0);
        for (int at : new int[]{0, 1, 20, 24}) {
            byte[] bad = good.clone();
            bad[at] = 100;
            assertFalse(MemoryVoice.valid(bad, 0, bad.length), "byte " + at);
        }
        assertFalse(MemoryVoice.valid(good, 0, good.length - 1));
        assertFalse(MemoryVoice.valid(good, 0, 3));
        var out = clip(1000);
        out.writeRecord(MemoryRecordKind.VOICE, 100, new byte[]{9, 9}, 0, 2);
        assertTrue(tracks(out, 1000).isEmpty());
    }

    @Test void lateFramesStillPlayWithoutHoles() {
        var out = clip(2000);
        speak(out, new MemoryVoice.Encoder(MemoryVoice.Source.VOICE_CHAT, ALEX), 500, 50, new int[]{0, 13, 41, 7, 60}, 1, 0);
        var tracks = tracks(out, 2000);
        assertEquals(1, tracks.speakers());
        assertFalse(tracks.has(MemoryVoice.Source.MICROPHONE));
        float[] mixed = new float[2 * 48_000];
        tracks.mix(MemoryVoice.Source.VOICE_CHAT, 500, 1500, 1, mixed, 48_000);
        double expected = 8000 / Math.sqrt(2);
        for (int ms = 20; ms < 980; ms += 20)
            assertEquals(expected, rms(mixed, 0, ms * 48, (ms + 20) * 48), expected * 0.06, "at " + ms);
        assertEquals(1, tracks.spans(MemoryVoice.Source.VOICE_CHAT, 0).size());
    }

    @Test void aSilenceKeepsItsPlaceOnTheClock() {
        var out = clip(4000);
        var encoder = new MemoryVoice.Encoder(MemoryVoice.Source.MICROPHONE, null);
        speak(out, encoder, 200, 10, new int[]{0}, 1, 0);
        speak(out, encoder, 3000, 10, new int[]{0}, 1, 0);
        var tracks = tracks(out, 4000);
        var spans = tracks.spans(MemoryVoice.Source.MICROPHONE, 100);
        assertEquals(2, spans.size());
        assertArrayEquals(new long[]{200, 400}, spans.get(0));
        assertArrayEquals(new long[]{3000, 3200}, spans.get(1));
        float[] quiet = new float[2 * 4800];
        tracks.mix(MemoryVoice.Source.MICROPHONE, 1000, 1100, 1, quiet, 4800);
        for (float sample : quiet) assertEquals(0, sample);
    }

    @Test void speakersMixWithTheirOwnLoudnessAndSide() {
        var out = clip(1000);
        speak(out, new MemoryVoice.Encoder(MemoryVoice.Source.VOICE_CHAT, ALEX), 0, 20, new int[]{0}, 1, -1);
        speak(out, new MemoryVoice.Encoder(MemoryVoice.Source.VOICE_CHAT, SAM), 0, 20, new int[]{0}, 0.5f, 1);
        var tracks = tracks(out, 1000);
        assertEquals(2, tracks.speakers());
        float[] mixed = new float[2 * 4800];
        tracks.mix(MemoryVoice.Source.VOICE_CHAT, 100, 200, 1, mixed, 4800);
        double left = rms(mixed, 0, 0, 4800), right = rms(mixed, 1, 0, 4800);
        assertEquals(0.5, right / left, 0.03);
        float[] louder = new float[2 * 4800];
        tracks.mix(MemoryVoice.Source.VOICE_CHAT, 100, 200, 2, louder, 4800);
        assertEquals(2 * left, rms(louder, 0, 0, 4800), left * 0.01);
    }

    @Test void speechWhileTheRecordingWasPausedIsLeftOut() {
        var out = clip(0);
        out.writeRecord(MemoryRecordKind.PACKET, 1000, new byte[]{1}, 0, 1);
        out.writeRecord(MemoryRecordKind.CUT, 5000, new byte[0], 0, 0);
        speak(out, new MemoryVoice.Encoder(MemoryVoice.Source.MICROPHONE, null), 2000, 5, new int[]{0}, 1, 0);
        out.writeRecord(MemoryRecordKind.KEYFRAME_BEGIN, 5000, new byte[0], 0, 0);
        out.writeRecord(MemoryRecordKind.KEYFRAME_END, 5000, new byte[0], 0, 0);
        assertTrue(tracks(out, 6000).isEmpty());
    }

    @Test void mixingInUnevenPiecesMatchesOnePass() {
        var out = clip(1000);
        speak(out, new MemoryVoice.Encoder(MemoryVoice.Source.MICROPHONE, null), 0, 40, new int[]{0}, 1, 0);
        var tracks = tracks(out, 1000);
        float[] whole = new float[2 * 9600];
        tracks.mix(MemoryVoice.Source.MICROPHONE, 100, 300, 1, whole, 9600);
        var clock = new MemoryVoiceTracks.Clock();
        float[] pieces = new float[2 * 9600];
        for (int at = 0; at < 9600; at += 800) {
            float[] piece = new float[1600];
            // The picture's own time wobbles a little; the sound must not.
            double from = clock.advance(100 + at / 48.0 + (at % 1600 == 0 ? 3 : -3), 800 / 48.0, 1);
            tracks.mix(MemoryVoice.Source.MICROPHONE, from, clock.end(), 1, piece, 800);
            System.arraycopy(piece, 0, pieces, 2 * at, 1600);
        }
        // The first piece started three milliseconds in.
        for (int i = 0; i < 9600 - 200; i++) assertEquals(whole[2 * (i + 144)], pieces[2 * i], 40, "sample " + i);
        assertEquals(500, clock.advance(500, 10, 2), "a jump in the picture is followed");
        assertEquals(520, clock.end());
    }

    @Test void voicesFadeWithDistanceAndComeFromTheirSide() {
        assertEquals(1, MemoryVoice.heardGain(24, 48));
        assertEquals(0.5f, MemoryVoice.heardGain(36, 48), 1e-6);
        assertEquals(0, MemoryVoice.heardGain(60, 48));
        // Facing south (yaw 0), west is on the right.
        assertEquals(0.7f, MemoryVoice.heardPan(-10, 0, 0, 0), 1e-6);
        assertEquals(-0.7f, MemoryVoice.heardPan(10, 0, 0, 0), 1e-6);
        // Facing west (yaw 90), north is on the right.
        assertEquals(0.7f, MemoryVoice.heardPan(0, 0, -10, 90), 1e-6);
        assertEquals(0, MemoryVoice.heardPan(0, 0, 10, 0), 1e-6);
        assertEquals(0, MemoryVoice.heardPan(0.1, 0, 0, 0));
    }

    @Test void theGateOpensOnSpeechAndClosesAfterIt() {
        var gate = new MemoryVoice.Gate();
        assertFalse(gate.pass(-70, -50));
        assertTrue(gate.pass(-30, -50));
        int held = 0;
        while (gate.pass(-70, -50)) held++;
        assertEquals(19, held);
        assertEquals(-96, MemoryVoice.decibels(new short[960], 0, 960));
        assertEquals(-3, MemoryVoice.decibels(tone(4800, 0, 480, 32767), 0, 4800), 0.1);
    }

    @Test void addingVoiceNeverWraps() {
        short[] pcm = {32000, -32000, 5};
        MemoryVoiceTracks.addTo(pcm, new float[]{5000, -5000, 1.4f}, 3);
        assertArrayEquals(new short[]{Short.MAX_VALUE, Short.MIN_VALUE, 6}, pcm);
    }
}
