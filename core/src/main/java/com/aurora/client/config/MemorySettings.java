package com.aurora.client.config;

import com.aurora.client.memory.MemoryExportPlan;
import com.aurora.client.memory.MemoryExportSettings;

import java.util.List;

public final class MemorySettings {
    private MemorySettings() {}

    public static final IntSetting LENGTH_SECONDS = new IntSetting("memoryLengthSeconds", "Clip Length", 30, 600, 30,
            cfg -> cfg.memoryLengthSeconds, (cfg, value) -> cfg.memoryLengthSeconds = value);
    public static final IntSetting BUFFER_MB = new IntSetting("memoryBufferMb", "RAM Limit", 64, 1024, 64,
            cfg -> cfg.memoryBufferMb, (cfg, value) -> cfg.memoryBufferMb = value);
    /** Not one of the {@link #SLIDERS}, which travel with profiles: it suits one microphone. */
    public static final IntSetting MICROPHONE_THRESHOLD = new IntSetting("memoryMicrophoneThreshold", "Microphone Sensitivity", -80, -20, 1,
            cfg -> cfg.memoryMicrophoneThreshold, (cfg, value) -> cfg.memoryMicrophoneThreshold = value);

    public static final List<IntSetting> SLIDERS = List.of(LENGTH_SECONDS, BUFFER_MB);

    /** The export window's choices as they stand, made valid. */
    public static MemoryExportSettings export(AuroraConfig cfg) {
        return export(cfg, cfg.memoryExportFormat);
    }

    /** Resolve the project's video format before a single-clip GIF can suppress requested audio. */
    public static MemoryExportSettings projectExport(AuroraConfig cfg) {
        return export(cfg, MemoryExportPlan.Format.MP4).forReel();
    }

    private static MemoryExportSettings export(AuroraConfig cfg, MemoryExportPlan.Format format) {
        var rate = cfg.memoryExportFrameRate == null ? MemoryExportPlan.FrameRate.FPS_60 : cfg.memoryExportFrameRate;
        return new MemoryExportSettings(format, cfg.memoryExportCodec, cfg.memoryExportEncoder,
                cfg.memoryExportQuality, cfg.memoryExportBitrate, cfg.memoryExportResolution,
                cfg.memoryExportWidth, cfg.memoryExportHeight, cfg.memoryExportCustomFps > 0 ? cfg.memoryExportCustomFps : rate.fps,
                cfg.memoryExportBlur, cfg.memoryExportSmooth, cfg.memoryExportHud,
                cfg.memoryExportAudio, cfg.memoryExportMicrophone, cfg.memoryExportVoiceChat, cfg.memoryExportGameVolume,
                cfg.memoryExportAudioCodec, cfg.memoryExportAudioBitrate, cfg.memoryExportSeparateTracks);
    }

    /** Sets {@code fps}, as a preset where one matches. */
    public static void frameRate(AuroraConfig cfg, int fps) {
        for (var preset : MemoryExportPlan.FrameRate.values()) {
            if (preset.fps != fps) continue;
            cfg.memoryExportFrameRate = preset;
            cfg.memoryExportCustomFps = 0;
            return;
        }
        cfg.memoryExportCustomFps = Math.clamp(fps, MemoryExportSettings.MIN_FPS, MemoryExportSettings.MAX_FPS);
    }

    /** Puts a preset's export choices back into the config. */
    public static void use(AuroraConfig cfg, MemoryExportSettings s) {
        cfg.memoryExportFormat = s.format();
        cfg.memoryExportCodec = s.codec();
        cfg.memoryExportEncoder = s.encoder();
        cfg.memoryExportQuality = s.quality();
        cfg.memoryExportBitrate = s.kbps();
        cfg.memoryExportResolution = s.resolution();
        cfg.memoryExportWidth = s.width();
        cfg.memoryExportHeight = s.height();
        frameRate(cfg, s.fps());
        cfg.memoryExportBlur = s.blur();
        cfg.memoryExportSmooth = s.smooth();
        cfg.memoryExportHud = s.hud();
        // A GIF has no sound, which says nothing about the sound the next video should have.
        if (s.format().carriesAudio()) {
            cfg.memoryExportAudio = s.gameAudio();
            cfg.memoryExportMicrophone = s.microphone();
            cfg.memoryExportVoiceChat = s.voiceChat();
        }
        cfg.memoryExportGameVolume = s.gameVolume();
        cfg.memoryExportAudioCodec = s.audioCodec();
        cfg.memoryExportAudioBitrate = s.audioKbps();
        cfg.memoryExportSeparateTracks = s.separateTracks();
    }
}
