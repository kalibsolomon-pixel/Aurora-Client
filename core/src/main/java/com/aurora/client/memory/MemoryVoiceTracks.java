package com.aurora.client.memory;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * A clip's recorded speech, laid out on its clock for playback and export
 * (ADR 0012). Records arrive with network jitter, so each speaker's frames
 * are placed end to end while they are close to on time, and put back on the
 * clock after a silence. Not thread-safe; the client thread owns it.
 */
public final class MemoryVoiceTracks {
    /** Outside this the voice would be unrecognisable, so it is left out. */
    public static final double MIN_SPEED = 0.5, MAX_SPEED = 2;
    /** Late by more than this and a frame starts a new stretch instead of following on. */
    private static final double JITTER_MS = 160;
    private static final double SAMPLES_PER_MS = MemoryVoice.SAMPLE_RATE / 1000.0;
    /** Fades the first and last samples of a stretch so it starts and ends without a click. */
    private static final int FADE = 96;

    private record Key(MemoryVoice.Source source, UUID speaker) {}

    /** One speaker's frames in time order. */
    private static final class Lane {
        final MemoryVoice.Source source;
        final List<double[]> frames = new ArrayList<>();
        double cursor = Double.NEGATIVE_INFINITY;
        // The frame decoded last. Playback runs forwards, so one is enough.
        final short[] pcm = new short[MemoryVoice.MAX_SAMPLES];
        int decoded = -1;

        Lane(MemoryVoice.Source source) { this.source = source; }

        double start(int i) { return frames.get(i)[0]; }
        double end(int i) { return frames.get(i)[0] + frames.get(i)[1]; }
        int offset(int i) { return (int) frames.get(i)[2]; }

        void add(double arrivedMs, int samples, int offset) {
            double length = samples / SAMPLES_PER_MS;
            double due = arrivedMs - length;
            double start = Math.abs(due - cursor) <= JITTER_MS ? cursor : Math.max(due, cursor);
            frames.add(new double[]{start, length, offset});
            cursor = start + length;
        }

        /** First frame ending after {@code ms}. */
        int at(double ms) {
            int lo = 0, hi = frames.size();
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (end(mid) <= ms) lo = mid + 1;
                else hi = mid;
            }
            return lo;
        }

        boolean follows(int i) { return i > 0 && i < frames.size() && start(i) - end(i - 1) < 0.01; }
    }

    private final byte[] stream;
    private final List<Lane> lanes;
    private final Set<MemoryVoice.Source> sources = EnumSet.noneOf(MemoryVoice.Source.class);

    private MemoryVoiceTracks(byte[] stream, List<Lane> lanes) {
        this.stream = stream;
        this.lanes = lanes;
        for (Lane lane : lanes) sources.add(lane.source);
    }

    /** Speech recorded while the recording itself was paused has no picture, so it is left out. */
    public static MemoryVoiceTracks index(MemoryTimeline timeline) {
        Map<Key, Lane> lanes = new LinkedHashMap<>();
        byte[] data = timeline.array();
        for (int i = 0; i < timeline.size(); i++) {
            if (timeline.kind(i) != MemoryRecordKind.VOICE) continue;
            int offset = timeline.offset(i);
            if (!MemoryVoice.valid(data, offset, timeline.length(i)) || timeline.gapAt(timeline.time(i)) != null) continue;
            var key = new Key(MemoryVoice.source(data, offset), MemoryVoice.speaker(data, offset));
            lanes.computeIfAbsent(key, k -> new Lane(k.source())).add(timeline.time(i), MemoryVoice.samples(data, offset), offset);
        }
        return new MemoryVoiceTracks(data, List.copyOf(lanes.values()));
    }

    public boolean isEmpty() { return lanes.isEmpty(); }

    public boolean has(MemoryVoice.Source source) { return sources.contains(source); }

    /** How many people can be heard over voice chat. */
    public int speakers() {
        int count = 0;
        for (Lane lane : lanes) if (lane.source == MemoryVoice.Source.VOICE_CHAT) count++;
        return count;
    }

    /** The stretches with speech as {start, end} pairs in recorded ms, for the timeline. Close ones are joined. */
    public List<long[]> spans(MemoryVoice.Source source, long joinMs) {
        List<long[]> all = new ArrayList<>();
        for (Lane lane : lanes) {
            if (lane.source != source) continue;
            for (int i = 0; i < lane.frames.size(); i++) all.add(new long[]{(long) lane.start(i), (long) Math.ceil(lane.end(i))});
        }
        all.sort(java.util.Comparator.comparingLong(span -> span[0]));
        List<long[]> joined = new ArrayList<>();
        for (long[] span : all) {
            long[] last = joined.isEmpty() ? null : joined.getLast();
            if (last != null && span[0] - last[1] <= joinMs) last[1] = Math.max(last[1], span[1]);
            else joined.add(span);
        }
        return joined;
    }

    /**
     * Adds {@code source}'s speech between recorded times {@code fromMs} and
     * {@code toMs} to {@code frames} interleaved stereo frames in {@code out},
     * stretched to fit, at {@code volume} (1 is as recorded).
     */
    public void mix(MemoryVoice.Source source, double fromMs, double toMs, float volume, float[] out, int frames) {
        if (frames <= 0 || toMs <= fromMs || volume <= 0) return;
        double step = (toMs - fromMs) / frames;
        for (Lane lane : lanes) {
            if (lane.source != source) continue;
            int i = lane.at(fromMs);
            if (i == lane.frames.size() || lane.start(i) >= toMs) continue;
            for (int f = 0; f < frames; f++) {
                double at = fromMs + step * f;
                while (i < lane.frames.size() && lane.end(i) <= at) i++;
                if (i == lane.frames.size()) break;
                double start = lane.start(i);
                if (start > at) continue;
                int offset = lane.offset(i);
                if (lane.decoded != i) {
                    MemoryVoice.decode(stream, offset, lane.pcm);
                    lane.decoded = i;
                }
                int count = MemoryVoice.samples(stream, offset);
                double sample = (at - start) * SAMPLES_PER_MS;
                int whole = Math.min(count - 1, (int) sample);
                // One sample late, so every pair of neighbours is at hand even across records.
                float a = whole == 0 ? MemoryVoice.before(stream, offset) : lane.pcm[whole - 1], b = lane.pcm[whole];
                float value = a + (b - a) * (float) (sample - whole);
                if (whole < FADE && !lane.follows(i)) value *= whole / (float) FADE;
                if (count - whole < FADE && !lane.follows(i + 1)) value *= (count - whole) / (float) FADE;
                value *= volume * MemoryVoice.gain(stream, offset);
                float pan = MemoryVoice.pan(stream, offset);
                out[2 * f] += value * Math.min(1, 1 - pan);
                out[2 * f + 1] += value * Math.min(1, 1 + pan);
            }
        }
    }

    /** Adds {@code voice} to {@code pcm} in place, limited to 16 bits. */
    public static void addTo(short[] pcm, float[] voice, int samples) {
        for (int i = 0; i < samples; i++) pcm[i] = (short) Math.clamp(Math.round(pcm[i] + voice[i]), Short.MIN_VALUE, Short.MAX_VALUE);
    }

    /**
     * The recorded time a stream of sound has reached. It moves by the
     * speed for each stretch played, which is smooth to the sample, and
     * follows the picture only when the two have come apart (a cut or a seek).
     */
    public static final class Clock {
        private final double slackMs;
        private double at = Double.NaN;

        /** For exports, whose picture moves a frame at a time. */
        public Clock() { this(80); }

        public Clock(double slackMs) { this.slackMs = slackMs; }

        /** The start of the next {@code wallMs} of sound, given where the picture is; {@link #end} is where it ends. */
        public double advance(double pictureMs, double wallMs, double speed) {
            if (Double.isNaN(at) || Math.abs(at - pictureMs) > slackMs * Math.max(1, speed)) at = pictureMs;
            double from = at;
            at += wallMs * speed;
            return from;
        }

        public double end() { return at; }

        public void reset() { at = Double.NaN; }
    }
}
