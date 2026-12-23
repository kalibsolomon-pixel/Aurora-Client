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
        MP4("MP4", ".mp4", List.of(MemoryVideoCodec.H264, MemoryVideoCodec.HEVC, MemoryVideoCodec.AV1),
                List.of(MemoryAudioCodec.AAC, MemoryAudioCodec.OPUS, MemoryAudioCodec.FLAC)),
        MKV("MKV", ".mkv", List.of(MemoryVideoCodec.H264, MemoryVideoCodec.HEVC, MemoryVideoCodec.AV1, MemoryVideoCodec.VP9),
                List.of(MemoryAudioCodec.AAC, MemoryAudioCodec.OPUS, MemoryAudioCodec.FLAC, MemoryAudioCodec.PCM)),
        MOV("MOV", ".mov", List.of(MemoryVideoCodec.H264, MemoryVideoCodec.HEVC, MemoryVideoCodec.PRORES),
                List.of(MemoryAudioCodec.AAC, MemoryAudioCodec.PCM)),
        WEBM("WebM", ".webm", List.of(MemoryVideoCodec.VP9, MemoryVideoCodec.AV1, MemoryVideoCodec.VP8),
                List.of(MemoryAudioCodec.OPUS)),
        GIF("GIF", ".gif", List.of(MemoryVideoCodec.H264), List.of()),
        PNG("PNG Frames", "", List.of(), List.of(MemoryAudioCodec.PCM));

        public final String label;
        public final String extension;
        /** What the container can hold, its usual choice first. */
        public final List<MemoryVideoCodec> codecs;
        public final List<MemoryAudioCodec> audioCodecs;

        Format(String label, String extension, List<MemoryVideoCodec> codecs, List<MemoryAudioCodec> audioCodecs) {
            this.label = label;
            this.extension = extension;
            this.codecs = codecs;
            this.audioCodecs = audioCodecs;
        }

        /** {@code codec} where the container can hold it, else the container's usual one. */
        public MemoryAudioCodec audioCodec(MemoryAudioCodec codec) {
            return audioCodecs.isEmpty() ? null : audioCodecs.contains(codec) ? codec : audioCodecs.getFirst();
        }

        public Format next() { return values()[(ordinal() + 1) % values().length]; }

        public boolean needsFfmpeg() { return this != PNG; }

        /** Whether audio goes with it: muxed into the videos, a WAV beside PNG frames, none in a GIF. */
        public boolean carriesAudio() { return this != GIF; }

        /** Whether the Quality setting applies: the video codecs' quality; GIFs and PNG frames have their own. */
        public boolean hasQuality() { return needsFfmpeg() && this != GIF; }
    }

    public enum Quality {
        BEST("Best", 13, 20, 95, "40M", 14, 4, "30M"),
        HIGH("High", 18, 28, 85, "16M", 19, 10, "12M"),
        MEDIUM("Medium", 23, 34, 70, "8M", 24, 18, "6M"),
        SMALL("Small", 28, 40, 50, "4M", 29, 28, "3M");

        public final String label;
        final int h264Crf;
        final int vp9Crf;
        final int mfQuality;
        final String openH264Bitrate;
        final int nvencCq;
        final int vp8Crf;
        final String vp8Bitrate;

        Quality(String label, int h264Crf, int vp9Crf, int mfQuality, String openH264Bitrate,
                int nvencCq, int vp8Crf, String vp8Bitrate) {
            this.label = label;
            this.h264Crf = h264Crf;
            this.vp9Crf = vp9Crf;
            this.mfQuality = mfQuality;
            this.openH264Bitrate = openH264Bitrate;
            this.nvencCq = nvencCq;
            this.vp8Crf = vp8Crf;
            this.vp8Bitrate = vp8Bitrate;
        }

        public Quality next() { return values()[(ordinal() + 1) % values().length]; }
    }

    public enum FrameRate {
        FPS_24(24), FPS_30(30), FPS_50(50), FPS_60(60), FPS_120(120);

        public final int fps;
        public final String label;

        FrameRate(int fps) {
            this.fps = fps;
            this.label = fps + " fps";
        }

        public FrameRate next() { return values()[(ordinal() + 1) % values().length]; }
    }

    public enum Resolution {
        WINDOW("Window", "Window", 0, 0),
        HD_720("720p", "720p", 1280, 720),
        FHD_1080("1080p", "1080p", 1920, 1080),
        QHD_1440("1440p", "1440p", 2560, 1440),
        UHD_4K("4K", "4K", 3840, 2160),
        VERTICAL_1080("Vertical 1080×1920", "1080×1920", 1080, 1920),
        SQUARE_1080("Square 1080×1080", "1080×1080", 1080, 1080),
        ULTRAWIDE_1440("Ultrawide 3440×1440", "3440×1440", 3440, 1440),
        CUSTOM("Custom", "Custom", 0, 0);

        public final String label;
        public final String shortLabel;
        public final int width;
        public final int height;

        Resolution(String label, String shortLabel, int width, int height) {
            this.label = label;
            this.shortLabel = shortLabel;
            this.width = width;
            this.height = height;
        }

        public Resolution next() { return values()[(ordinal() + 1) % values().length]; }

        public boolean isWindow() { return this == WINDOW; }
    }

    /** Resolved export framebuffer dimensions in pixels. */
    public record Dimensions(int width, int height) {
        public float aspectRatio() {
            return (float) width / (float) height;
        }

        public boolean portrait() {
            return height > width;
        }
    }

    /** Centered aspect-preserving preview placement inside the real window, in pixels. */
    public record PreviewRect(int x, int y, int width, int height) { }

    /**
     * Resolves the pixel dimensions to render an export at, clamping to the GPU's
     * maximum texture size while preserving aspect ratio. Fixed presets round
     * clamped dimensions down to even integers (minimum 2) so video encoders
     * ({@code yuv420p}) need no crop; {@link Resolution#WINDOW} keeps the window's
     * exact dimensions unless clamping is required.
     */
    public static Dimensions resolveDimensions(Resolution resolution, int windowWidth, int windowHeight, int maxTextureSize) {
        Resolution res = resolution == null || resolution == Resolution.CUSTOM ? Resolution.WINDOW : resolution;
        int limit = maxTextureSize > 0 ? Math.max(2, maxTextureSize) : Integer.MAX_VALUE;
        int rawW = res.isWindow() ? Math.max(2, windowWidth) : res.width;
        int rawH = res.isWindow() ? Math.max(2, windowHeight) : res.height;

        if (rawW <= limit && rawH <= limit) {
            return new Dimensions(rawW, rawH);
        }

        double scale = Math.min((double) limit / rawW, (double) limit / rawH);
        int w = (int) Math.floor(rawW * scale);
        int h = (int) Math.floor(rawH * scale);
        if (!res.isWindow()) {
            w = evenFloor(w, limit);
            h = evenFloor(h, limit);
        } else {
            w = Math.max(2, Math.min(limit, w));
            h = Math.max(2, Math.min(limit, h));
        }
        return new Dimensions(w, h);
    }

    /** An even size from {@code width × height} scaled by {@code factor}, no larger than the GPU allows, at the same shape. */
    public static Dimensions scaled(int width, int height, int factor, int maxTextureSize) {
        int limit = maxTextureSize > 0 ? Math.max(2, maxTextureSize) : Integer.MAX_VALUE;
        double scale = Math.min(factor, Math.min((double) limit / width, (double) limit / height));
        return new Dimensions(evenFloor((int) Math.round(width * scale), limit), evenFloor((int) Math.round(height * scale), limit));
    }

    private static int evenFloor(int value, int limit) {
        int clamped = Math.min(limit, value);
        int even = clamped & ~1;
        return Math.max(2, even);
    }

    /**
     * Fits an {@code exportWidth × exportHeight} frame inside a
     * {@code windowWidth × windowHeight} window without stretching, centered with
     * letterbox or pillarbox bars as needed.
     */
    public static PreviewRect previewRect(int exportWidth, int exportHeight, int windowWidth, int windowHeight) {
        if (exportWidth <= 0 || exportHeight <= 0 || windowWidth <= 0 || windowHeight <= 0) {
            return new PreviewRect(0, 0, Math.max(0, windowWidth), Math.max(0, windowHeight));
        }
        long lhs = (long) exportWidth * windowHeight;
        long rhs = (long) windowWidth * exportHeight;
        int w;
        int h;
        if (lhs == rhs) {
            w = windowWidth;
            h = windowHeight;
        } else if (lhs > rhs) {
            w = windowWidth;
            h = Math.max(1, Math.min(windowHeight, (int) Math.round((double) windowWidth * exportHeight / exportWidth)));
        } else {
            h = windowHeight;
            w = Math.max(1, Math.min(windowWidth, (int) Math.round((double) windowHeight * exportWidth / exportHeight)));
        }
        return new PreviewRect((windowWidth - w) / 2, (windowHeight - h) / 2, w, h);
    }

    /** Vanilla can finish building the terrain while its section fade still hides entities. */
    public static final class Warmup {
        public static final long MAX_WAIT_MS = 10_000;
        private static final int MIN_FRAMES = 20;
        private int frames;
        private long started, visibleSince;
        private boolean wasBuilt;

        public void reset() {
            frames = 0;
            wasBuilt = false;
        }

        /** Hold the export clock at the first frame of each scene while the world settles. */
        public boolean ready(long nowMs, boolean built, long fadeMs) {
            if (frames++ == 0) started = nowMs;
            if (built && !wasBuilt) visibleSince = nowMs;
            wasBuilt = built;
            return frames >= MIN_FRAMES && (nowMs - started >= MAX_WAIT_MS
                    || (built && nowMs - visibleSince >= fadeMs));
        }
    }

    private final long startMs;
    private final long endMs;
    /** Frames rendered for each second of video: the video's own rate times the frames blended into each. */
    private final int fps;
    private final int outputFps;
    private final double speed;
    private final List<MemoryTimeline.Gap> gaps;
    private final long[] skippedMs;
    private final long playableMs;
    /** Cumulative output time at each pause and at the end, only for variable-speed exports. */
    private final double[] keyedMs;

    /** Recorded times {@code startMs} to {@code endMs}, played at {@code speed}, at {@code fps} frames a second. */
    public MemoryExportPlan(long startMs, long endMs, int fps, double speed) {
        this(startMs, endMs, fps, speed, List.of());
    }

    /** Gaps are ordered, disjoint and measured on the same clock as the range. */
    public MemoryExportPlan(long startMs, long endMs, int fps, double speed, List<MemoryTimeline.Gap> gaps) {
        this(startMs, endMs, fps, speed, gaps, List.of());
    }

    public MemoryExportPlan(long startMs, long endMs, int fps, double speed, List<MemoryTimeline.Gap> gaps,
                            List<MemoryKeyTrack.Key> keys) {
        this(startMs, endMs, fps, speed, gaps, keys, 1);
    }

    /** {@code outputFps} is the video's rate; {@code blur} frames are rendered for each of its frames. */
    public MemoryExportPlan(long startMs, long endMs, int outputFps, double speed, List<MemoryTimeline.Gap> gaps,
                            List<MemoryKeyTrack.Key> keys, int blur) {
        int fps = outputFps * blur;
        if (endMs <= startMs) throw new IllegalArgumentException("nothing to export");
        if (fps <= 0 || speed <= 0) throw new IllegalArgumentException("frame rate and speed must be positive");
        this.startMs = startMs;
        this.endMs = endMs;
        this.fps = fps;
        this.outputFps = outputFps;
        this.speed = speed;
        this.gaps = List.copyOf(gaps);
        skippedMs = new long[gaps.size() + 1];
        for (int i = 0; i < gaps.size(); i++) {
            var gap = gaps.get(i);
            skippedMs[i + 1] = skippedMs[i] + Math.max(0, Math.min(endMs, gap.afterMs()) - Math.max(startMs, gap.beforeMs()));
        }
        playableMs = endMs - startMs - skippedMs[gaps.size()];
        if (playableMs <= 0) throw new IllegalArgumentException("nothing to export");
        keyedMs = keys.isEmpty() ? null : new double[gaps.size() + 1];
        if (keyedMs != null) {
            long from = startMs;
            double elapsed = 0;
            for (int i = 0; i < gaps.size(); i++) {
                var gap = gaps.get(i);
                elapsed += MemoryKeyTrack.videoMs(keys, from, Math.min(endMs, gap.beforeMs()));
                keyedMs[i] = elapsed;
                from = Math.max(from, gap.afterMs());
            }
            keyedMs[gaps.size()] = elapsed + MemoryKeyTrack.videoMs(keys, from, endMs);
        }
    }

    public long startMs() { return startMs; }
    public long endMs() { return endMs; }
    public int fps() { return fps; }
    public int outputFps() { return outputFps; }

    /** Frames in the finished video once {@code captured} rendered frames are blended down. */
    public int videoFrames(int captured) { return Math.ceilDiv(captured, fps / outputFps); }

    /** How long the video runs: the recorded stretch at the playback speed. */
    public long videoMs() {
        return Math.round(keyedMs == null ? playableMs / speed : keyedMs[gaps.size()]);
    }

    /** About how many frames the video has, one at the start and one every 1/fps second after. */
    public int frameCount() {
        double frames = keyedMs == null ? playableMs * (double) fps / (1000 * speed)
                : keyedMs[gaps.size()] * fps / 1000;
        return (int) Math.min(Integer.MAX_VALUE, Math.ceil(frames) + 1);
    }

    /**
     * The game advances in whole ticks. At a cut or the out point it can spend several renders
     * waiting for the last tick. Keep those renders out of the export and reserve
     * the boundary frame for the next scene (or the actual out point).
     */
    public boolean shouldCapture(int frame, long positionMs) {
        if (positionMs >= endMs) return true;
        int next = MemoryTimeline.firstGapAfter(gaps, positionMs);
        if (keyedMs != null) return frame * 1000.0 < keyedMs[next] * fps;
        long boundary = next < gaps.size() ? Math.min(endMs, gaps.get(next).beforeMs()) : endMs;
        long elapsed = boundary - startMs - skippedMs[next];
        return frame * 1000.0 * speed < elapsed * (double) fps;
    }

    /** How far the game clock moves per rendered frame, in milliseconds. */
    public float frameMs() {
        return 1000f / fps;
    }

    /** Share of the stretch rendered once playback reaches {@code positionMs}, 0 to 1. */
    public float progress(long positionMs) {
        return (float) elapsedMs(positionMs) / playableMs;
    }

    /** Source footage selected for this export, independent of playback speed and speed keys. */
    public long playableMs() { return playableMs; }

    public long elapsedMs(long positionMs) {
        if (positionMs <= startMs) return 0;
        if (positionMs >= endMs) return playableMs;
        int next = MemoryTimeline.firstGapAfter(gaps, positionMs);
        long elapsed = positionMs - startMs - skippedMs[next];
        if (next < gaps.size()) elapsed -= Math.max(0, positionMs - Math.max(startMs, gaps.get(next).beforeMs()));
        return elapsed;
    }

    /** The GIF passes scale down the intermediate video and cap its frame rate. */
    public String outputLabel(Format format, int width, int height) {
        boolean gif = format == Format.GIF;
        String label = format == Format.PNG ? "PNG" : format.label;
        if (width > 0 && height > 0)
            label += " · " + (gif ? Math.min(width, GIF_MAX_WIDTH) + " px wide" : width + "×" + height);
        return label + " · " + (gif ? Math.min(outputFps, GIF_MAX_FPS) : outputFps) + " fps";
    }

    /** {@link #videoCommand} at the rendered size and rate, with the encoder's quality. */
    public List<String> ffmpegCommand(String ffmpeg, int width, int height, Format format, Quality quality,
                                      MemoryFfmpegPlan.VideoEncoder encoder, Path output) {
        return videoCommand(ffmpeg, width, height, width, height, format, quality, 0, 1, encoder, output);
    }

    /**
     * The FFmpeg command reading raw bottom-up 32-bit RGB0 frames of
     * {@code width × height} from standard input and writing {@code output}
     * using the probed {@code encoder}. Video only ({@code -an}). {@code rgb0}
     * ignores the framebuffer's unused alpha byte and {@code vflip} flips the
     * GPU readback right way up without a per-pixel copy on the render thread.
     *
     * <p>Frames rendered larger than {@code outWidth × outHeight} are averaged
     * down, which smooths every edge. With {@code blur} above 1, that many
     * rendered frames are blended into each frame of the video, as a camera's
     * open shutter does. {@code kbps} of 0 encodes to {@code quality} instead.
     */
    public List<String> videoCommand(String ffmpeg, int width, int height, int outWidth, int outHeight, Format format,
                                     Quality quality, int kbps, int blur, MemoryFfmpegPlan.VideoEncoder encoder, Path output) {
        if (format == Format.PNG) throw new IllegalArgumentException("PNG frames need no FFmpeg");
        if (encoder == null) throw new IllegalArgumentException("Video encoder is required");
        if (!format.codecs.contains(encoder.codec))
            throw new IllegalArgumentException(format + " can't hold video from " + encoder.ffmpegName);
        List<String> cmd = new ArrayList<>(List.of(ffmpeg, "-y", "-loglevel", "error",
                "-f", "rawvideo", "-pix_fmt", "rgb0", "-s", width + "x" + height, "-framerate", String.valueOf(fps),
                "-i", "-", "-an"));
        // A GIF is made from a near-lossless intermediate in two quick passes after the frames are in
        // (gifPaletteCommand, gifEncodeCommand): one palette for the whole clip makes it a fraction of the
        // size of a palette per frame, and reading a file twice holds no frames in memory.
        boolean gif = format == Format.GIF;
        addEncoderArgs(cmd, encoder, gif ? Quality.HIGH : quality, gif ? 0 : kbps, gif);
        cmd.addAll(List.of("-pix_fmt", encoder.codec == MemoryVideoCodec.PRORES ? "yuv422p10le" : "yuv420p"));
        if (format == Format.MP4 || format == Format.MOV) {
            // QuickTime and Safari only open HEVC under this tag.
            if (encoder.codec == MemoryVideoCodec.HEVC) cmd.addAll(List.of("-tag:v", "hvc1"));
            cmd.addAll(List.of("-movflags", "+faststart"));
        }
        if (!gif) cmd.addAll(List.of("-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709"));
        // Flip the bottom-up GPU readback right way up; the chroma formats also need even dimensions.
        StringBuilder filter = new StringBuilder("vflip");
        boolean resized = outWidth != width || outHeight != height;
        if (resized) filter.append(",scale=").append(outWidth).append(':').append(outHeight).append(":flags=area");
        if (blur > 1) filter.append(",tmix=frames=").append(blur).append(",framestep=").append(blur);
        if (outWidth % 2 != 0 || outHeight % 2 != 0) filter.append(",crop=trunc(iw/2)*2:trunc(ih/2)*2");
        // Players take untagged HD as BT.709, while the default conversion from RGB is BT.601: convert to what they expect.
        if (!gif) filter.append(",scale=out_color_matrix=bt709:out_range=tv");
        cmd.addAll(List.of("-vf", filter.toString()));
        cmd.add(output.toString());
        return cmd;
    }

    private static void addEncoderArgs(List<String> cmd, MemoryFfmpegPlan.VideoEncoder encoder,
                                       Quality quality, int kbps, boolean gifIntermediate) {
        cmd.addAll(List.of("-c:v", encoder.ffmpegName));
        if (kbps > 0 && encoder.codec != MemoryVideoCodec.PRORES) {
            addBitrateArgs(cmd, encoder, kbps);
            return;
        }
        int h264 = quality.h264Crf, hevc = quality.h264Crf + 4, av1 = quality.vp9Crf;
        switch (encoder) {
            case LIBX264 -> {
                if (gifIntermediate) {
                    cmd.addAll(List.of("-preset", "veryfast", "-crf", "12"));
                } else {
                    cmd.addAll(List.of("-preset", "medium", "-crf", String.valueOf(h264)));
                }
            }
            case H264_MF, HEVC_MF -> cmd.addAll(List.of("-rate_control", "quality", "-quality",
                    String.valueOf(gifIntermediate ? 95 : quality.mfQuality)));
            case LIBOPENH264, H264_VIDEOTOOLBOX, HEVC_VIDEOTOOLBOX ->
                    cmd.addAll(List.of("-b:v", gifIntermediate ? "24M" : quality.openH264Bitrate));
            case H264_NVENC -> cmd.addAll(List.of("-preset", gifIntermediate ? "p1" : "p4",
                    "-rc", "vbr", "-cq", String.valueOf(gifIntermediate ? 14 : quality.nvencCq), "-b:v", "0"));
            case H264_QSV -> cmd.addAll(List.of("-preset", gifIntermediate ? "veryfast" : "medium",
                    "-global_quality", String.valueOf(gifIntermediate ? 14 : h264)));
            case H264_AMF -> {
                String qp = String.valueOf(gifIntermediate ? 14 : h264);
                cmd.addAll(List.of("-quality", gifIntermediate ? "speed" : "balanced",
                        "-rc", "cqp", "-qp_i", qp, "-qp_p", qp));
            }
            case LIBX265 -> cmd.addAll(List.of("-preset", "medium", "-crf", String.valueOf(hevc), "-x265-params", "log-level=error"));
            case HEVC_NVENC -> cmd.addAll(List.of("-preset", "p4", "-rc", "vbr", "-cq", String.valueOf(quality.nvencCq + 4), "-b:v", "0"));
            case HEVC_QSV -> cmd.addAll(List.of("-preset", "medium", "-global_quality", String.valueOf(hevc)));
            case HEVC_AMF -> cmd.addAll(List.of("-quality", "balanced", "-rc", "cqp",
                    "-qp_i", String.valueOf(hevc), "-qp_p", String.valueOf(hevc)));
            case LIBSVTAV1 -> cmd.addAll(List.of("-preset", "8", "-crf", String.valueOf(av1)));
            case AV1_NVENC -> cmd.addAll(List.of("-preset", "p4", "-rc", "vbr", "-cq", String.valueOf(av1), "-b:v", "0"));
            case AV1_QSV -> cmd.addAll(List.of("-preset", "medium", "-global_quality", String.valueOf(av1)));
            // AV1 quantizers run 0 to 255 here, about five to a CRF step.
            case AV1_AMF -> cmd.addAll(List.of("-quality", "balanced", "-rc", "cqp",
                    "-qp_i", String.valueOf(av1 * 5), "-qp_p", String.valueOf(av1 * 5)));
            case LIBVPX_VP9 -> cmd.addAll(List.of("-crf", String.valueOf(quality.vp9Crf), "-b:v", "0",
                    "-row-mt", "1", "-cpu-used", "3"));
            case LIBVPX -> cmd.addAll(List.of("-crf", String.valueOf(quality.vp8Crf), "-b:v", quality.vp8Bitrate));
            case PRORES_KS -> cmd.addAll(List.of("-profile:v", String.valueOf(3 - Math.min(3, quality.ordinal())), "-vendor", "apl0"));
        }
    }

    private static void addBitrateArgs(List<String> cmd, MemoryFfmpegPlan.VideoEncoder encoder, int kbps) {
        String rate = kbps + "k", peak = kbps * 3L / 2 + "k", buffer = kbps * 2L + "k";
        switch (encoder) {
            case LIBX264, LIBX265 -> cmd.addAll(List.of("-preset", "medium", "-b:v", rate, "-maxrate", peak, "-bufsize", buffer));
            case H264_NVENC, HEVC_NVENC, AV1_NVENC -> cmd.addAll(List.of("-preset", "p4", "-rc", "vbr",
                    "-b:v", rate, "-maxrate", peak, "-bufsize", buffer));
            case H264_QSV, HEVC_QSV, AV1_QSV -> cmd.addAll(List.of("-preset", "medium", "-b:v", rate, "-maxrate", peak, "-bufsize", buffer));
            case H264_AMF, HEVC_AMF, AV1_AMF -> cmd.addAll(List.of("-quality", "balanced", "-rc", "vbr_peak",
                    "-b:v", rate, "-maxrate", peak, "-bufsize", buffer));
            case LIBSVTAV1 -> cmd.addAll(List.of("-preset", "8", "-b:v", rate));
            case LIBVPX_VP9 -> cmd.addAll(List.of("-b:v", rate, "-row-mt", "1", "-cpu-used", "3"));
            default -> cmd.addAll(List.of("-b:v", rate));
        }
    }

    /** Shareable GIFs: at most 20 frames a second and 640 px wide. */
    static final int GIF_MAX_FPS = 20;
    static final int GIF_MAX_WIDTH = 640;

    /** Where a GIF export's intermediate video goes while it is made. */
    public static Path gifIntermediate(Path gif) {
        return gif.resolveSibling(gif.getFileName() + ".part.mp4");
    }

    /** Where a GIF export's palette goes while it is made. */
    public static Path gifPalette(Path gif) {
        return gif.resolveSibling(gif.getFileName() + ".palette.png");
    }

    private String gifScale() {
        return "fps=" + Math.min(outputFps, GIF_MAX_FPS) + ",scale='min(" + GIF_MAX_WIDTH + ",iw)':-2:flags=lanczos";
    }

    /** First GIF pass: one palette for the whole clip, weighted to what moves. */
    public List<String> gifPaletteCommand(String ffmpeg, Path intermediate, Path palette) {
        return List.of(ffmpeg, "-y", "-loglevel", "error", "-i", intermediate.toString(),
                "-vf", gifScale() + ",palettegen=stats_mode=diff:reserve_transparent=0", palette.toString());
    }

    /** Second GIF pass: the clip through that palette, redrawing only what changed between frames. */
    public List<String> gifEncodeCommand(String ffmpeg, Path intermediate, Path palette, Path gif) {
        return List.of(ffmpeg, "-y", "-loglevel", "error", "-i", intermediate.toString(), "-i", palette.toString(),
                "-lavfi", gifScale() + "[x];[x][1:v]paletteuse=dither=bayer:bayer_scale=5:diff_mode=rectangle",
                "-loop", "0", gif.toString());
    }

    /** Whether two frames of this size fit beside a running game with {@code maxHeap} bytes of heap. */
    public static boolean fitsMemory(Dimensions frame, long maxHeap) {
        long bytes = (long) frame.width() * frame.height() * 4;
        return bytes <= Integer.MAX_VALUE - 16 && 2 * bytes <= maxHeap / 3;
    }

    /**
     * Bounded frame queue depth for a given raw frame size: keeps the pipe or
     * PNG workers fed without letting in-flight frame buffers grow unboundedly.
     */
    public static int maxInFlight(int frameBytes, Format format) {
        if (frameBytes <= 0) return 4;
        int cap = format == Format.PNG ? 16 : 12;
        int byMemory = (64 * 1024 * 1024) / frameBytes;
        // Past 4K each frame is a large share of the game's memory: hold only what keeps the pipe moving.
        return Math.max(byMemory == 0 ? 2 : 4, Math.min(cap, byMemory));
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
