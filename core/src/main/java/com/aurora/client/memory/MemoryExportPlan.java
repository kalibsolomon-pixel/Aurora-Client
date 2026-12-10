package com.aurora.client.memory;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * What a video export does (ADR 0012): the stretch of a clip to render, at
 * what frame rate and speed, and how FFmpeg encodes it. Export renders the
 * clip on a clock that moves exactly one video frame per rendered frame, so
 * the video is smooth however slowly the game renders while exporting.
 * The first FFmpeg pass encodes video only ({@code -an}); when game audio is
 * enabled, {@link MemoryExportAudioPlan} muxes the captured WAV in a second
 * stream-copy pass.
 */
public final class MemoryExportPlan {
    public enum Format {
        MP4("MP4", ".mp4"), WEBM("WebM", ".webm"), PNG("PNG Frames", "");

        public final String label;
        public final String extension;

        Format(String label, String extension) {
            this.label = label;
            this.extension = extension;
        }

        public Format next() { return values()[(ordinal() + 1) % values().length]; }

        public boolean needsFfmpeg() { return this != PNG; }
    }

    public enum Quality {
        HIGH("High", 18, 28), MEDIUM("Medium", 23, 34), SMALL("Small", 28, 40);

        public final String label;
        final int h264Crf;
        final int vp9Crf;

        Quality(String label, int h264Crf, int vp9Crf) {
            this.label = label;
            this.h264Crf = h264Crf;
            this.vp9Crf = vp9Crf;
        }

        public Quality next() { return values()[(ordinal() + 1) % values().length]; }
    }

    public enum FrameRate {
        FPS_30(30), FPS_60(60);

        public final int fps;
        public final String label;

        FrameRate(int fps) {
            this.fps = fps;
            this.label = fps + " fps";
        }

        public FrameRate next() { return values()[(ordinal() + 1) % values().length]; }
    }

    private final long startMs;
    private final long endMs;
    private final int fps;
    private final double speed;

    /** Recorded times {@code startMs} to {@code endMs}, played at {@code speed}, at {@code fps} frames a second. */
    public MemoryExportPlan(long startMs, long endMs, int fps, double speed) {
        if (endMs <= startMs) throw new IllegalArgumentException("nothing to export");
        if (fps <= 0 || speed <= 0) throw new IllegalArgumentException("frame rate and speed must be positive");
        this.startMs = startMs;
        this.endMs = endMs;
        this.fps = fps;
        this.speed = speed;
    }

    public long startMs() { return startMs; }
    public long endMs() { return endMs; }
    public int fps() { return fps; }

    /** How long the video runs: the recorded stretch at the playback speed. */
    public long videoMs() {
        return Math.round((endMs - startMs) / speed);
    }

    /** About how many frames the video has, one at the start and one every 1/fps second after. */
    public int frameCount() {
        return (int) Math.ceil(videoMs() * fps / 1000.0) + 1;
    }

    /** How far the game clock moves per rendered frame, in milliseconds. */
    public float frameMs() {
        return 1000f / fps;
    }

    /** Share of the stretch rendered once playback reaches {@code positionMs}, 0 to 1. */
    public float progress(long positionMs) {
        return Math.max(0f, Math.min(1f, (float) (positionMs - startMs) / (endMs - startMs)));
    }

    /**
     * The FFmpeg command reading raw bottom-up 32-bit RGB0 frames of
     * {@code width × height} from standard input and writing {@code output}.
     * Video only ({@code -an}). {@code rgb0} ignores the framebuffer's unused
     * alpha byte and {@code vflip} flips the GPU readback right way up without
     * a per-pixel copy on the render thread.
     */
    public List<String> ffmpegCommand(String ffmpeg, int width, int height, Format format, Quality quality, Path output) {
        List<String> cmd = new ArrayList<>(List.of(ffmpeg, "-y", "-loglevel", "error",
                "-f", "rawvideo", "-pix_fmt", "rgb0", "-s", width + "x" + height, "-framerate", String.valueOf(fps),
                "-i", "-", "-an"));
        switch (format) {
            case MP4 -> cmd.addAll(List.of("-c:v", "libx264", "-preset", "medium", "-crf", String.valueOf(quality.h264Crf),
                    "-pix_fmt", "yuv420p", "-movflags", "+faststart"));
            case WEBM -> cmd.addAll(List.of("-c:v", "libvpx-vp9", "-crf", String.valueOf(quality.vp9Crf), "-b:v", "0",
                    "-pix_fmt", "yuv420p"));
            case PNG -> throw new IllegalArgumentException("PNG frames need no FFmpeg");
        }
        // Flip the bottom-up GPU readback right way up; yuv420p also needs even dimensions.
        String filter = (width % 2 != 0 || height % 2 != 0)
                ? "vflip,crop=trunc(iw/2)*2:trunc(ih/2)*2"
                : "vflip";
        cmd.addAll(List.of("-vf", filter));
        cmd.add(output.toString());
        return cmd;
    }

    /**
     * Bounded frame queue depth for a given raw frame size: keeps the pipe or
     * PNG workers fed without letting in-flight frame buffers grow unboundedly.
     */
    public static int maxInFlight(int frameBytes, Format format) {
        if (frameBytes <= 0) return 4;
        int cap = format == Format.PNG ? 16 : 12;
        int byMemory = (64 * 1024 * 1024) / frameBytes;
        return Math.max(4, Math.min(cap, byMemory));
    }

    /** {@code <clip> export <time>} plus the format's extension (a folder name for PNG frames). */
    public static String outputName(String clipName, String stamp, Format format) {
        return clipName + " export " + stamp + format.extension;
    }

    /** PNG frame {@code index}'s file name, in order when sorted by name. */
    public static String frameName(int index) {
        return String.format(java.util.Locale.ROOT, "frame_%06d.png", index);
    }

    /** The first FFmpeg program on {@code path} (a PATH value), or null when none is installed there. */
    public static Path findFfmpeg(String path, boolean windows) {
        if (path == null) return null;
        String name = windows ? "ffmpeg.exe" : "ffmpeg";
        for (String dir : path.split(File.pathSeparator)) {
            String trimmed = dir.strip();
            if (trimmed.length() > 1 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) trimmed = trimmed.substring(1, trimmed.length() - 1);
            if (trimmed.isEmpty()) continue;
            try {
                Path candidate = Path.of(trimmed, name);
                if (Files.isRegularFile(candidate)) return candidate;
            } catch (InvalidPathException ignored) {
                // A malformed PATH entry names no program.
            }
        }
        return null;
    }
}
