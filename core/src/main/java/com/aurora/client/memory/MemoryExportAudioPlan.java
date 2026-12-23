package com.aurora.client.memory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure audio math and FFmpeg muxing plan for Memory video exports (ADR 0012).
 *
 * <p>Audio is rendered deterministically at 48 kHz, 16-bit signed stereo PCM,
 * stepping {@code sampleRate / fps} sample frames per rendered video frame
 * with exact integer remainder carry so audio duration matches video duration
 * with zero floating-point drift.
 */
public final class MemoryExportAudioPlan {
    public static final int SAMPLE_RATE = 48_000;
    public static final int CHANNELS = 2;
    public static final int BITS_PER_SAMPLE = 16;
    public static final int BYTES_PER_SAMPLE_FRAME = CHANNELS * (BITS_PER_SAMPLE / 8);
    public static final String PNG_AUDIO_NAME = "audio.wav";

    private final int sampleRate;
    private final int fps;
    private long remainder;
    private long totalSamples;

    public MemoryExportAudioPlan(int fps) {
        this(SAMPLE_RATE, fps);
    }

    public MemoryExportAudioPlan(int sampleRate, int fps) {
        if (sampleRate <= 0) throw new IllegalArgumentException("sampleRate must be positive");
        if (fps <= 0) throw new IllegalArgumentException("fps must be positive");
        this.sampleRate = sampleRate;
        this.fps = fps;
    }

    public int sampleRate() { return sampleRate; }
    public int fps() { return fps; }
    public long totalSamples() { return totalSamples; }

    /**
     * Exact number of sample frames to render for the next video frame,
     * carrying any fractional sample into subsequent frames.
     */
    public int nextFrameSamples() {
        long num = remainder + sampleRate;
        int samples = (int) (num / fps);
        remainder = num % fps;
        totalSamples += samples;
        return samples;
    }

    /** Duration of all stepped samples so far, in milliseconds. */
    public long durationMs() {
        return Math.round(totalSamples * 1000.0 / sampleRate);
    }

    /** Where the WAV file is written: beside PNG frames inside the folder, or a temporary sibling for video exports. */
    public static Path wavPath(Path output, MemoryExportPlan.Format format) {
        if (format == MemoryExportPlan.Format.PNG) {
            return output.resolve(PNG_AUDIO_NAME);
        }
        return output.resolveSibling(output.getFileName().toString() + ".audio.wav");
    }

    /** Temporary mux output path keeping the target container extension so FFmpeg selects the matching muxer. */
    public static Path muxTempPath(Path output, MemoryExportPlan.Format format) {
        if (!format.needsFfmpeg()) {
            throw new IllegalArgumentException("PNG exports do not mux with FFmpeg");
        }
        String fileName = output.getFileName().toString();
        String base = fileName.endsWith(format.extension)
                ? fileName.substring(0, fileName.length() - format.extension.length())
                : fileName;
        return output.resolveSibling(base + ".mux" + format.extension);
    }

    /** One finished WAV and the name its track gets in the video. */
    public record Track(Path wav, String title) {}

    /**
     * Second-pass FFmpeg command that stream-copies the encoded video and
     * muxes the captured WAV audio (AAC for MP4, Opus for WebM).
     */
    public static List<String> muxCommand(String ffmpeg, Path videoInput, Path wavInput,
                                          MemoryExportPlan.Format format, Path output) {
        return muxCommand(ffmpeg, videoInput, List.of(new Track(wavInput, "")), format,
                format == MemoryExportPlan.Format.WEBM ? MemoryAudioCodec.OPUS : MemoryAudioCodec.AAC, 0, output);
    }

    /** As above with every track in {@code tracks}, the first of which players use unless told otherwise. */
    public static List<String> muxCommand(String ffmpeg, Path videoInput, List<Track> tracks, MemoryExportPlan.Format format,
                                          MemoryAudioCodec codec, int kbps, Path output) {
        if (format == MemoryExportPlan.Format.PNG) throw new IllegalArgumentException("PNG frames do not mux with FFmpeg");
        if (!format.carriesAudio()) throw new IllegalArgumentException(format + " carries no audio");
        if (tracks.isEmpty()) throw new IllegalArgumentException("nothing to mux");
        MemoryAudioCodec used = format.audioCodec(codec);
        List<String> cmd = new ArrayList<>(List.of(ffmpeg, "-y", "-loglevel", "error", "-i", videoInput.toString()));
        for (Track track : tracks) cmd.addAll(List.of("-i", track.wav().toString()));
        cmd.addAll(List.of("-map", "0:v:0"));
        for (int i = 0; i < tracks.size(); i++) cmd.addAll(List.of("-map", (i + 1) + ":a:0"));
        cmd.addAll(List.of("-c:v", "copy", "-c:a", used.ffmpegName));
        if (used.hasBitrate()) {
            int rate = kbps > 0 ? kbps : used == MemoryAudioCodec.AAC ? 192 : 160;
            cmd.addAll(List.of("-b:a", rate + "k"));
        }
        if (tracks.size() > 1) {
            for (int i = 0; i < tracks.size(); i++) {
                cmd.addAll(List.of("-metadata:s:a:" + i, "title=" + tracks.get(i).title()));
                cmd.addAll(List.of("-disposition:a:" + i, i == 0 ? "default" : "0"));
            }
        }
        if (format == MemoryExportPlan.Format.MP4 || format == MemoryExportPlan.Format.MOV)
            cmd.addAll(List.of("-movflags", "+faststart"));
        cmd.add(output.toString());
        return cmd;
    }

    /** A separate track's WAV, beside the mix. {@code name} is a fixed file-safe word. */
    public static Path trackPath(Path output, MemoryExportPlan.Format format, String name) {
        return format == MemoryExportPlan.Format.PNG ? output.resolve(name + ".wav")
                : output.resolveSibling(output.getFileName() + "." + name + ".wav");
    }
}
