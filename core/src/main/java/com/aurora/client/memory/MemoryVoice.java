package com.aurora.client.memory;

import java.util.UUID;

/**
 * Speech inside a Memory stream (ADR 0012): the player's microphone and the
 * voice chat they heard, in {@link MemoryRecordKind#VOICE} records of about
 * twenty milliseconds, stamped when the last sample arrived.
 *
 * <p>A record is {@code version (1) | source (1) | gain (1) | pan (1) |
 * speaker UUID (16) | samples (2) | predictor (2) | step index (1) | nibbles},
 * big-endian, holding 48 kHz mono IMA ADPCM. Every record carries the
 * decoder's state, so playback can start at any of them.
 */
public final class MemoryVoice {
    public static final int SAMPLE_RATE = 48_000;
    /** Twenty milliseconds, the frame voice chat sends. */
    public static final int FRAME = 960;
    public static final int MAX_SAMPLES = 4_800;
    private static final byte VERSION = 1;
    static final int HEADER = 25;
    private static final float UNIT_GAIN = 128f;
    static final UUID NOBODY = new UUID(0, 0);

    public enum Source {
        MICROPHONE("Microphone"), VOICE_CHAT("Voice Chat");

        public final String label;

        Source(String label) { this.label = label; }
    }

    private static final int[] INDEX = {-1, -1, -1, -1, 2, 4, 6, 8};
    private static final int[] STEP = {
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107,
            118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963,
            1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894,
            6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767};

    private MemoryVoice() {}

    /** One speaker's running encoder. Used from one thread. */
    public static final class Encoder {
        private final Source source;
        private final UUID speaker;
        private int predictor, index;

        public Encoder(Source source, UUID speaker) {
            this.source = source;
            this.speaker = speaker == null ? NOBODY : speaker;
        }

        /**
         * One record of {@code count} samples. {@code gain} is how loud the
         * listener heard it (1 is unchanged, up to about 2) and {@code pan}
         * where from: -1 is fully left, 1 fully right.
         */
        public byte[] encode(short[] pcm, int offset, int count, float gain, float pan) {
            if (count <= 0 || count > MAX_SAMPLES) throw new IllegalArgumentException("voice frame of " + count);
            byte[] out = new byte[HEADER + (count + 1) / 2];
            out[0] = VERSION;
            out[1] = (byte) source.ordinal();
            out[2] = (byte) Math.clamp(Math.round(gain * UNIT_GAIN), 0, 255);
            out[3] = (byte) Math.clamp(Math.round(pan * 127), -127, 127);
            writeLong(out, 4, speaker.getMostSignificantBits());
            writeLong(out, 12, speaker.getLeastSignificantBits());
            writeShort(out, 20, count);
            writeShort(out, 22, predictor);
            out[24] = (byte) index;
            for (int i = 0; i < count; i++) {
                int step = STEP[index];
                int diff = pcm[offset + i] - predictor;
                int code = 0;
                if (diff < 0) {
                    code = 8;
                    diff = -diff;
                }
                int moved = step >> 3;
                if (diff >= step) { code |= 4; diff -= step; moved += step; }
                step >>= 1;
                if (diff >= step) { code |= 2; diff -= step; moved += step; }
                step >>= 1;
                if (diff >= step) { code |= 1; moved += step; }
                predictor = Math.clamp((code & 8) != 0 ? predictor - moved : predictor + moved, Short.MIN_VALUE, Short.MAX_VALUE);
                index = Math.clamp(index + INDEX[code & 7], 0, STEP.length - 1);
                out[HEADER + (i >> 1)] |= (byte) ((i & 1) == 0 ? code : code << 4);
            }
            return out;
        }
    }

    /** Whether a payload is a voice record this version can play. */
    static boolean valid(byte[] data, int offset, int length) {
        if (length < HEADER || data[offset] != VERSION) return false;
        int source = data[offset + 1], count = samples(data, offset);
        return source >= 0 && source < Source.values().length && count > 0 && count <= MAX_SAMPLES
                && length == HEADER + (count + 1) / 2 && data[offset + 24] >= 0 && data[offset + 24] < STEP.length;
    }

    static Source source(byte[] data, int offset) { return Source.values()[data[offset + 1]]; }
    static float gain(byte[] data, int offset) { return (data[offset + 2] & 0xFF) / UNIT_GAIN; }
    static float pan(byte[] data, int offset) { return data[offset + 3] / 127f; }
    static UUID speaker(byte[] data, int offset) { return new UUID(readLong(data, offset + 4), readLong(data, offset + 12)); }
    /** The decoded sample before the record's first: the last of the record before it, or silence. */
    static int before(byte[] data, int offset) { return (short) ((data[offset + 22] & 0xFF) << 8 | data[offset + 23] & 0xFF); }
    static int samples(byte[] data, int offset) { return (data[offset + 20] & 0xFF) << 8 | data[offset + 21] & 0xFF; }

    /** Decodes a {@link #valid} record into {@code out} and returns its sample count. */
    static int decode(byte[] data, int offset, short[] out) {
        int count = samples(data, offset);
        int predictor = before(data, offset);
        int index = data[offset + 24];
        for (int i = 0; i < count; i++) {
            int code = data[offset + HEADER + (i >> 1)] >> ((i & 1) == 0 ? 0 : 4) & 15;
            int step = STEP[index];
            int moved = step >> 3;
            if ((code & 4) != 0) moved += step;
            if ((code & 2) != 0) moved += step >> 1;
            if ((code & 1) != 0) moved += step >> 2;
            predictor = Math.clamp((code & 8) != 0 ? predictor - moved : predictor + moved, Short.MIN_VALUE, Short.MAX_VALUE);
            index = Math.clamp(index + INDEX[code & 7], 0, STEP.length - 1);
            out[i] = (short) predictor;
        }
        return count;
    }

    /** How loud a voice arrives {@code away} blocks off when it carries {@code reach}: full for the first half, then fading out. */
    public static float heardGain(double away, double reach) {
        double near = reach / 2;
        return reach <= 0 || away <= near ? 1 : (float) Math.max(0, 1 - (away - near) / (reach - near));
    }

    /** Which side a voice comes from for a listener facing {@code yaw}: -1 left, 1 right, never fully one-sided. */
    public static float heardPan(double dx, double dy, double dz, float yaw) {
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (length < 0.5) return 0;
        double turn = Math.toRadians(yaw);
        return (float) (0.7 * (-dx * Math.cos(turn) - dz * Math.sin(turn)) / length);
    }

    /** Loudness of a frame in dBFS, about -96 for silence. */
    public static double decibels(short[] pcm, int offset, int count) {
        double sum = 0;
        for (int i = 0; i < count; i++) sum += (double) pcm[offset + i] * pcm[offset + i];
        return count == 0 || sum == 0 ? -96 : Math.max(-96, 10 * Math.log10(sum / count / (32768.0 * 32768.0)));
    }

    /**
     * Keeps silence out of the buffer: opens when a frame is louder than the
     * threshold and stays open a moment after, so words keep their endings.
     */
    public static final class Gate {
        private static final int HOLD = 20;
        private int open;

        public boolean pass(double decibels, double threshold) {
            if (decibels >= threshold) open = HOLD;
            else if (open > 0) open--;
            return open > 0;
        }
    }

    private static void writeShort(byte[] out, int at, int value) {
        out[at] = (byte) (value >> 8);
        out[at + 1] = (byte) value;
    }

    private static void writeLong(byte[] out, int at, long value) {
        for (int i = 0; i < 8; i++) out[at + i] = (byte) (value >> 56 - 8 * i);
    }

    private static long readLong(byte[] in, int at) {
        long value = 0;
        for (int i = 0; i < 8; i++) value = value << 8 | in[at + i] & 0xFF;
        return value;
    }
}
