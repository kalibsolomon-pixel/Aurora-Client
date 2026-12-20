package com.aurora.client.config;

import java.util.List;

public final class MemorySettings {
    private MemorySettings() {}

    public static final IntSetting LENGTH_SECONDS = new IntSetting("memoryLengthSeconds", "Clip Length", 30, 600, 30,
            cfg -> cfg.memoryLengthSeconds, (cfg, value) -> cfg.memoryLengthSeconds = value);
    public static final IntSetting BUFFER_MB = new IntSetting("memoryBufferMb", "RAM Limit", 64, 1024, 64,
            cfg -> cfg.memoryBufferMb, (cfg, value) -> cfg.memoryBufferMb = value);

    public static final List<IntSetting> SLIDERS = List.of(LENGTH_SECONDS, BUFFER_MB);
}
