package com.aurora.client.memory;

/**
 * Every choice in the export window, taken when an export is started or
 * queued so later changes never reach one already waiting (ADR 0012).
 *
 * @param encoder   FFmpeg's name for the encoder, or empty to pick one
 * @param kbps      video bitrate, or 0 to encode to {@code quality}
 * @param width     used with {@link MemoryExportPlan.Resolution#CUSTOM}
 * @param blur      frames blended into each frame of the video; 1 is off
 * @param smooth    render at twice the size and average down
 * @param audioKbps audio bitrate for the codecs that have one
 */
public record MemoryExportSettings(MemoryExportPlan.Format format, MemoryVideoCodec codec, String encoder,
                                   MemoryExportPlan.Quality quality, int kbps,
                                   MemoryExportPlan.Resolution resolution, int width, int height, int fps,
                                   int blur, boolean smooth, boolean hud,
                                   boolean gameAudio, boolean microphone, boolean voiceChat, int gameVolume,
                                   MemoryAudioCodec audioCodec, int audioKbps, boolean separateTracks) {
    public static final int MIN_SIZE = 64, MAX_SIZE = 8192, MIN_FPS = 1, MAX_FPS = 240;
    /** Rendering faster than this per video second gains nothing a viewer could see. */
    public static final int MAX_CAPTURE_FPS = 960;
    public static final int MIN_KBPS = 500, MAX_KBPS = 200_000;
    public static final int[] BLURS = {1, 2, 4, 8, 16};
    public static final int[] AUDIO_KBPS = {96, 128, 160, 192, 256, 320};

    public MemoryExportSettings {
        if (format == null) format = MemoryExportPlan.Format.MP4;
        if (codec == null) codec = MemoryVideoCodec.H264;
        if (encoder == null) encoder = "";
        if (quality == null) quality = MemoryExportPlan.Quality.HIGH;
        kbps = kbps <= 0 ? 0 : Math.clamp(kbps, MIN_KBPS, MAX_KBPS);
        if (resolution == null) resolution = MemoryExportPlan.Resolution.WINDOW;
        width = even(width);
        height = even(height);
        fps = Math.clamp(fps, MIN_FPS, MAX_FPS);
        // The blending and averaging happen in FFmpeg, which PNG frames never pass through.
        boolean filters = format.needsFfmpeg();
        blur = filters ? Math.clamp(blur, 1, BLURS[BLURS.length - 1]) : 1;
        while (blur > 1 && fps * blur > MAX_CAPTURE_FPS) blur /= 2;
        smooth &= filters;
        // The interface is laid out for the window, so it only fits a frame of the window's size.
        hud &= resolution.isWindow();
        smooth &= !hud;
        boolean sound = format.carriesAudio();
        gameAudio &= sound;
        microphone &= sound;
        voiceChat &= sound;
        gameVolume = Math.clamp(gameVolume, 0, 200);
        if (audioCodec == null) audioCodec = MemoryAudioCodec.AAC;
        audioKbps = Math.clamp(audioKbps, AUDIO_KBPS[0], AUDIO_KBPS[AUDIO_KBPS.length - 1]);
    }

    private static int even(int size) { return Math.clamp(size, MIN_SIZE, MAX_SIZE) & ~1; }

    /** Frames the game renders for each second of video. */
    public int captureFps() { return fps * blur; }

    public boolean audio() { return gameAudio || microphone || voiceChat; }

    /** The size of the finished video. */
    public MemoryExportPlan.Dimensions output(int windowWidth, int windowHeight, int maxTextureSize) {
        if (resolution == MemoryExportPlan.Resolution.CUSTOM) return MemoryExportPlan.scaled(width, height, 1, maxTextureSize);
        return MemoryExportPlan.resolveDimensions(resolution, windowWidth, windowHeight, maxTextureSize);
    }

    /** The size each frame is rendered at. */
    public MemoryExportPlan.Dimensions render(MemoryExportPlan.Dimensions output, int maxTextureSize) {
        return smooth ? MemoryExportPlan.scaled(output.width(), output.height(), 2, maxTextureSize) : output;
    }

    /** Every shot of a reel must join without re-encoding: one MP4 with one audio track. */
    public MemoryExportSettings forReel() {
        return new MemoryExportSettings(MemoryExportPlan.Format.MP4, codec, encoder, quality, kbps, resolution, width, height,
                fps, blur, smooth, hud, gameAudio, microphone, voiceChat, gameVolume, MemoryAudioCodec.AAC, audioKbps, false);
    }

    /** About how big the file gets, in bytes, or -1 where only the footage decides. */
    public long estimateBytes(long videoMs) {
        if (kbps <= 0 || !format.hasQuality() || codec == MemoryVideoCodec.PRORES) return -1;
        long sound = audio() && audioCodec.hasBitrate() ? audioKbps : 0;
        return (kbps + sound) * videoMs / 8;
    }
}
